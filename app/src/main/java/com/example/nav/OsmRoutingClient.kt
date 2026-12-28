package com.example.nav

import android.content.Context
import android.location.Geocoder
import com.example.data.ActivityProfile
import com.example.data.GeoUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class ValhallaRouteException(
    val httpCode: Int,
    val errorCode: Int?,
    val serverMessage: String
) : IllegalStateException(
    if (serverMessage.isNotBlank()) serverMessage else "Valhalla HTTP $httpCode"
) {
    fun isDistanceLimitError(): Boolean =
        errorCode == 154 ||
            serverMessage.contains("max distance", ignoreCase = true) ||
            serverMessage.contains("distance limit", ignoreCase = true)

    fun isNoPathError(): Boolean =
        errorCode in setOf(171, 172, 442) ||
            serverMessage.contains("no path", ignoreCase = true) ||
            serverMessage.contains("no suitable edges", ignoreCase = true) ||
            serverMessage.contains("could not be found", ignoreCase = true)
}

/**
 * Lightweight zero-API-key OSM routing & place search client.
 * Primary & sole routing engine: Valhalla (FOSSGIS) supporting multi-waypoint routes,
 * customizable per-profile costing sliders, and OsmAnd-style roadblock avoidance (`exclude_locations`).
 * Place search: Photon (Komoot) with Nominatim and Android Geocoder fallbacks.
 */
class OsmRoutingClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val userAgent = "CairnOutdoorApp/1.0 (Android; OSM navigation)"

    suspend fun fetchRoute(
        startLat: Double,
        startLon: Double,
        destLat: Double,
        destLon: Double,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean,
        avoidPoints: List<NavRoutePoint> = emptyList(),
        startHeadingDeg: Float? = null,
        routingOptions: ValhallaRoutingOptions = ValhallaRoutingOptions.DEFAULT
    ): Result<NavRoute> = fetchMultiWaypointRoute(
        waypoints = listOf(
            NavRoutePoint(startLat, startLon),
            NavRoutePoint(destLat, destLon)
        ),
        destLabel = destLabel,
        profile = profile,
        avoidRoads = avoidRoads,
        avoidPoints = avoidPoints,
        startHeadingDeg = startHeadingDeg,
        routingOptions = routingOptions
    )

    suspend fun fetchMultiWaypointRoute(
        waypoints: List<NavRoutePoint>,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean,
        avoidPoints: List<NavRoutePoint> = emptyList(),
        startHeadingDeg: Float? = null,
        routingOptions: ValhallaRoutingOptions = ValhallaRoutingOptions.DEFAULT
    ): Result<NavRoute> = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("Need at least 2 points"))
        }

        runCatching {
            fetchValhalla(waypoints, destLabel, profile, avoidRoads, avoidPoints, startHeadingDeg, routingOptions)
        }
    }

    /**
     * Hybrid planner router: batches contiguous OSM trail legs via Valhalla and bridges
     * legs marked [PlannerWaypoint.directToNext] with interpolated straight-line ("linea d'aria")
     * segments that work 100% offline to bypass missing OSM paths.
     */
    suspend fun fetchMixedPlannerRoute(
        waypoints: List<PlannerWaypoint>,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean,
        avoidPoints: List<NavRoutePoint> = emptyList(),
        routingOptions: ValhallaRoutingOptions = ValhallaRoutingOptions.DEFAULT
    ): Result<NavRoute> = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("Need at least 2 points"))
        }
        val hasDirect = (0 until waypoints.lastIndex).any { waypoints[it].directToNext }
        if (!hasDirect) {
            return@withContext fetchMultiWaypointRoute(
                waypoints = waypoints.map { NavRoutePoint(it.lat, it.lon) },
                destLabel = destLabel,
                profile = profile,
                avoidRoads = avoidRoads,
                avoidPoints = avoidPoints,
                routingOptions = routingOptions
            )
        }

        val runs = ArrayList<Pair<Boolean, List<NavRoutePoint>>>()
        var legIdx = 0
        while (legIdx < waypoints.lastIndex) {
            val isDirect = waypoints[legIdx].directToNext
            val runPts = ArrayList<NavRoutePoint>()
            runPts.add(NavRoutePoint(waypoints[legIdx].lat, waypoints[legIdx].lon))
            while (legIdx < waypoints.lastIndex && waypoints[legIdx].directToNext == isDirect) {
                legIdx++
                runPts.add(NavRoutePoint(waypoints[legIdx].lat, waypoints[legIdx].lon))
            }
            runs.add(isDirect to runPts)
        }

        val stitchedPoints = ArrayList<NavRoutePoint>()
        val stitchedSteps = ArrayList<NavStep>()
        val directRanges = ArrayList<IntRange>()
        val providers = LinkedHashSet<String>()
        var totalDistM = 0.0
        var totalDurSec = 0.0

        for (rIdx in runs.indices) {
            val (isDirect, runPts) = runs[rIdx]
            val legRoute = if (isDirect) {
                buildStraightMultiLeg(runPts, destLabel, profile, avoidRoads)
            } else {
                val res = fetchMultiWaypointRoute(runPts, destLabel, profile, avoidRoads, avoidPoints, routingOptions = routingOptions)
                if (res.isFailure) {
                    return@withContext Result.failure(res.exceptionOrNull() ?: IllegalStateException("Routing error"))
                }
                res.getOrThrow()
            }

            providers.add(legRoute.provider)
            totalDistM += legRoute.totalDistanceM
            totalDurSec += legRoute.totalDurationSec

            val baseOffset = if (stitchedPoints.isEmpty()) {
                stitchedPoints.addAll(legRoute.points)
                0
            } else {
                val prevLast = stitchedPoints.lastIndex
                stitchedPoints.addAll(legRoute.points.drop(1))
                prevLast
            }
            if (isDirect && baseOffset < stitchedPoints.lastIndex) {
                directRanges.add(baseOffset..stitchedPoints.lastIndex)
            }

            for (s in legRoute.steps) {
                if (rIdx > 0 && s.type == NavManeuverType.START) continue
                if (rIdx < runs.lastIndex && s.type == NavManeuverType.ARRIVE) continue
                stitchedSteps.add(
                    s.copy(
                        startIndex = (baseOffset + s.startIndex).coerceIn(0, stitchedPoints.lastIndex),
                        endIndex = (baseOffset + s.endIndex).coerceIn(0, stitchedPoints.lastIndex)
                    )
                )
            }
        }

        if (stitchedPoints.size < 2) {
            return@withContext Result.failure(IllegalStateException("Empty route geometry"))
        }
        if (stitchedSteps.none { it.type == NavManeuverType.START }) {
            stitchedSteps.add(0, NavStep(NavManeuverType.START, totalDistM, 0, stitchedPoints.lastIndex))
        }
        if (stitchedSteps.none { it.type == NavManeuverType.ARRIVE }) {
            stitchedSteps.add(NavStep(NavManeuverType.ARRIVE, 0.0, stitchedPoints.lastIndex, stitchedPoints.lastIndex))
        }

        val dest = waypoints.last()
        Result.success(
            NavRoute(
                destLat = dest.lat,
                destLon = dest.lon,
                destLabel = destLabel,
                profile = profile,
                avoidRoads = avoidRoads,
                points = stitchedPoints,
                steps = stitchedSteps,
                totalDistanceM = totalDistM,
                totalDurationSec = totalDurSec,
                provider = providers.joinToString("+"),
                directPointRanges = directRanges
            )
        )
    }

    internal fun buildStraightMultiLeg(
        waypoints: List<NavRoutePoint>,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean
    ): NavRoute {
        val pts = ArrayList<NavRoutePoint>()
        val steps = ArrayList<NavStep>()
        var totalDist = 0.0
        val speedMs = when (profile) {
            ActivityProfile.HIKE, ActivityProfile.CUSTOM -> 1.05
            ActivityProfile.BIKE -> 3.05
            ActivityProfile.MOTO -> 6.94
            ActivityProfile.DRIVE -> 8.33
        }

        pts.add(waypoints.first())
        steps.add(NavStep(NavManeuverType.START, 0.0, 0, 0))
        for (i in 0 until waypoints.lastIndex) {
            val a = waypoints[i]
            val b = waypoints[i + 1]
            val segStartIdx = pts.lastIndex
            val segDist = GeoUtils.haversineMeters(a.lat, a.lon, b.lat, b.lon)
            totalDist += segDist
            val subSteps = (segDist / 35.0).roundToInt().coerceIn(1, 120)
            for (s in 1..subSteps) {
                val f = s.toDouble() / subSteps.toDouble()
                pts.add(
                    NavRoutePoint(
                        lat = a.lat + (b.lat - a.lat) * f,
                        lon = a.lon + (b.lon - a.lon) * f
                    )
                )
            }
            steps.add(NavStep(NavManeuverType.CONTINUE, segDist, segStartIdx, pts.lastIndex))
        }
        steps[0] = steps[0].copy(endIndex = pts.lastIndex)
        steps.add(NavStep(NavManeuverType.ARRIVE, 0.0, pts.lastIndex, pts.lastIndex))

        val dest = waypoints.last()
        return NavRoute(
            destLat = dest.lat,
            destLon = dest.lon,
            destLabel = destLabel,
            profile = profile,
            avoidRoads = avoidRoads,
            points = pts,
            steps = steps,
            totalDistanceM = totalDist,
            totalDurationSec = (totalDist / speedMs).coerceAtLeast(1.0),
            provider = "Linea d'aria",
            directPointRanges = if (pts.size >= 2) listOf(0..pts.lastIndex) else emptyList()
        )
    }

    internal fun buildValhallaCosting(
        profile: ActivityProfile,
        avoidRoads: Boolean,
        options: ValhallaRoutingOptions = ValhallaRoutingOptions.DEFAULT
    ): Pair<String, JSONObject> {
        val opts = options.sanitized()
        val costing = when (profile) {
            ActivityProfile.BIKE -> "bicycle"
            ActivityProfile.HIKE, ActivityProfile.CUSTOM -> "pedestrian"
            ActivityProfile.MOTO -> "motorcycle"
            ActivityProfile.DRIVE -> "auto"
        }

        val costingOptions = JSONObject().apply {
            when (costing) {
                "bicycle" -> put(
                    "bicycle",
                    JSONObject().apply {
                        put("bicycle_type", opts.bicycleType.apiValue)
                        put("cycling_speed", opts.bikeCyclingSpeedKmh.toDouble())
                        put("use_roads", opts.bikeUseRoads.toDouble())
                        put("use_hills", opts.bikeUseHills.toDouble())
                        put("avoid_bad_surfaces", opts.bikeAvoidBadSurfaces.toDouble())
                        put("use_ferry", opts.useFerry.toDouble())
                        put("shortest", opts.bikeShortest)
                    }
                )
                "pedestrian" -> put(
                    "pedestrian",
                    JSONObject().apply {
                        put("walking_speed", opts.hikeWalkingSpeedKmh.toDouble())
                        put("use_hills", opts.hikeUseHills.toDouble())
                        put("max_hiking_difficulty", opts.hikeMaxDifficulty)
                        put("step_penalty", opts.hikeStepPenalty.toDouble())
                        put("use_lit", opts.hikeUseLit.toDouble())
                        put("use_tracks", opts.hikeUseTracks.toDouble())
                        put("walkway_factor", 0.70)
                        put("use_ferry", opts.useFerry.toDouble())
                    }
                )
                "motorcycle" -> put(
                    "motorcycle",
                    JSONObject().apply {
                        put("use_highways", opts.motoUseHighways.toDouble())
                        put("use_tolls", opts.motoUseTolls.toDouble())
                        put("use_trails", opts.motoUseTrails.toDouble())
                        put("use_tracks", opts.motoUseTracks.toDouble())
                        put("use_ferry", opts.useFerry.toDouble())
                    }
                )
                "auto" -> put(
                    "auto",
                    JSONObject().apply {
                        put("use_highways", opts.autoUseHighways.toDouble())
                        put("use_tolls", opts.autoUseTolls.toDouble())
                        put("use_tracks", opts.autoUseTracks.toDouble())
                        put("use_ferry", opts.useFerry.toDouble())
                    }
                )
            }
        }
        return costing to costingOptions
    }

    private fun fetchValhalla(
        waypoints: List<NavRoutePoint>,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean,
        avoidPoints: List<NavRoutePoint>,
        startHeadingDeg: Float? = null,
        routingOptions: ValhallaRoutingOptions = ValhallaRoutingOptions.DEFAULT
    ): NavRoute {
        val (costing, costingOptions) = buildValhallaCosting(profile, avoidRoads, routingOptions)

        val locArray = JSONArray()
        for (i in waypoints.indices) {
            val wp = waypoints[i]
            val obj = JSONObject()
                .put("lat", wp.lat)
                .put("lon", wp.lon)
                .put("type", if (i == 0 || i == waypoints.lastIndex) "break" else "through")
            if (i == 0 && startHeadingDeg != null && startHeadingDeg.isFinite()) {
                val h = (((startHeadingDeg % 360f) + 360f) % 360f).roundToInt().coerceIn(0, 359)
                obj.put("heading", h)
                obj.put("heading_tolerance", 55)
            }
            locArray.put(obj)
        }

        val payload = JSONObject().apply {
            put("locations", locArray)
            put("costing", costing)
            put("costing_options", costingOptions)
            if (avoidPoints.isNotEmpty()) {
                val excl = JSONArray()
                for (ap in avoidPoints) {
                    excl.put(JSONObject().put("lat", ap.lat).put("lon", ap.lon))
                }
                put("exclude_locations", excl)
            }
            put("directions_type", "maneuvers")
            put("units", "kilometers")
        }

        val request = Request.Builder()
            .url("https://valhalla1.openstreetmap.de/route")
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseValhallaError(resp.code, body)
            }
            return parseValhallaRoute(
                body = body,
                waypoints = waypoints,
                destLabel = destLabel,
                profile = profile,
                avoidRoads = avoidRoads
            )
        }
    }

    internal fun parseValhallaError(httpCode: Int, body: String): ValhallaRouteException {
        val parsed = runCatching { JSONObject(body) }.getOrNull()
        val errorCode = if (parsed != null && parsed.has("error_code")) {
            parsed.optInt("error_code")
        } else null
        val msg = parsed?.optString("error")
            ?.takeIf { it.isNotBlank() }
            ?: parsed?.optString("status_message")?.takeIf { it.isNotBlank() }
            ?: parsed?.optString("status")?.takeIf { it.isNotBlank() }
            ?: "Valhalla HTTP $httpCode"
        return ValhallaRouteException(httpCode = httpCode, errorCode = errorCode, serverMessage = msg)
    }

    internal fun parseValhallaRoute(
        body: String,
        waypoints: List<NavRoutePoint>,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean
    ): NavRoute {
        val root = JSONObject(body)
        if (root.has("error") && !root.has("trip")) {
            throw parseValhallaError(400, body)
        }
        val trip = root.optJSONObject("trip")
            ?: throw IllegalStateException("Valhalla: missing trip")
        if (trip.optInt("status", 0) != 0) {
            throw ValhallaRouteException(
                httpCode = 200,
                errorCode = trip.optInt("status"),
                serverMessage = trip.optString("status_message", "Valhalla routing failed")
            )
        }
        val summary = trip.optJSONObject("summary") ?: JSONObject()
        val legs = trip.optJSONArray("legs")
            ?: throw IllegalStateException("Valhalla: missing legs")

        val allPoints = ArrayList<NavRoutePoint>()
        val allSteps = ArrayList<NavStep>()

        for (legIdx in 0 until legs.length()) {
            val leg = legs.optJSONObject(legIdx) ?: continue
            val shape = leg.optString("shape", "")
            if (shape.isBlank()) continue
            val legPts = PolylineDecoder.decode(shape, 1e6)
            if (legPts.isEmpty()) continue
            val baseOffset = if (allPoints.isEmpty()) {
                allPoints.addAll(legPts)
                0
            } else {
                val prevLast = allPoints.size - 1
                allPoints.addAll(legPts.drop(1))
                prevLast
            }

            val maneuvers = leg.optJSONArray("maneuvers") ?: JSONArray()
            for (mIdx in 0 until maneuvers.length()) {
                val m = maneuvers.optJSONObject(mIdx) ?: continue
                val vType = m.optInt("type", 0)
                val mappedType = mapValhallaType(vType)
                if (legIdx > 0 && mappedType == NavManeuverType.START) continue
                if (legIdx < legs.length() - 1 && mappedType == NavManeuverType.ARRIVE) continue
                if (vType == 27 && allSteps.lastOrNull()?.type == NavManeuverType.ROUNDABOUT) continue

                val lengthM = m.optDouble("length", 0.0) * 1000.0
                val beginIdx = (baseOffset + m.optInt("begin_shape_index", 0)).coerceIn(0, allPoints.lastIndex)
                val endIdx = (baseOffset + m.optInt("end_shape_index", 0)).coerceIn(beginIdx, allPoints.lastIndex)
                val exitNum = m.optInt("roundabout_exit_count", 0)
                allSteps.add(
                    NavStep(
                        type = mappedType,
                        distanceMeters = lengthM,
                        startIndex = beginIdx,
                        endIndex = endIdx,
                        roundaboutExit = exitNum
                    )
                )
            }
        }

        if (allPoints.size < 2) throw IllegalStateException("Empty route geometry")
        val totalLenM = summary.optDouble("length", 0.0) * 1000.0
        val totalDurSec = summary.optDouble("time", 0.0)
        val lastArriveAtStart = allSteps.lastOrNull()?.let {
            it.type == NavManeuverType.ARRIVE && it.startIndex == 0
        } == true && totalLenM > 50.0
        val hasUsableSteps = allSteps.isNotEmpty() && !lastArriveAtStart && allSteps.any { it.type != NavManeuverType.ARRIVE }
        val resolvedPoints: List<NavRoutePoint>
        val resolvedSteps: List<NavStep>
        if (hasUsableSteps) {
            resolvedPoints = allPoints
            val fixedSteps = ArrayList(allSteps)
            if (fixedSteps.none { it.type == NavManeuverType.ARRIVE }) {
                fixedSteps.add(NavStep(NavManeuverType.ARRIVE, 0.0, allPoints.lastIndex, allPoints.lastIndex))
            }
            resolvedSteps = fixedSteps
        } else {
            // Defensive fallback if Valhalla omits maneuvers: extract real turns from geometry so
            // ARRIVE is never anchored at index 0 at the start of a long route.
            val extracted = GpxTurnExtractor.buildFollowRouteFromCoords(
                title = destLabel,
                profile = profile,
                rawPoints = allPoints,
                isReversed = false
            )
            if (extracted != null && extracted.steps.isNotEmpty()) {
                resolvedPoints = extracted.points
                resolvedSteps = extracted.steps
            } else {
                resolvedPoints = allPoints
                resolvedSteps = listOf(
                    NavStep(NavManeuverType.START, totalLenM, 0, allPoints.lastIndex),
                    NavStep(NavManeuverType.ARRIVE, 0.0, allPoints.lastIndex, allPoints.lastIndex)
                )
            }
        }

        val dest = waypoints.last()
        return NavRoute(
            destLat = dest.lat,
            destLon = dest.lon,
            destLabel = destLabel,
            profile = profile,
            avoidRoads = avoidRoads,
            points = resolvedPoints,
            steps = resolvedSteps,
            totalDistanceM = totalLenM,
            totalDurationSec = totalDurSec,
            provider = "Valhalla"
        )
    }



    suspend fun searchPlaces(
        query: String,
        biasLat: Double?,
        biasLon: Double?,
        context: Context? = null
    ): Result<List<PlaceSearchResult>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext Result.success(emptyList())

        val lang = Locale.getDefault().language.lowercase(Locale.ROOT).let {
            if (it in setOf("it", "fr", "en", "de")) it else "en"
        }

        // 1. Photon (Komoot)
        val photonRes = runCatching { searchPhoton(clean, biasLat, biasLon, lang) }
        if (photonRes.isSuccess && !photonRes.getOrNull().isNullOrEmpty()) {
            return@withContext photonRes
        }

        // 2. Nominatim (OpenStreetMap) fallback — reliable when Photon is throttled or blocked
        val nominatimRes = runCatching { searchNominatim(clean, biasLat, biasLon, lang) }
        if (nominatimRes.isSuccess && !nominatimRes.getOrNull().isNullOrEmpty()) {
            return@withContext nominatimRes
        }

        // 3. Android system Geocoder fallback (uses Play Services / device geocoder)
        if (context != null) {
            val geoRes = runCatching { searchSystemGeocoder(context, clean) }
            if (geoRes.isSuccess && !geoRes.getOrNull().isNullOrEmpty()) {
                return@withContext geoRes
            }
        }

        // If at least one remote call succeeded with 0 results, return empty list cleanly (not "offline")
        if (photonRes.isSuccess || nominatimRes.isSuccess) {
            return@withContext Result.success(emptyList())
        }
        val err = photonRes.exceptionOrNull() ?: nominatimRes.exceptionOrNull() ?: IllegalStateException("Search failed")
        Result.failure(err)
    }

    private fun searchPhoton(
        clean: String,
        biasLat: Double?,
        biasLon: Double?,
        lang: String
    ): List<PlaceSearchResult> {
        val builder = "https://photon.komoot.io/api/".toHttpUrl().newBuilder()
            .addQueryParameter("q", clean)
            .addQueryParameter("limit", "6")
            .addQueryParameter("lang", lang)
        if (biasLat != null && biasLon != null) {
            builder.addQueryParameter("lat", String.format(Locale.US, "%.4f", biasLat))
            builder.addQueryParameter("lon", String.format(Locale.US, "%.4f", biasLon))
        }
        val request = Request.Builder()
            .url(builder.build())
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
            .build()

        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Photon HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string().orEmpty())
            val features = root.optJSONArray("features") ?: JSONArray()
            val out = ArrayList<PlaceSearchResult>(features.length())
            for (i in 0 until features.length()) {
                val f = features.getJSONObject(i)
                val coords = f.getJSONObject("geometry").getJSONArray("coordinates")
                val lon = coords.getDouble(0)
                val lat = coords.getDouble(1)
                val props = f.getJSONObject("properties")
                val name = props.optString("name").ifBlank {
                    props.optString("street").ifBlank { props.optString("city") }
                }
                if (name.isBlank()) continue
                val subtitle = listOfNotNull(
                    props.optString("city").takeIf { it.isNotBlank() && it != name },
                    props.optString("county").takeIf { it.isNotBlank() && it != name },
                    props.optString("state").takeIf { it.isNotBlank() },
                    props.optString("country").takeIf { it.isNotBlank() }
                ).distinct().take(2).joinToString(", ")
                out.add(PlaceSearchResult(name = name, subtitle = subtitle, lat = lat, lon = lon))
            }
            return out
        }
    }

    private fun searchNominatim(
        clean: String,
        biasLat: Double?,
        biasLon: Double?,
        lang: String
    ): List<PlaceSearchResult> {
        val builder = "https://nominatim.openstreetmap.org/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", clean)
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("addressdetails", "1")
            .addQueryParameter("limit", "6")
            .addQueryParameter("accept-language", lang)
        if (biasLat != null && biasLon != null) {
            val viewBox = String.format(
                Locale.US,
                "%.3f,%.3f,%.3f,%.3f",
                biasLon - 0.6, biasLat + 0.6, biasLon + 0.6, biasLat - 0.6
            )
            builder.addQueryParameter("viewbox", viewBox)
        }
        val request = Request.Builder()
            .url(builder.build())
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
            .build()

        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Nominatim HTTP ${resp.code}")
            val arr = JSONArray(resp.body?.string().orEmpty())
            val out = ArrayList<PlaceSearchResult>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                val displayName = obj.optString("display_name")
                val addr = obj.optJSONObject("address")
                val name = obj.optString("name").ifBlank {
                    displayName.substringBefore(",").trim()
                }
                if (name.isBlank()) continue
                val subtitle = listOfNotNull(
                    addr?.optString("city")?.takeIf { it.isNotBlank() && it != name },
                    addr?.optString("town")?.takeIf { it.isNotBlank() && it != name },
                    addr?.optString("village")?.takeIf { it.isNotBlank() && it != name },
                    addr?.optString("county")?.takeIf { it.isNotBlank() && it != name },
                    addr?.optString("state")?.takeIf { it.isNotBlank() }
                ).distinct().take(2).joinToString(", ")
                    .ifBlank { displayName.substringAfter(",", "").trim().take(60) }
                out.add(PlaceSearchResult(name = name, subtitle = subtitle, lat = lat, lon = lon))
            }
            return out
        }
    }

    @Suppress("DEPRECATION")
    private fun searchSystemGeocoder(context: Context, clean: String): List<PlaceSearchResult> {
        if (!Geocoder.isPresent()) return emptyList()
        val geocoder = Geocoder(context, Locale.getDefault())
        val list = geocoder.getFromLocationName(clean, 6) ?: return emptyList()
        return list.mapNotNull { addr ->
            val name = addr.featureName?.takeIf { it.isNotBlank() }
                ?: addr.locality?.takeIf { it.isNotBlank() }
                ?: addr.getAddressLine(0)?.substringBefore(",")?.trim()
                ?: return@mapNotNull null
            val subtitle = listOfNotNull(
                addr.locality?.takeIf { it.isNotBlank() && it != name },
                addr.subAdminArea?.takeIf { it.isNotBlank() && it != name },
                addr.adminArea?.takeIf { it.isNotBlank() }
            ).distinct().take(2).joinToString(", ")
            PlaceSearchResult(name = name, subtitle = subtitle, lat = addr.latitude, lon = addr.longitude)
        }
    }

    private fun mapValhallaType(vType: Int): NavManeuverType = when (vType) {
        1, 2, 3 -> NavManeuverType.START
        4, 5, 6 -> NavManeuverType.ARRIVE
        9 -> NavManeuverType.SLIGHT_RIGHT
        10 -> NavManeuverType.RIGHT
        11 -> NavManeuverType.SHARP_RIGHT
        12, 13 -> NavManeuverType.UTURN
        14 -> NavManeuverType.SHARP_LEFT
        15 -> NavManeuverType.LEFT
        16 -> NavManeuverType.SLIGHT_LEFT
        20 -> NavManeuverType.SLIGHT_RIGHT
        21 -> NavManeuverType.SLIGHT_LEFT
        23 -> NavManeuverType.SLIGHT_RIGHT
        24 -> NavManeuverType.SLIGHT_LEFT
        26, 27 -> NavManeuverType.ROUNDABOUT
        else -> NavManeuverType.CONTINUE
    }
}
