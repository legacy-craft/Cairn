package com.example.nav

import android.content.Context
import com.example.R
import com.example.data.ActivityProfile
import com.example.data.GeoUtils
import com.example.data.TrackPointEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Shared singleton controller managing:
 * - Active turn-by-turn OSM navigation (Valhalla + OSRM fallback)
 * - Exact OsmAnd-style roadblock avoid points (`exclude_locations`)
 * - Multi-waypoint route planning ("calcolo a tavolino" -> measure / save GPX / navigate)
 * - Offline GPX "Segui traccia" with geometry-extracted turn voice alerts
 */
object NavigationController {
    private const val ACTIVE_ROUTE_FILE = "active_nav_route.json"
    private const val REROUTE_BASE_COOLDOWN_MS = 18_000L
    private const val REROUTE_MAX_COOLDOWN_MS = 120_000L
    private const val OFF_ROUTE_INITIAL_REPEAT_MS = 60_000L
    private const val OFF_ROUTE_MAX_REPEAT_MS = 300_000L
    private const val POSITIONING_TOLERANCE_M = 12.0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val routingClient = OsmRoutingClient()

    private val _state = MutableStateFlow(NavState())
    val state: StateFlow<NavState> = _state.asStateFlow()

    @Volatile
    private var voiceEngine: NavigationVoiceEngine? = null
    @Volatile
    private var appContext: Context? = null
    private var routeJob: Job? = null
    private var planJob: Job? = null
    private var searchJob: Job? = null

    private val announcedPreSteps = mutableSetOf<Int>()
    private val announcedNowSteps = mutableSetOf<Int>()
    private var consecutiveOffRoute = 0
    private var consecutiveBackOnRoute = 0
    private var isOffRouteConfirmed = false
    private var consecutiveWrongWay = 0
    private var lastRerouteMs = 0L
    private var rerouteEvalWaitMs = REROUTE_BASE_COOLDOWN_MS
    private var lastOffRouteSpokenMs = 0L
    private var offRouteRepeatIntervalMs = 0L
    private var offRouteSpoken = false
    private var wrongWaySpoken = false
    private var joinedTrackSpoken = false
    private var lastMatchedIndex = 0
    @Volatile
    private var lastMovingBearingDeg: Float? = null
    @Volatile
    private var lastSpeedMs: Float = 0f

    fun init(
        context: Context,
        avoidRoads: Boolean,
        voiceEnabled: Boolean,
        routingOptions: ValhallaRoutingOptions = _state.value.routingOptions
    ) {
        val ctx = context.applicationContext
        appContext = ctx
        if (voiceEngine == null) {
            voiceEngine = NavigationVoiceEngine(ctx)
        }
        _state.value = _state.value.copy(
            avoidRoads = avoidRoads,
            voiceEnabled = voiceEnabled,
            routingOptions = routingOptions.sanitized()
        )
        if (_state.value.route == null) {
            restoreRouteFromDisk(ctx)
        }
    }

    fun setVoiceEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(voiceEnabled = enabled)
        if (!enabled) voiceEngine?.stop()
    }

    fun setAvoidRoads(avoid: Boolean) {
        _state.value = _state.value.copy(avoidRoads = avoid)
    }

    fun setRoutingOptions(options: ValhallaRoutingOptions) {
        _state.value = _state.value.copy(routingOptions = options.sanitized())
    }

    fun onProfileChanged(
        profile: ActivityProfile,
        currentGpsLat: Double? = null,
        currentGpsLon: Double? = null
    ) {
        val snap = _state.value
        if (snap.isPlanning && snap.plannerWaypoints.size >= 2) {
            recalculatePlannedRoute(profile)
        } else if (snap.isActive && snap.route != null && !snap.hasArrived && snap.route.profile != profile) {
            val activeRoute = snap.route
            if (!activeRoute.isFollowTrack) {
                val sLat = currentGpsLat ?: activeRoute.points.first().lat
                val sLon = currentGpsLon ?: activeRoute.points.first().lon
                triggerAutoReroute(sLat, sLon, activeRoute.copy(profile = profile), force = true)
            } else {
                _state.value = snap.copy(route = activeRoute.copy(profile = profile))
            }
        }
    }

    fun clearError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    fun clearSearch() {
        searchJob?.cancel()
        _state.value = _state.value.copy(searchResults = emptyList(), isSearching = false)
    }

    fun searchPlaces(query: String, biasLat: Double?, biasLon: Double?) {
        searchJob?.cancel()
        if (query.trim().length < 2) {
            _state.value = _state.value.copy(searchResults = emptyList(), isSearching = false)
            return
        }
        searchJob = scope.launch {
            _state.value = _state.value.copy(isSearching = true, errorMessage = null)
            val res = routingClient.searchPlaces(query, biasLat, biasLon, appContext)
            res.onSuccess { list ->
                _state.value = _state.value.copy(searchResults = list, isSearching = false)
            }.onFailure {
                val ctx = appContext
                _state.value = _state.value.copy(
                    isSearching = false,
                    searchResults = emptyList(),
                    errorMessage = ctx?.getString(R.string.nav_error_search) ?: "Search failed"
                )
            }
        }
    }

    // --- OsmAnd-style "Evita strada" roadblock points ---
    fun addAvoidPoint(
        lat: Double,
        lon: Double,
        currentGpsLat: Double?,
        currentGpsLon: Double?,
        profile: ActivityProfile
    ) {
        val nextList = _state.value.avoidPoints + NavRoutePoint(lat, lon)
        _state.value = _state.value.copy(avoidPoints = nextList)
        val snap = _state.value
        if (snap.isPlanning && snap.plannerWaypoints.size >= 2) {
            recalculatePlannedRoute(profile)
        } else if (snap.isActive && snap.route != null && !snap.route.isFollowTrack) {
            val sLat = currentGpsLat ?: snap.route.points.first().lat
            val sLon = currentGpsLon ?: snap.route.points.first().lon
            triggerAutoReroute(sLat, sLon, snap.route, force = true)
        }
    }

    fun removeAvoidPoint(
        index: Int,
        currentGpsLat: Double?,
        currentGpsLon: Double?,
        profile: ActivityProfile
    ) {
        val cur = _state.value.avoidPoints
        if (index !in cur.indices) return
        val nextList = cur.toMutableList().apply { removeAt(index) }
        _state.value = _state.value.copy(avoidPoints = nextList)
        val snap = _state.value
        if (snap.isPlanning && snap.plannerWaypoints.size >= 2) {
            recalculatePlannedRoute(profile)
        } else if (snap.isActive && snap.route != null && !snap.route.isFollowTrack) {
            val sLat = currentGpsLat ?: snap.route.points.first().lat
            val sLon = currentGpsLon ?: snap.route.points.first().lon
            triggerAutoReroute(sLat, sLon, snap.route, force = true)
        }
    }

    fun clearAvoidPoints(
        currentGpsLat: Double?,
        currentGpsLon: Double?,
        profile: ActivityProfile
    ) {
        if (_state.value.avoidPoints.isEmpty()) return
        _state.value = _state.value.copy(avoidPoints = emptyList())
        val snap = _state.value
        if (snap.isPlanning && snap.plannerWaypoints.size >= 2) {
            recalculatePlannedRoute(profile)
        } else if (snap.isActive && snap.route != null && !snap.route.isFollowTrack) {
            val sLat = currentGpsLat ?: snap.route.points.first().lat
            val sLon = currentGpsLon ?: snap.route.points.first().lon
            triggerAutoReroute(sLat, sLon, snap.route, force = true)
        }
    }

    // --- Multi-waypoint Route Planner ("calcolo a tavolino") ---
    fun startPlanner(initialStart: PlannerWaypoint? = null) {
        val existing = _state.value.plannerWaypoints
        val list = if (existing.isNotEmpty()) existing else listOfNotNull(initialStart)
        _state.value = _state.value.copy(
            isPlanning = true,
            plannerWaypoints = list,
            plannerInsertBeforeFinish = false,
            selectedPlannerIndex = null,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            errorMessage = null
        )
    }

    fun openRoutePreview(
        start: PlannerWaypoint,
        destination: PlannerWaypoint,
        profile: ActivityProfile
    ) {
        routeJob?.cancel()
        planJob?.cancel()
        resetAnnouncementState()
        appContext?.let { ctx -> deleteRouteFromDisk(ctx) }
        _state.value = _state.value.copy(
            isActive = false,
            isRerouting = false,
            route = null,
            isOffRoute = false,
            isOnApproach = false,
            hasArrived = false,
            isPlanning = true,
            plannerWaypoints = listOf(start, destination),
            plannerInsertBeforeFinish = true,
            selectedPlannerIndex = null,
            plannerDirectMode = false,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            plannedRoute = null,
            errorMessage = null
        )
        recalculatePlannedRoute(profile)
    }

    fun stopPlanner() {
        planJob?.cancel()
        _state.value = _state.value.copy(
            isPlanning = false,
            isLoading = false,
            plannerWaypoints = emptyList(),
            plannerInsertBeforeFinish = false,
            selectedPlannerIndex = null,
            plannerDirectMode = false,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            plannedRoute = null
        )
    }

    fun togglePlannerDirectMode() {
        _state.value = _state.value.copy(plannerDirectMode = !_state.value.plannerDirectMode)
    }

    fun selectPlannerWaypoint(index: Int?) {
        val wps = _state.value.plannerWaypoints
        val resolved = if (index == null || index !in wps.indices || _state.value.selectedPlannerIndex == index) {
            null
        } else {
            index
        }
        _state.value = _state.value.copy(selectedPlannerIndex = resolved)
    }

    fun addPlannerWaypoint(lat: Double, lon: Double, label: String, profile: ActivityProfile) {
        val snap = _state.value
        val next = if (snap.plannerInsertBeforeFinish && snap.plannerWaypoints.size >= 2) {
            val mutable = snap.plannerWaypoints.toMutableList()
            val insertAt = mutable.lastIndex
            if (snap.plannerDirectMode && insertAt > 0) {
                mutable[insertAt - 1] = mutable[insertAt - 1].copy(directToNext = true)
            }
            mutable.add(insertAt, PlannerWaypoint(lat, lon, label, directToNext = false))
            mutable
        } else {
            val updatedCur = if (snap.plannerDirectMode && snap.plannerWaypoints.isNotEmpty()) {
                val mutable = snap.plannerWaypoints.toMutableList()
                mutable[mutable.lastIndex] = mutable.last().copy(directToNext = true)
                mutable
            } else {
                snap.plannerWaypoints
            }
            updatedCur + PlannerWaypoint(lat, lon, label, directToNext = false)
        }
        _state.value = snap.copy(
            plannerWaypoints = next,
            selectedPlannerIndex = null,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            errorMessage = null
        )
        if (next.size >= 2) {
            recalculatePlannedRoute(profile)
        }
    }

    fun movePlannerWaypoint(index: Int, delta: Int, profile: ActivityProfile) {
        val cur = _state.value.plannerWaypoints
        val target = index + delta
        if (index !in cur.indices || target !in cur.indices || delta == 0) return
        val mutable = cur.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(target, item)
        if (mutable.isNotEmpty()) {
            mutable[mutable.lastIndex] = mutable.last().copy(directToNext = false)
        }
        _state.value = _state.value.copy(
            plannerWaypoints = mutable,
            selectedPlannerIndex = target,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            errorMessage = null
        )
        if (mutable.size >= 2) {
            recalculatePlannedRoute(profile)
        }
    }

    fun removePlannerWaypoint(index: Int, profile: ActivityProfile) {
        val cur = _state.value.plannerWaypoints
        if (index !in cur.indices) return
        val mutable = cur.toMutableList()
        mutable.removeAt(index)
        if (mutable.isNotEmpty()) {
            mutable[mutable.lastIndex] = mutable.last().copy(directToNext = false)
        }
        if (mutable.size < 2) {
            planJob?.cancel()
        }
        _state.value = _state.value.copy(
            plannerWaypoints = mutable,
            plannerInsertBeforeFinish = if (mutable.size < 2) false else _state.value.plannerInsertBeforeFinish,
            selectedPlannerIndex = null,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            plannedRoute = if (mutable.size < 2) null else _state.value.plannedRoute,
            isLoading = false,
            errorMessage = null
        )
        if (mutable.size >= 2) {
            recalculatePlannedRoute(profile)
        }
    }

    fun togglePlannerLegDirect(legIndex: Int, profile: ActivityProfile) {
        val cur = _state.value.plannerWaypoints
        if (legIndex < 0 || legIndex >= cur.lastIndex) return
        val mutable = cur.toMutableList()
        mutable[legIndex] = mutable[legIndex].copy(directToNext = !mutable[legIndex].directToNext)
        _state.value = _state.value.copy(
            plannerWaypoints = mutable,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            errorMessage = null
        )
        recalculatePlannedRoute(profile)
    }

    fun undoPlannerWaypoint(profile: ActivityProfile) {
        val cur = _state.value.plannerWaypoints
        if (cur.isEmpty()) return
        val next = cur.dropLast(1).let { list ->
            if (list.isNotEmpty()) {
                list.dropLast(1) + list.last().copy(directToNext = false)
            } else list
        }
        if (next.size < 2) planJob?.cancel()
        _state.value = _state.value.copy(
            plannerWaypoints = next,
            selectedPlannerIndex = null,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            plannedRoute = if (next.size < 2) null else _state.value.plannedRoute,
            isLoading = false
        )
        if (next.size >= 2) {
            recalculatePlannedRoute(profile)
        }
    }

    fun clearPlannerWaypoints() {
        planJob?.cancel()
        _state.value = _state.value.copy(
            plannerWaypoints = emptyList(),
            plannerInsertBeforeFinish = false,
            selectedPlannerIndex = null,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            plannedRoute = null,
            isLoading = false
        )
    }

    fun recalculatePlannedRoute(profile: ActivityProfile) {
        val snap = _state.value
        val wps = snap.plannerWaypoints
        if (wps.size < 2) return
        val ctx = appContext
        planJob?.cancel()
        _state.value = snap.copy(
            isLoading = true,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            errorMessage = null
        )
        planJob = scope.launch {
            val destLabel = wps.last().label.ifBlank { ctx?.getString(R.string.nav_dest_fallback) ?: "Destinazione" }
            val res = routingClient.fetchMixedPlannerRoute(
                waypoints = wps,
                destLabel = destLabel,
                profile = profile,
                avoidRoads = snap.avoidRoads,
                avoidPoints = snap.avoidPoints,
                routingOptions = snap.routingOptions
            )
            res.onSuccess { route ->
                _state.value = _state.value.copy(
                    isLoading = false,
                    plannedRoute = route,
                    lastPlannerRouteFailed = false,
                    plannerFailureKind = PlannerFailureKind.NONE,
                    plannerFailureDetail = null,
                    errorMessage = null
                )
            }.onFailure { err ->
                val kind = when {
                    err is ValhallaRouteException && err.isDistanceLimitError() -> PlannerFailureKind.DISTANCE_LIMIT
                    err is ValhallaRouteException && err.isNoPathError() -> PlannerFailureKind.NO_PATH
                    else -> PlannerFailureKind.OTHER
                }
                val detail = err.message ?: "offline"
                val profRes = when (profile) {
                    ActivityProfile.HIKE -> R.string.activity_hike_short
                    ActivityProfile.BIKE -> R.string.activity_bike_short
                    ActivityProfile.MOTO -> R.string.activity_moto_short
                    ActivityProfile.DRIVE -> R.string.activity_drive_short
                    ActivityProfile.CUSTOM -> R.string.activity_custom_short
                }
                val userMsg = when (kind) {
                    PlannerFailureKind.DISTANCE_LIMIT -> {
                        val profLabel = ctx?.getString(profRes) ?: profile.name
                        ctx?.getString(R.string.planner_error_too_far, profLabel) ?: detail
                    }
                    else -> ctx?.getString(R.string.nav_error_route, detail) ?: detail
                }
                _state.value = _state.value.copy(
                    isLoading = false,
                    lastPlannerRouteFailed = true,
                    plannerFailureKind = kind,
                    plannerFailureDetail = detail,
                    errorMessage = userMsg
                )
            }
        }
    }

    fun activatePlannedRoute(onReady: (() -> Unit)? = null) {
        val ctx = appContext ?: return
        val planned = _state.value.plannedRoute ?: return
        resetAnnouncementState()
        saveRouteToDisk(ctx, planned)
        val firstStepIdx = if (planned.steps.size > 1 && planned.steps[0].type == NavManeuverType.START) 1 else 0
        val distNext = computeDistanceAlongFrom(planned, 0, planned.steps[firstStepIdx].startIndex)
        _state.value = _state.value.copy(
            isPlanning = false,
            plannerWaypoints = emptyList(),
            plannerInsertBeforeFinish = false,
            selectedPlannerIndex = null,
            plannerDirectMode = false,
            lastPlannerRouteFailed = false,
            plannerFailureKind = PlannerFailureKind.NONE,
            plannerFailureDetail = null,
            plannedRoute = null,
            isActive = true,
            isLoading = false,
            isRerouting = false,
            route = planned,
            currentStepIndex = firstStepIdx,
            distanceToNextM = distNext,
            remainingDistanceM = planned.totalDistanceM,
            remainingDurationSec = planned.totalDurationSec,
            isOffRoute = false,
            isOnApproach = false,
            hasArrived = false,
            errorMessage = null
        )
        onReady?.invoke()
        if (_state.value.voiceEnabled) {
            voiceEngine?.let { ve ->
                val s = ctx.getString(R.string.nav_tts_started)
                val next = ve.formatUpcomingSpeech(planned.steps[firstStepIdx], distNext)
                ve.speak("$s. $next")
            }
        }
    }

    // --- Offline GPX "Segui traccia" (with reverse, nearest-point join & optional OSM approach) ---
    fun startFollowTrack(
        context: Context,
        title: String,
        profile: ActivityProfile,
        points: List<TrackPointEntity>,
        voiceEnabled: Boolean,
        reverse: Boolean = false,
        startFromNearest: Boolean = false,
        navigateToStart: Boolean = false,
        currentGpsLat: Double? = null,
        currentGpsLon: Double? = null,
        onReady: (() -> Unit)? = null,
        onApproachFallback: (() -> Unit)? = null
    ): Boolean {
        if (points.size < 2) return false
        val ctx = context.applicationContext
        init(ctx, _state.value.avoidRoads, voiceEnabled)

        val ordered = if (reverse) points.reversed() else points
        val joinIdx = if (startFromNearest && currentGpsLat != null && currentGpsLon != null) {
            findNearestPointIndex(ordered, currentGpsLat, currentGpsLon)
                .coerceIn(0, (ordered.size - 2).coerceAtLeast(0))
        } else {
            0
        }
        val activeSlice = if (joinIdx > 0 && isClosedLoopTrack(ordered)) {
            // Rotate closed loops so starting from the nearest point still rides the full loop
            // instead of discarding earlier points and immediately triggering arrival.
            ordered.subList(joinIdx, ordered.size) + ordered.subList(1, joinIdx + 1)
        } else {
            ordered.subList(joinIdx, ordered.size)
        }
        val trackRoute = GpxTurnExtractor.buildFollowRoute(title, profile, activeSlice, isReversed = reverse) ?: return false

        routeJob?.cancel()
        planJob?.cancel()
        resetAnnouncementState()

        val entryPt = trackRoute.points.first()
        val distToEntry = if (currentGpsLat != null && currentGpsLon != null) {
            GeoUtils.haversineMeters(currentGpsLat, currentGpsLon, entryPt.lat, entryPt.lon)
        } else {
            0.0
        }

        val shouldFetchApproach = navigateToStart &&
            currentGpsLat != null &&
            currentGpsLon != null &&
            distToEntry >= 60.0

        if (!shouldFetchApproach) {
            activateFollowRoute(ctx, trackRoute, voiceEnabled, isApproach = false, onReady = onReady)
            return true
        }

        val avoidRoads = _state.value.avoidRoads
        val avoidPts = _state.value.avoidPoints
        _state.value = _state.value.copy(
            isPlanning = false,
            plannerWaypoints = emptyList(),
            plannedRoute = null,
            isLoading = true,
            isRerouting = false,
            errorMessage = null,
            hasArrived = false,
            isOffRoute = false,
            voiceEnabled = voiceEnabled
        )
        val routingOptions = _state.value.routingOptions
        routeJob = scope.launch {
            val res = routingClient.fetchRoute(
                startLat = currentGpsLat,
                startLon = currentGpsLon,
                destLat = entryPt.lat,
                destLon = entryPt.lon,
                destLabel = title,
                profile = profile,
                avoidRoads = avoidRoads,
                avoidPoints = avoidPts,
                routingOptions = routingOptions
            )
            res.onSuccess { approach ->
                val merged = mergeApproachWithFollowTrack(approach, trackRoute)
                activateFollowRoute(ctx, merged, voiceEnabled, isApproach = true, onReady = onReady)
            }.onFailure {
                onApproachFallback?.invoke()
                activateFollowRoute(ctx, trackRoute, voiceEnabled, isApproach = false, onReady = onReady)
            }
        }
        return true
    }

    /** Reverses the currently active GPX follow-track in place (offline, from nearest point if GPS fix available). */
    fun reverseActiveFollowTrack(
        currentGpsLat: Double? = null,
        currentGpsLon: Double? = null
    ): Boolean {
        val ctx = appContext ?: return false
        val current = _state.value.route ?: return false
        if (!current.isFollowTrack) return false
        val startOffset = current.followTrackStartIndex.coerceIn(0, (current.points.size - 2).coerceAtLeast(0))
        val gpxOnly = current.points.subList(startOffset, current.points.size)
        if (gpxOnly.size < 2) return false
        val reversedCoords = gpxOnly.reversed()
        val joinIdx = if (currentGpsLat != null && currentGpsLon != null) {
            var bestIdx = 0
            var bestDist = Double.MAX_VALUE
            for (i in reversedCoords.indices) {
                val d = GeoUtils.haversineMeters(currentGpsLat, currentGpsLon, reversedCoords[i].lat, reversedCoords[i].lon)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            bestIdx.coerceIn(0, (reversedCoords.size - 2).coerceAtLeast(0))
        } else {
            0
        }
        val isLoop = reversedCoords.size >= 4 &&
            GeoUtils.haversineMeters(
                reversedCoords.first().lat, reversedCoords.first().lon,
                reversedCoords.last().lat, reversedCoords.last().lon
            ) <= 250.0 &&
            polylineLengthMeters(reversedCoords) >= 500.0
        val slice = if (joinIdx > 0 && isLoop) {
            reversedCoords.subList(joinIdx, reversedCoords.size) + reversedCoords.subList(1, joinIdx + 1)
        } else {
            reversedCoords.subList(joinIdx, reversedCoords.size)
        }
        val newRoute = GpxTurnExtractor.buildFollowRouteFromCoords(
            title = current.destLabel,
            profile = current.profile,
            rawPoints = slice,
            isReversed = !current.isReversed
        ) ?: return false
        routeJob?.cancel()
        resetAnnouncementState()
        saveRouteToDisk(ctx, newRoute)
        val firstStepIdx = if (newRoute.steps.size > 1 && newRoute.steps[0].type == NavManeuverType.START) 1 else 0
        val distNext = computeDistanceAlongFrom(newRoute, 0, newRoute.steps[firstStepIdx].startIndex)
        _state.value = _state.value.copy(
            isActive = true,
            isLoading = false,
            isRerouting = false,
            route = newRoute,
            currentStepIndex = firstStepIdx,
            distanceToNextM = distNext,
            remainingDistanceM = newRoute.totalDistanceM,
            remainingDurationSec = newRoute.totalDurationSec,
            isOffRoute = false,
            isOnApproach = false,
            hasArrived = false,
            errorMessage = null
        )
        if (_state.value.voiceEnabled) {
            voiceEngine?.let { ve ->
                val msg = ctx.getString(R.string.nav_tts_reversed)
                val next = ve.formatUpcomingSpeech(newRoute.steps[firstStepIdx], distNext)
                ve.speak("$msg. $next")
            }
        }
        return true
    }

    internal fun activateFollowRoute(
        ctx: Context,
        route: NavRoute,
        voiceEnabled: Boolean,
        isApproach: Boolean,
        onReady: (() -> Unit)? = null
    ) {
        saveRouteToDisk(ctx, route)
        val firstStepIdx = if (route.steps.size > 1 && route.steps[0].type == NavManeuverType.START) 1 else 0
        val distNext = computeDistanceAlongFrom(route, 0, route.steps[firstStepIdx].startIndex)
        _state.value = _state.value.copy(
            isPlanning = false,
            plannerWaypoints = emptyList(),
            plannerInsertBeforeFinish = false,
            plannedRoute = null,
            isActive = true,
            isLoading = false,
            isRerouting = false,
            route = route,
            currentStepIndex = firstStepIdx,
            distanceToNextM = distNext,
            remainingDistanceM = route.totalDistanceM,
            remainingDurationSec = route.totalDurationSec,
            isOffRoute = false,
            isOnApproach = isApproach && route.followTrackStartIndex > 0,
            hasArrived = false,
            voiceEnabled = voiceEnabled,
            errorMessage = null
        )
        onReady?.invoke()
        if (voiceEnabled) {
            voiceEngine?.let { ve ->
                val res = if (isApproach) R.string.nav_tts_follow_approach else R.string.nav_tts_follow_started
                val s = ctx.getString(res)
                val next = ve.formatUpcomingSpeech(route.steps[firstStepIdx], distNext)
                ve.speak("$s. $next")
            }
        }
    }

    private fun findNearestPointIndex(points: List<TrackPointEntity>, lat: Double, lon: Double): Int {
        var bestIdx = 0
        var bestDist = Double.MAX_VALUE
        for (i in points.indices) {
            val d = GeoUtils.haversineMeters(lat, lon, points[i].lat, points[i].lon)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    internal fun mergeApproachWithFollowTrack(approach: NavRoute, trackRoute: NavRoute): NavRoute {
        val approachOffset = (approach.points.size - 1).coerceAtLeast(0)
        val mergedPoints = approach.points + trackRoute.points.drop(1)
        val mergedSteps = ArrayList<NavStep>(approach.steps.size + trackRoute.steps.size)
        for (s in approach.steps) {
            if (s.type != NavManeuverType.ARRIVE) {
                mergedSteps.add(s)
            }
        }
        for (s in trackRoute.steps) {
            val mappedType = if (s.type == NavManeuverType.START) NavManeuverType.CONTINUE else s.type
            mergedSteps.add(
                s.copy(
                    type = mappedType,
                    startIndex = (s.startIndex + approachOffset).coerceIn(0, mergedPoints.lastIndex),
                    endIndex = (s.endIndex + approachOffset).coerceIn(0, mergedPoints.lastIndex)
                )
            )
        }
        return NavRoute(
            destLat = trackRoute.destLat,
            destLon = trackRoute.destLon,
            destLabel = trackRoute.destLabel,
            profile = trackRoute.profile,
            avoidRoads = approach.avoidRoads,
            points = mergedPoints,
            steps = mergedSteps,
            totalDistanceM = approach.totalDistanceM + trackRoute.totalDistanceM,
            totalDurationSec = approach.totalDurationSec + trackRoute.totalDurationSec,
            provider = "${approach.provider}+GPX",
            isFollowTrack = true,
            isReversed = trackRoute.isReversed,
            followTrackStartIndex = approachOffset
        )
    }

    // --- Point-to-Point Online OSM Navigation ---
    fun startNavigation(
        context: Context,
        startLat: Double,
        startLon: Double,
        destLat: Double,
        destLon: Double,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean,
        voiceEnabled: Boolean,
        startHeadingDeg: Float? = null,
        onReady: (() -> Unit)? = null
    ) {
        val ctx = context.applicationContext
        init(ctx, avoidRoads, voiceEnabled)
        routeJob?.cancel()
        resetAnnouncementState()

        _state.value = _state.value.copy(
            isLoading = true,
            isRerouting = false,
            errorMessage = null,
            hasArrived = false,
            isOffRoute = false,
            avoidRoads = avoidRoads,
            voiceEnabled = voiceEnabled
        )

        val effectiveHeading = startHeadingDeg ?: lastMovingBearingDeg?.takeIf { lastSpeedMs >= 1.5f }
        val avoidPts = _state.value.avoidPoints
        val routingOptions = _state.value.routingOptions
        routeJob = scope.launch {
            val res = routingClient.fetchRoute(
                startLat = startLat,
                startLon = startLon,
                destLat = destLat,
                destLon = destLon,
                destLabel = destLabel,
                profile = profile,
                avoidRoads = avoidRoads,
                avoidPoints = avoidPts,
                startHeadingDeg = effectiveHeading,
                routingOptions = routingOptions
            )
            res.onSuccess { route ->
                saveRouteToDisk(ctx, route)
                val firstStepIdx = if (route.steps.size > 1 && route.steps[0].type == NavManeuverType.START) 1 else 0
                val distNext = computeDistanceAlongFrom(route, 0, route.steps[firstStepIdx].startIndex)
                _state.value = _state.value.copy(
                    isActive = true,
                    isLoading = false,
                    isRerouting = false,
                    route = route,
                    currentStepIndex = firstStepIdx,
                    distanceToNextM = distNext,
                    remainingDistanceM = route.totalDistanceM,
                    remainingDurationSec = route.totalDurationSec,
                    isOffRoute = false,
                    hasArrived = false,
                    errorMessage = null
                )
                onReady?.invoke()
                if (_state.value.voiceEnabled) {
                    val step = route.steps[firstStepIdx]
                    val spoken = voiceEngine?.let { ve ->
                        val startPhrase = ctx.getString(R.string.nav_tts_started)
                        val nextPhrase = ve.formatUpcomingSpeech(step, distNext)
                        "$startPhrase. $nextPhrase"
                    }
                    if (!spoken.isNullOrBlank()) voiceEngine?.speak(spoken)
                }
            }.onFailure { err ->
                _state.value = _state.value.copy(
                    isLoading = false,
                    isRerouting = false,
                    errorMessage = ctx.getString(R.string.nav_error_route, err.message ?: "offline")
                )
            }
        }
    }

    fun stopNavigation() {
        routeJob?.cancel()
        voiceEngine?.stop()
        resetAnnouncementState()
        appContext?.let { deleteRouteFromDisk(it) }
        _state.value = _state.value.copy(
            isActive = false,
            isLoading = false,
            isRerouting = false,
            route = null,
            currentStepIndex = 0,
            distanceToNextM = 0.0,
            remainingDistanceM = 0.0,
            remainingDurationSec = 0.0,
            isOffRoute = false,
            isOnApproach = false,
            hasArrived = false,
            errorMessage = null
        )
    }

    fun repeatCurrentInstruction() {
        val snap = _state.value
        val step = snap.currentStep ?: return
        val ve = voiceEngine ?: return
        val text = if (snap.hasArrived) {
            appContext?.getString(R.string.nav_dir_arrive) ?: ""
        } else if (snap.distanceToNextM <= immediateThreshold(snap.route?.profile ?: ActivityProfile.BIKE, lastSpeedMs) * 1.4) {
            ve.formatActionText(step)
        } else {
            ve.formatUpcomingSpeech(step, snap.distanceToNextM)
        }
        ve.speak(text, flush = true)
    }

    fun currentNotificationSummary(): String? {
        val snap = _state.value
        if (!snap.isActive || snap.route == null) return null
        val step = snap.currentStep ?: return null
        val ve = voiceEngine ?: return null
        val action = ve.formatActionText(step)
        return "${GeoUtils.formatDistance(snap.distanceToNextM)} • $action"
    }

    /** Called on every live GPS fix from LocationRecordingService (background-safe). */
    fun onLocationUpdate(
        lat: Double,
        lon: Double,
        bearingDeg: Float? = null,
        speedMs: Float? = null,
        accuracyM: Float? = null
    ) {
        if (speedMs != null && speedMs.isFinite()) {
            lastSpeedMs = speedMs
        }
        if (bearingDeg != null && bearingDeg.isFinite() && (speedMs ?: 0f) >= 1.5f) {
            lastMovingBearingDeg = ((bearingDeg % 360f) + 360f) % 360f
        }
        val snap = _state.value
        val route = snap.route ?: return
        if (!snap.isActive || snap.hasArrived) return

        val pts = route.points
        if (pts.size < 2) return

        val safeAcc = accuracyM?.takeIf { it.isFinite() && it >= 0f } ?: 0f
        // OsmAnd RoutingHelper posTolerance pattern: profile base + live GPS accuracy, times deviation multiplier
        val basePosTol = when (route.profile) {
            ActivityProfile.HIKE, ActivityProfile.CUSTOM -> 28.0
            ActivityProfile.BIKE -> 32.0
            ActivityProfile.MOTO, ActivityProfile.DRIVE -> 42.0
        }
        val posTolerance = basePosTol + safeAcc.coerceIn(0f, 35f)
        val offRouteThreshold = posTolerance * 1.75
        val isReliableFix = safeAcc <= 45f
        val activeSpeed = speedMs?.takeIf { it.isFinite() } ?: 0f
        val activeBearing = bearingDeg?.takeIf { it.isFinite() && activeSpeed >= 1.5f }
            ?.let { ((it % 360f) + 360f) % 360f }

        val prevMatched = lastMatchedIndex
        // Prefer a local window around lastMatchedIndex so closed loops / out-and-backs
        // never jump straight from start to finish on fix #1; fall back to full scan if off-route.
        val approachSplit = if (route.isFollowTrack) route.followTrackStartIndex.coerceIn(0, pts.lastIndex) else 0
        val gpxLen = pts.size - approachSplit
        val minWindowIdx = if (route.isFollowTrack && approachSplit > 0 && lastMatchedIndex > approachSplit + (gpxLen / 2)) {
            approachSplit + (gpxLen / 2)
        } else if (lastMatchedIndex > pts.size / 2) {
            pts.size / 2
        } else {
            0
        }
        val winStart = (lastMatchedIndex - 4).coerceAtLeast(minWindowIdx)
        val winEnd = (lastMatchedIndex + 50).coerceAtMost(pts.lastIndex)
        var bestIdx = winStart
        var bestDistM = Double.MAX_VALUE
        var bestScore = Double.MAX_VALUE
        // Measure perpendicular distance to each segment (not just vertices!) so sparse straight roads stay matched.
        // Add a soft OsmAnd-style heading tie-breaker so overlapping out-and-back / hairpin segments stay locked
        // to the side traveling in the user's direction.
        for (i in winStart..winEnd) {
            val dSeg = if (i < pts.lastIndex) {
                GeoUtils.pointToSegmentMeters(lat, lon, pts[i].lat, pts[i].lon, pts[i + 1].lat, pts[i + 1].lon)
            } else {
                GeoUtils.haversineMeters(lat, lon, pts[i].lat, pts[i].lon)
            }
            var headingPenalty = 0.0
            if (activeBearing != null && i < pts.lastIndex) {
                val segLen = GeoUtils.haversineMeters(pts[i].lat, pts[i].lon, pts[i + 1].lat, pts[i + 1].lon)
                if (segLen >= 4.0) {
                    val segBrg = GeoUtils.bearingDegrees(pts[i].lat, pts[i].lon, pts[i + 1].lat, pts[i + 1].lon)
                    val hDiff = GeoUtils.angleDiffDegrees(activeBearing, segBrg)
                    if (hDiff > 90f) {
                        headingPenalty = ((hDiff - 90f) / 90f) * 14.0
                    }
                }
            }
            val score = dSeg + (if (i < lastMatchedIndex) 8.0 else 0.0) + headingPenalty
            if (score < bestScore) {
                bestScore = score
                bestDistM = dSeg
                bestIdx = i
            }
        }
        // When standing directly on the end vertex of the matched segment (e.g., join point or finish),
        // advance to that vertex cleanly instead of lingering on the preceding segment.
        if (bestIdx < pts.lastIndex) {
            val dEnd = GeoUtils.haversineMeters(lat, lon, pts[bestIdx + 1].lat, pts[bestIdx + 1].lon)
            if (dEnd <= 6.0 && bestIdx + 1 <= winEnd) {
                bestIdx++
            }
        }
        if (bestDistM > offRouteThreshold) {
            var globalIdx = 0
            var globalDist = Double.MAX_VALUE
            for (i in pts.indices) {
                val dSeg = if (i < pts.lastIndex) {
                    GeoUtils.pointToSegmentMeters(lat, lon, pts[i].lat, pts[i].lon, pts[i + 1].lat, pts[i + 1].lon)
                } else {
                    GeoUtils.haversineMeters(lat, lon, pts[i].lat, pts[i].lon)
                }
                if (dSeg < globalDist) {
                    globalDist = dSeg
                    globalIdx = i
                }
            }
            // Do not jump from the very start straight onto the tail of a closed loop
            val isLoopStartJump = lastMatchedIndex < (pts.size / 4) && globalIdx > (pts.size * 3 / 4) && bestDistM <= offRouteThreshold * 1.8
            val tailWindow = if (gpxLen > 12) (gpxLen / 4).coerceAtLeast(10) else (gpxLen / 3).coerceAtLeast(1)
            val tailStartIdx = (pts.lastIndex - tailWindow).coerceAtLeast(approachSplit + 2)
            // During approach leg, never jump straight over the GPX route to the final stretch
            val isApproachToEndJump = route.isFollowTrack &&
                approachSplit > 0 &&
                lastMatchedIndex < approachSplit &&
                gpxLen >= 4 &&
                globalIdx > tailStartIdx
            if (!isLoopStartJump && !isApproachToEndJump && globalDist < bestDistM) {
                bestIdx = globalIdx
                bestDistM = globalDist
            }
        }
        // While on the approach leg of a GPX route, cap sudden jumps past the join zone
        if (route.isFollowTrack && approachSplit > 0 && prevMatched < approachSplit && gpxLen >= 4) {
            val tailWindow = if (gpxLen > 12) (gpxLen / 4).coerceAtLeast(10) else (gpxLen / 3).coerceAtLeast(1)
            val tailStartIdx = (pts.lastIndex - tailWindow).coerceAtLeast(approachSplit + 2)
            val maxJumpIntoTrack = (approachSplit + minOf(6, (gpxLen / 2).coerceAtLeast(1))).coerceAtMost(pts.lastIndex)
            if (bestIdx > tailStartIdx) {
                bestIdx = approachSplit.coerceAtMost(maxJumpIntoTrack)
                bestDistM = GeoUtils.haversineMeters(lat, lon, pts[bestIdx].lat, pts[bestIdx].lon)
            }
        }
        lastMatchedIndex = bestIdx

        val isOnApproachNow = route.isFollowTrack && approachSplit > 0 && bestIdx < approachSplit
        if (route.isFollowTrack && approachSplit > 0 && !joinedTrackSpoken &&
            prevMatched < approachSplit && bestIdx >= approachSplit
        ) {
            joinedTrackSpoken = true
            if (snap.voiceEnabled) {
                appContext?.getString(R.string.nav_tts_joined_track)?.let { voiceEngine?.speak(it) }
            }
        }

        val remDist = computeDistanceAlongFrom(route, bestIdx, pts.lastIndex)
        val arrivalDist = GeoUtils.haversineMeters(lat, lon, route.destLat, route.destLon)
        val arriveThreshold = when (route.profile) {
            ActivityProfile.HIKE -> 22.0
            ActivityProfile.BIKE -> 28.0
            ActivityProfile.MOTO, ActivityProfile.DRIVE -> 40.0
            ActivityProfile.CUSTOM -> 25.0
        }
        val minJoinSteps = when {
            gpxLen <= 2 -> 0
            gpxLen <= 12 -> (gpxLen / 3).coerceAtLeast(1)
            else -> 4
        }
        val passedJoinMargin = !route.isFollowTrack || approachSplit == 0 || bestIdx >= approachSplit + minJoinSteps
        val endMargin = if (route.isFollowTrack && approachSplit > 0 && gpxLen <= 12) {
            (gpxLen / 4).coerceAtLeast(1)
        } else {
            12
        }
        val nearEndOfRoute = bestIdx >= (pts.size - 1 - endMargin).coerceAtLeast(0) || remDist <= arriveThreshold * 3.5
        if (!isOnApproachNow && passedJoinMargin && arrivalDist <= arriveThreshold && nearEndOfRoute) {
            _state.value = snap.copy(
                hasArrived = true,
                isOffRoute = false,
                isOnApproach = false,
                distanceToNextM = arrivalDist,
                remainingDistanceM = 0.0,
                remainingDurationSec = 0.0,
                currentStepIndex = route.steps.lastIndex
            )
            if (snap.voiceEnabled) {
                appContext?.getString(R.string.nav_dir_arrive)?.let { voiceEngine?.speak(it) }
            }
            appContext?.let { deleteRouteFromDisk(it) }
            return
        }

        // Detect wrong-way travel while clearly moving (OsmAnd identifyUTurnIsNeeded >= 135°).
        // Look ~20 m ahead along the route rather than fixed 2 vertices so tight GPX switchbacks don't false-fire.
        val wrongWayBearing = activeBearing?.takeIf { activeSpeed >= 2.0f }
        var isWrongWayConfirmed = false
        if (wrongWayBearing != null && bestDistM <= offRouteThreshold && bestIdx < pts.lastIndex) {
            var aheadIdx = bestIdx
            var aheadDist = 0.0
            while (aheadIdx < pts.lastIndex && aheadDist < 20.0) {
                aheadDist += GeoUtils.haversineMeters(
                    pts[aheadIdx].lat, pts[aheadIdx].lon,
                    pts[aheadIdx + 1].lat, pts[aheadIdx + 1].lon
                )
                aheadIdx++
            }
            if (aheadIdx > bestIdx && aheadDist >= 10.0) {
                val segBrg = GeoUtils.bearingDegrees(pts[bestIdx].lat, pts[bestIdx].lon, pts[aheadIdx].lat, pts[aheadIdx].lon)
                val diff = GeoUtils.angleDiffDegrees(wrongWayBearing, segBrg)
                if (diff >= 135f) {
                    consecutiveWrongWay++
                } else {
                    consecutiveWrongWay = 0
                    wrongWaySpoken = false
                }
                isWrongWayConfirmed = consecutiveWrongWay >= 2
            }
        } else if (activeSpeed < 1.0f) {
            // Keep count when momentarily stopped at a light
        } else {
            consecutiveWrongWay = 0
            wrongWaySpoken = false
        }

        val nowMs = System.currentTimeMillis()
        if (isWrongWayConfirmed) {
            if (!route.isFollowTrack) {
                if (!snap.isRerouting && nowMs - lastRerouteMs >= rerouteEvalWaitMs) {
                    lastRerouteMs = nowMs
                    consecutiveWrongWay = 0
                    triggerAutoReroute(lat, lon, route, force = false, startHeadingDeg = wrongWayBearing)
                }
            } else if (!wrongWaySpoken && snap.voiceEnabled) {
                wrongWaySpoken = true
                appContext?.getString(R.string.nav_dir_uturn)?.let {
                    voiceEngine?.speak(it, tag = "wrong_way")
                }
            }
        }

        // OsmAnd-style off-route hysteresis & recovery (#16571):
        // Enter after 3 consecutive reliable fixes > offRouteThreshold;
        // exit immediately at <= 0.65x threshold or after 2 reliable fixes <= threshold.
        val isOff = bestDistM > offRouteThreshold
        if (isOff) {
            consecutiveBackOnRoute = 0
            if (isReliableFix) {
                consecutiveOffRoute++
                if (consecutiveOffRoute >= 3) {
                    isOffRouteConfirmed = true
                }
            }
        } else {
            consecutiveOffRoute = 0
            if (isOffRouteConfirmed) {
                if (bestDistM <= offRouteThreshold * 0.65) {
                    isOffRouteConfirmed = false
                    consecutiveBackOnRoute = 0
                } else if (isReliableFix) {
                    consecutiveBackOnRoute++
                    if (consecutiveBackOnRoute >= 2) {
                        isOffRouteConfirmed = false
                        consecutiveBackOnRoute = 0
                    }
                }
            }
            if (!isOffRouteConfirmed && offRouteSpoken) {
                if (bestDistM <= offRouteThreshold * 0.45 && snap.voiceEnabled && route.isFollowTrack) {
                    appContext?.getString(R.string.nav_tts_back_on_route)?.let {
                        voiceEngine?.speak(it, tag = "route_status")
                    }
                }
                offRouteSpoken = false
                offRouteRepeatIntervalMs = 0L
                lastOffRouteSpokenMs = 0L
                rerouteEvalWaitMs = REROUTE_BASE_COOLDOWN_MS
            }
        }

        val confirmedOffRoute = isOffRouteConfirmed
        if (confirmedOffRoute) {
            if (snap.voiceEnabled) {
                val shouldRepeat = !offRouteSpoken ||
                    (offRouteRepeatIntervalMs > 0L && nowMs - lastOffRouteSpokenMs >= offRouteRepeatIntervalMs)
                if (shouldRepeat) {
                    offRouteSpoken = true
                    lastOffRouteSpokenMs = nowMs
                    offRouteRepeatIntervalMs = if (offRouteRepeatIntervalMs == 0L) {
                        OFF_ROUTE_INITIAL_REPEAT_MS
                    } else {
                        (offRouteRepeatIntervalMs * 2.5).toLong().coerceAtMost(OFF_ROUTE_MAX_REPEAT_MS)
                    }
                    appContext?.getString(R.string.nav_tts_off_route)?.let {
                        voiceEngine?.speak(it, tag = "route_status")
                    }
                }
            }
            // Do NOT auto-reroute GPX follow-track: keep user strictly on their chosen GPX!
            if (!route.isFollowTrack) {
                if (!snap.isRerouting && nowMs - lastRerouteMs >= rerouteEvalWaitMs) {
                    lastRerouteMs = nowMs
                    triggerAutoReroute(
                        lat,
                        lon,
                        route,
                        force = false,
                        startHeadingDeg = activeBearing ?: lastMovingBearingDeg?.takeIf { lastSpeedMs >= 1.5f }
                    )
                }
            }
        }

        val currentIdx = snap.currentStepIndex.coerceIn(0, route.steps.lastIndex)
        var nextIdx = currentIdx
        while (nextIdx < route.steps.lastIndex && route.steps[nextIdx].startIndex <= bestIdx + 1) {
            val maneuverPt = pts[route.steps[nextIdx].startIndex]
            val distToTurn = GeoUtils.haversineMeters(lat, lon, maneuverPt.lat, maneuverPt.lon)
            if (bestIdx >= route.steps[nextIdx].startIndex + 1 || distToTurn < 14.0) {
                nextIdx++
            } else {
                break
            }
        }
        if (nextIdx == 0 && route.steps.size > 1 && route.steps[0].type == NavManeuverType.START) {
            nextIdx = 1
        }

        val step = route.steps[nextIdx]
        val distToNext = computeDistanceAlongFrom(route, bestIdx, step.startIndex).let { along ->
            when {
                step.type == NavManeuverType.ARRIVE && remDist > 100.0 -> remDist
                along < 1.0 -> GeoUtils.haversineMeters(lat, lon, pts[step.startIndex].lat, pts[step.startIndex].lon)
                else -> along
            }
        }
        val speedRatio = if (route.totalDistanceM > 10.0) (remDist / route.totalDistanceM).coerceIn(0.0, 1.0) else 0.0
        val remSec = route.totalDurationSec * speedRatio

        _state.value = snap.copy(
            currentStepIndex = nextIdx,
            distanceToNextM = distToNext,
            remainingDistanceM = remDist,
            remainingDurationSec = remSec,
            isOffRoute = confirmedOffRoute,
            isOnApproach = isOnApproachNow
        )

        if (snap.voiceEnabled && !confirmedOffRoute && step.type != NavManeuverType.START) {
            val speedForTiming = if (activeSpeed >= 0.8f) activeSpeed else lastSpeedMs
            val nowThresh = immediateThreshold(route.profile, speedForTiming)
            val preThresh = preAlertThreshold(route.profile, speedForTiming)

            // OsmAnd VoiceRouter "then" chaining: if a real turn follows right after this one, speak both together
            val followUpIdx = nextIdx + 1
            val followUpCandidate = route.steps.getOrNull(followUpIdx)
            val followUpGapM = if (followUpCandidate != null) {
                computeDistanceAlongFrom(route, step.startIndex, followUpCandidate.startIndex)
            } else {
                Double.MAX_VALUE
            }
            val chainLimitM = (nowThresh + 25.0).coerceAtMost(75.0)
            val followUpToChain = followUpCandidate?.takeIf {
                it.type != NavManeuverType.START &&
                    it.type != NavManeuverType.CONTINUE &&
                    it.type != NavManeuverType.ARRIVE &&
                    followUpGapM <= chainLimitM
            }

            if (distToNext <= nowThresh && nextIdx !in announcedNowSteps) {
                announcedNowSteps.add(nextIdx)
                announcedPreSteps.add(nextIdx)
                if (followUpToChain != null) {
                    announcedPreSteps.add(followUpIdx)
                }
                voiceEngine?.let { ve ->
                    ve.speak(ve.formatChainedActionText(step, followUpToChain), tag = "turn_now_$nextIdx")
                }
            } else if (distToNext in (nowThresh + 10.0)..preThresh && nextIdx !in announcedPreSteps) {
                announcedPreSteps.add(nextIdx)
                if (followUpToChain != null) {
                    announcedPreSteps.add(followUpIdx)
                }
                voiceEngine?.let { ve ->
                    ve.speak(ve.formatUpcomingSpeech(step, distToNext, followUpToChain), tag = "turn_pre_$nextIdx")
                }
            }
        }
    }

    private fun triggerAutoReroute(
        lat: Double,
        lon: Double,
        oldRoute: NavRoute,
        force: Boolean,
        startHeadingDeg: Float? = null
    ) {
        val ctx = appContext ?: return
        _state.value = _state.value.copy(isRerouting = true, errorMessage = null)
        routeJob?.cancel()
        val effectiveHeading = startHeadingDeg ?: lastMovingBearingDeg?.takeIf { lastSpeedMs >= 1.5f }
        val avoidPts = _state.value.avoidPoints
        val routingOptions = _state.value.routingOptions
        routeJob = scope.launch {
            val res = routingClient.fetchRoute(
                startLat = lat,
                startLon = lon,
                destLat = oldRoute.destLat,
                destLon = oldRoute.destLon,
                destLabel = oldRoute.destLabel,
                profile = oldRoute.profile,
                avoidRoads = oldRoute.avoidRoads,
                avoidPoints = avoidPts,
                startHeadingDeg = effectiveHeading,
                routingOptions = routingOptions
            )
            res.onSuccess { newRoute ->
                val prevWaitMs = rerouteEvalWaitMs
                resetAnnouncementState()
                // OsmAnd RouteRecalculationHelper: gentle backoff on successive auto-reroutes (prevents flapping)
                rerouteEvalWaitMs = if (force) {
                    REROUTE_BASE_COOLDOWN_MS
                } else {
                    (prevWaitMs * 3L / 2L).coerceIn(REROUTE_BASE_COOLDOWN_MS, REROUTE_MAX_COOLDOWN_MS)
                }
                saveRouteToDisk(ctx, newRoute)
                val firstStepIdx = if (newRoute.steps.size > 1 && newRoute.steps[0].type == NavManeuverType.START) 1 else 0
                val distNext = computeDistanceAlongFrom(newRoute, 0, newRoute.steps[firstStepIdx].startIndex)
                _state.value = _state.value.copy(
                    isActive = true,
                    isRerouting = false,
                    isOffRoute = false,
                    route = newRoute,
                    currentStepIndex = firstStepIdx,
                    distanceToNextM = distNext,
                    remainingDistanceM = newRoute.totalDistanceM,
                    remainingDurationSec = newRoute.totalDurationSec,
                    errorMessage = null
                )
                if (_state.value.voiceEnabled && !force) {
                    voiceEngine?.let { ve ->
                        val rerouted = ctx.getString(R.string.nav_tts_rerouted)
                        ve.speak("$rerouted. ${ve.formatUpcomingSpeech(newRoute.steps[firstStepIdx], distNext)}")
                    }
                }
            }.onFailure { err ->
                // OsmAnd RouteRecalculationHelper Issue #3899: exponential backoff up to 2 min when offline
                rerouteEvalWaitMs = (rerouteEvalWaitMs * 3L / 2L).coerceIn(REROUTE_BASE_COOLDOWN_MS, REROUTE_MAX_COOLDOWN_MS)
                _state.value = _state.value.copy(
                    isRerouting = false,
                    errorMessage = if (force) ctx.getString(R.string.nav_error_route, err.message ?: "offline") else null
                )
            }
        }
    }

    /** OsmAnd AnnounceTimeDistances-based pre-alert distance (22 s lead scaled by live speed). */
    internal fun preAlertThreshold(profile: ActivityProfile, speedMs: Float = 0f): Double {
        val defaultSpeed = defaultProfileSpeedMs(profile)
        val effSpeed: Double = if (speedMs.isFinite() && speedMs >= 0.8f) speedMs.toDouble() else defaultSpeed
        val nowThresh = immediateThreshold(profile, effSpeed.toFloat())
        val baseTurnIn = defaultSpeed * 22.0
        val scaled = maxOf(baseTurnIn, (effSpeed / defaultSpeed) * baseTurnIn)
        return when (profile) {
            ActivityProfile.HIKE, ActivityProfile.CUSTOM -> scaled.coerceIn(65.0, 120.0)
            ActivityProfile.BIKE -> scaled.coerceIn(110.0, 280.0)
            ActivityProfile.MOTO, ActivityProfile.DRIVE -> scaled.coerceIn(220.0, 520.0)
        }.coerceAtLeast(nowThresh + 30.0)
    }

    /**
     * OsmAnd AnnounceTimeDistances TURN_NOW formula with Issue #17376 low-speed scaling:
     * base = max(POSITIONING_TOLERANCE_M, defaultSpeed * min(sqrt(defaultSpeed * 3.6), 8))
     * Scales smoothly down toward 12 m when climbing slowly and up when descending fast.
     */
    internal fun immediateThreshold(profile: ActivityProfile, speedMs: Float = 0f): Double {
        val defaultSpeed = defaultProfileSpeedMs(profile)
        val effSpeed: Double = if (speedMs.isFinite() && speedMs >= 0.8f) speedMs.toDouble() else defaultSpeed
        val leadSec = kotlin.math.min(kotlin.math.sqrt(defaultSpeed * 3.6), 8.0)
        val baseTurnNow = maxOf(POSITIONING_TOLERANCE_M, defaultSpeed * leadSec)
        val scaled = if (effSpeed < defaultSpeed) {
            maxOf(POSITIONING_TOLERANCE_M, (effSpeed / defaultSpeed) * baseTurnNow)
        } else {
            maxOf(baseTurnNow, (effSpeed / defaultSpeed) * baseTurnNow)
        }
        return when (profile) {
            ActivityProfile.HIKE, ActivityProfile.CUSTOM -> scaled.coerceIn(POSITIONING_TOLERANCE_M, 30.0)
            ActivityProfile.BIKE -> scaled.coerceIn(POSITIONING_TOLERANCE_M, 65.0)
            ActivityProfile.MOTO, ActivityProfile.DRIVE -> scaled.coerceIn(35.0, 110.0)
        }
    }

    private fun defaultProfileSpeedMs(profile: ActivityProfile): Double = when (profile) {
        ActivityProfile.HIKE, ActivityProfile.CUSTOM -> 1.25
        ActivityProfile.BIKE -> 4.8
        ActivityProfile.MOTO -> 13.5
        ActivityProfile.DRIVE -> 16.0
    }

    private fun computeDistanceAlongFrom(route: NavRoute, fromIdx: Int, toIdx: Int): Double {
        val pts = route.points
        val start = fromIdx.coerceIn(0, pts.lastIndex)
        val end = toIdx.coerceIn(0, pts.lastIndex)
        if (end <= start) return 0.0
        var sum = 0.0
        for (i in start until end) {
            sum += GeoUtils.haversineMeters(pts[i].lat, pts[i].lon, pts[i + 1].lat, pts[i + 1].lon)
        }
        return sum
    }

    private fun isClosedLoopTrack(points: List<TrackPointEntity>): Boolean {
        if (points.size < 4) return false
        val endGap = GeoUtils.haversineMeters(
            points.first().lat, points.first().lon,
            points.last().lat, points.last().lon
        )
        if (endGap > 250.0) return false
        var total = 0.0
        for (i in 1 until points.size) {
            total += GeoUtils.haversineMeters(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
        }
        return total >= 500.0
    }

    private fun polylineLengthMeters(points: List<NavRoutePoint>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            total += GeoUtils.haversineMeters(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
        }
        return total
    }

    private fun resetAnnouncementState() {
        announcedPreSteps.clear()
        announcedNowSteps.clear()
        consecutiveOffRoute = 0
        consecutiveBackOnRoute = 0
        isOffRouteConfirmed = false
        consecutiveWrongWay = 0
        rerouteEvalWaitMs = REROUTE_BASE_COOLDOWN_MS
        lastOffRouteSpokenMs = 0L
        offRouteRepeatIntervalMs = 0L
        offRouteSpoken = false
        wrongWaySpoken = false
        joinedTrackSpoken = false
        lastMatchedIndex = 0
    }

    private fun saveRouteToDisk(context: Context, route: NavRoute) {
        runCatching {
            val ptsArr = JSONArray()
            for (p in route.points) {
                ptsArr.put(JSONArray().put(p.lat).put(p.lon))
            }
            val stepsArr = JSONArray()
            for (s in route.steps) {
                stepsArr.put(
                    JSONObject()
                        .put("type", s.type.name)
                        .put("dist", s.distanceMeters)
                        .put("start", s.startIndex)
                        .put("end", s.endIndex)
                        .put("exit", s.roundaboutExit)
                )
            }
            val root = JSONObject()
                .put("destLat", route.destLat)
                .put("destLon", route.destLon)
                .put("destLabel", route.destLabel)
                .put("profile", route.profile.name)
                .put("avoidRoads", route.avoidRoads)
                .put("totalDist", route.totalDistanceM)
                .put("totalDur", route.totalDurationSec)
                .put("provider", route.provider)
                .put("isFollowTrack", route.isFollowTrack)
                .put("isReversed", route.isReversed)
                .put("followTrackStartIndex", route.followTrackStartIndex)
                .put("points", ptsArr)
                .put("steps", stepsArr)
            File(context.filesDir, ACTIVE_ROUTE_FILE).writeText(root.toString(), Charsets.UTF_8)
        }
    }

    private fun restoreRouteFromDisk(context: Context) {
        scope.launch {
            runCatching {
                val f = File(context.filesDir, ACTIVE_ROUTE_FILE)
                if (!f.exists()) return@launch
                val root = JSONObject(f.readText(Charsets.UTF_8))
                val ptsArr = root.getJSONArray("points")
                val pts = ArrayList<NavRoutePoint>(ptsArr.length())
                for (i in 0 until ptsArr.length()) {
                    val pair = ptsArr.getJSONArray(i)
                    pts.add(NavRoutePoint(pair.getDouble(0), pair.getDouble(1)))
                }
                val stepsArr = root.getJSONArray("steps")
                val steps = ArrayList<NavStep>(stepsArr.length())
                for (i in 0 until stepsArr.length()) {
                    val s = stepsArr.getJSONObject(i)
                    val type = runCatching { NavManeuverType.valueOf(s.getString("type")) }.getOrDefault(NavManeuverType.CONTINUE)
                    steps.add(NavStep(type, s.optDouble("dist", 0.0), s.optInt("start", 0), s.optInt("end", 0), s.optInt("exit", 0)))
                }
                if (pts.size >= 2 && steps.isNotEmpty()) {
                    val route = NavRoute(
                        destLat = root.getDouble("destLat"),
                        destLon = root.getDouble("destLon"),
                        destLabel = root.optString("destLabel", ""),
                        profile = ActivityProfile.fromStored(root.optString("profile")),
                        avoidRoads = root.optBoolean("avoidRoads", true),
                        points = pts,
                        steps = steps,
                        totalDistanceM = root.optDouble("totalDist", 0.0),
                        totalDurationSec = root.optDouble("totalDur", 0.0),
                        provider = root.optString("provider", "Valhalla"),
                        isFollowTrack = root.optBoolean("isFollowTrack", false),
                        isReversed = root.optBoolean("isReversed", false),
                        followTrackStartIndex = root.optInt("followTrackStartIndex", 0)
                    )
                    val firstStepIdx = if (steps.size > 1 && steps[0].type == NavManeuverType.START) 1 else 0
                    _state.value = _state.value.copy(
                        isActive = true,
                        route = route,
                        currentStepIndex = firstStepIdx,
                        remainingDistanceM = route.totalDistanceM,
                        remainingDurationSec = route.totalDurationSec,
                        distanceToNextM = route.steps[firstStepIdx].distanceMeters,
                        isOnApproach = route.isFollowTrack && route.followTrackStartIndex > 0
                    )
                }
            }
        }
    }

    private fun deleteRouteFromDisk(context: Context) {
        runCatching {
            val f = File(context.filesDir, ACTIVE_ROUTE_FILE)
            if (f.exists()) f.delete()
        }
    }
}
