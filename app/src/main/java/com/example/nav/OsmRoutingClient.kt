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

/**
 * Lightweight zero-API-key OSM routing & place search client.
 * Primary routing: Valhalla (FOSSGIS) supporting multi-waypoint routes and exact
 * OsmAnd-style roadblock avoidance (`exclude_locations`).
 * Fallback routing: OSRM public demo server.
 * Place search: Photon (Komoot).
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
        startHeadingDeg: Float? = null
    ): Result<NavRoute> = fetchMultiWaypointRoute(
        waypoints = listOf(
            NavRoutePoint(startLat, startLon),
            NavRoutePoint(destLat, destLon)
        ),
        destLabel = destLabel,
        profile = profile,
        avoidRoads = avoidRoads,
        avoidPoints = avoidPoints,
        startHeadingDeg = startHeadingDeg
    )

    suspend fun fetchMultiWaypointRoute(
        waypoints: List<NavRoutePoint>,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean,
        avoidPoints: List<NavRoutePoint> = emptyList(),
        startHeadingDeg: Float? = null
    ): Result<NavRoute> = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("Need at least 2 points"))
        }

        // For BIKE without custom avoidPoints, FOSSGIS dedicated OSRM bike graph avoids
        // Valhalla's multi-km urban perimeter detours while naturally following cycleways and trails.
        if (profile == ActivityProfile.BIKE && avoidPoints.isEmpty()) {
            val bikeOsrm = runCatching {
                fetchOsrm(waypoints, destLabel, profile, avoidRoads, startHeadingDeg)
            }
            if (bikeOsrm.isSuccess) {
                return@withContext bikeOsrm
            }
        }

        val valhallaResult = runCatching {
            fetchValhalla(waypoints, destLabel, profile, avoidRoads, avoidPoints, startHeadingDeg)
        }
        if (valhallaResult.isSuccess) {
            return@withContext valhallaResult
        }
        // Fallback to profile-specific OSRM only when no roadblock avoidPoints are requested
        if (avoidPoints.isNotEmpty()) {
            return@withContext valhallaResult
        }
        runCatching {
            fetchOsrm(waypoints, destLabel, profile, avoidRoads, startHeadingDeg)
        }.recoverCatching { osrmErr ->
            val vErr = valhallaResult.exceptionOrNull()?.message
            throw IllegalStateException(vErr ?: osrmErr.message ?: "Routing error")
        }
    }

    /**
     * Hybrid planner router: batches contiguous OSM trail legs via Valhalla/OSRM and bridges
     * legs marked [PlannerWaypoint.directToNext] with interpolated straight-line ("linea d'aria")
     * segments that work 100% offline to bypass missing OSM paths.
     */
    suspend fun fetchMixedPlannerRoute(
        waypoints: List<PlannerWaypoint>,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean,
        avoidPoints: List<NavRoutePoint> = emptyList()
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
                avoidPoints = avoidPoints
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
                val res = fetchMultiWaypointRoute(runPts, destLabel, profile, avoidRoads, avoidPoints)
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
        avoidRoads: Boolean
    ): Pair<String, JSONObject> {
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
                        if (avoidRoads) {
                            put("bicycle_type", "Mountain")
                            put("use_roads", 0.25)
                            put("use_tracks", 0.90)
                            put("use_hills", 0.50)
                            put("shortest", true)
                        } else {
                            put("bicycle_type", "Hybrid")
                            put("use_roads", 0.65)
                            put("use_tracks", 0.55)
                            put("use_hills", 0.50)
                            put("shortest", true)
                        }
                    }
                )
                "pedestrian" -> put(
                    "pedestrian",
                    JSONObject().apply {
                        put("use_roads", if (avoidRoads) 0.05 else 0.35)
                        put("walkway_factor", 0.70)
                    }
                )
                "motorcycle" -> put(
                    "motorcycle",
                    JSONObject().apply {
                        put("use_highways", if (avoidRoads) 0.05 else 0.35)
                        put("use_tolls", if (avoidRoads) 0.05 else 0.25)
                        put("use_trails", if (avoidRoads) 0.45 else 0.15)
                    }
                )
                "auto" -> put(
                    "auto",
                    JSONObject().apply {
                        put("use_highways", if (avoidRoads) 0.55 else 0.95)
                        put("use_tolls", if (avoidRoads) 0.35 else 0.75)
                    }
                )
            }
        }
        return costing to costingOptions
    }

    internal fun resolveOsrmEndpoint(profile: ActivityProfile): Pair<String, String> = when (profile) {
        ActivityProfile.BIKE -> "https://routing.openstreetmap.de/routed-bike/route/v1" to "bike"
        ActivityProfile.HIKE, ActivityProfile.CUSTOM -> "https://routing.openstreetmap.de/routed-foot/route/v1" to "foot"
        ActivityProfile.MOTO, ActivityProfile.DRIVE -> "https://routing.openstreetmap.de/routed-car/route/v1" to "driving"
    }

    private fun fetchValhalla(
        waypoints: List<NavRoutePoint>,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean,
        avoidPoints: List<NavRoutePoint>,
        startHeadingDeg: Float? = null
    ): NavRoute {
        val (costing, costingOptions) = buildValhallaCosting(profile, avoidRoads)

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
            put(
                "directions_options",
                JSONObject().apply {
                    put("units", "kilometers")
                    put("narrative", false)
                }
            )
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
                throw IllegalStateException("Valhalla HTTP ${resp.code}")
            }
            val root = JSONObject(body)
            if (root.has("error") && !root.has("trip")) {
                throw IllegalStateException(root.optString("error", "Valhalla error"))
            }
            val trip = root.optJSONObject("trip")
                ?: throw IllegalStateException("Valhalla: missing trip")
            if (trip.optInt("status", 0) != 0) {
                throw IllegalStateException(trip.optString("status_message", "Valhalla routing failed"))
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
            if (allSteps.isEmpty()) {
                allSteps.add(NavStep(NavManeuverType.ARRIVE, summary.optDouble("length", 0.0) * 1000.0, 0, allPoints.lastIndex))
            }

            val dest = waypoints.last()
            return NavRoute(
                destLat = dest.lat,
                destLon = dest.lon,
                destLabel = destLabel,
                profile = profile,
                avoidRoads = avoidRoads,
                points = allPoints,
                steps = allSteps,
                totalDistanceM = summary.optDouble("length", 0.0) * 1000.0,
                totalDurationSec = summary.optDouble("time", 0.0),
                provider = "Valhalla"
            )
        }
    }

    private fun fetchOsrm(
        waypoints: List<NavRoutePoint>,
        destLabel: String,
        profile: ActivityProfile,
        avoidRoads: Boolean,
        startHeadingDeg: Float? = null
    ): NavRoute {
        val (baseUrl, osrmProfile) = resolveOsrmEndpoint(profile)
        val coords = waypoints.joinToString(";") {
            String.format(Locale.US, "%.6f,%.6f", it.lon, it.lat)
        }
        val urlBuilder = "$baseUrl/$osrmProfile/$coords".toHttpUrl().newBuilder()
            .addQueryParameter("overview", "full")
            .addQueryParameter("geometries", "polyline6")
            .addQueryParameter("steps", "true")
        if (startHeadingDeg != null && startHeadingDeg.isFinite()) {
            val h = (((startHeadingDeg % 360f) + 360f) % 360f).roundToInt().coerceIn(0, 359)
            val bearingsParam = buildString {
                append(h).append(",55")
                repeat(waypoints.size - 1) { append(';') }
            }
            urlBuilder.addQueryParameter("bearings", bearingsParam)
        }
        val url = urlBuilder.build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
            .build()

        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("OSRM HTTP ${resp.code}")
            val root = JSONObject(body)
            val routes = root.optJSONArray("routes") ?: throw IllegalStateException("No OSRM route")
            if (routes.length() == 0) throw IllegalStateException("No OSRM route")
            val r = routes.getJSONObject(0)
            val points = PolylineDecoder.decode(r.getString("geometry"), 1e6)
            if (points.size < 2) throw IllegalStateException("Empty OSRM geometry")

            val legs = r.getJSONArray("legs")
            val steps = ArrayList<NavStep>()
            var approxCursor = 0
            for (lIdx in 0 until legs.length()) {
                val osrmSteps = legs.getJSONObject(lIdx).getJSONArray("steps")
                for (i in 0 until osrmSteps.length()) {
                    val s = osrmSteps.getJSONObject(i)
                    val man = s.getJSONObject("maneuver")
                    val typeStr = man.optString("type", "")
                    val modStr = man.optString("modifier", "")
                    if (lIdx > 0 && typeStr == "depart") continue
                    if (lIdx < legs.length() - 1 && typeStr == "arrive") continue
                    val exit = man.optInt("exit", 0)
                    val loc = man.optJSONArray("location")
                    val stepStart = if (loc != null && loc.length() >= 2) {
                        findClosestIndexFrom(points, loc.getDouble(1), loc.getDouble(0), approxCursor)
                    } else approxCursor
                    approxCursor = stepStart
                    steps.add(
                        NavStep(
                            type = mapOsrmType(typeStr, modStr),
                            distanceMeters = s.optDouble("distance", 0.0),
                            startIndex = stepStart,
                            endIndex = points.lastIndex,
                            roundaboutExit = exit
                        )
                    )
                }
            }
            for (i in 0 until steps.lastIndex) {
                val nextStart = steps[i + 1].startIndex.coerceAtLeast(steps[i].startIndex)
                steps[i] = steps[i].copy(endIndex = nextStart)
            }
            val dest = waypoints.last()
            return NavRoute(
                destLat = dest.lat,
                destLon = dest.lon,
                destLabel = destLabel,
                profile = profile,
                avoidRoads = avoidRoads,
                points = points,
                steps = steps,
                totalDistanceM = r.optDouble("distance", 0.0),
                totalDurationSec = r.optDouble("duration", 0.0),
                provider = "OSRM-$osrmProfile"
            )
        }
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

    private fun mapOsrmType(type: String, modifier: String): NavManeuverType {
        if (type == "arrive") return NavManeuverType.ARRIVE
        if (type == "depart") return NavManeuverType.START
        if (type == "roundabout" || type == "rotary" || type == "roundabout turn") return NavManeuverType.ROUNDABOUT
        return when (modifier) {
            "uturn" -> NavManeuverType.UTURN
            "sharp left" -> NavManeuverType.SHARP_LEFT
            "left" -> NavManeuverType.LEFT
            "slight left" -> NavManeuverType.SLIGHT_LEFT
            "sharp right" -> NavManeuverType.SHARP_RIGHT
            "right" -> NavManeuverType.RIGHT
            "slight right" -> NavManeuverType.SLIGHT_RIGHT
            else -> NavManeuverType.CONTINUE
        }
    }

    private fun findClosestIndexFrom(points: List<NavRoutePoint>, lat: Double, lon: Double, startFrom: Int): Int {
        var bestIdx = startFrom.coerceIn(0, points.lastIndex)
        var bestD = Double.MAX_VALUE
        val end = (startFrom + 200).coerceAtMost(points.lastIndex)
        for (i in bestIdx..end) {
            val dLat = points[i].lat - lat
            val dLon = points[i].lon - lon
            val d2 = dLat * dLat + dLon * dLon
            if (d2 < bestD) {
                bestD = d2
                bestIdx = i
            }
        }
        return bestIdx
    }
}
