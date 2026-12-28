package com.example.nav

import com.example.data.ActivityProfile
import org.json.JSONObject

enum class ValhallaBicycleType(val apiValue: String) {
    ROAD("Road"),
    HYBRID("Hybrid"),
    CROSS("Cross"),
    MOUNTAIN("Mountain");

    companion object {
        fun fromStored(raw: String?): ValhallaBicycleType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) || it.apiValue.equals(raw, ignoreCase = true) }
                ?: HYBRID
    }
}

/**
 * User-tunable runtime costing options passed straight to Valhalla's `costing_options`.
 * Ranges match the official Valhalla API schema.
 */
data class ValhallaRoutingOptions(
    // Bicycle
    val bicycleType: ValhallaBicycleType = ValhallaBicycleType.HYBRID,
    val bikeCyclingSpeedKmh: Float = 20f,
    val bikeUseRoads: Float = 0.5f,
    val bikeUseHills: Float = 0.5f,
    val bikeAvoidBadSurfaces: Float = 0.25f,
    val bikeShortest: Boolean = false,
    // Pedestrian (HIKE / CUSTOM)
    val hikeWalkingSpeedKmh: Float = 5.1f,
    val hikeUseHills: Float = 0.5f,
    val hikeMaxDifficulty: Int = 2,
    val hikeStepPenalty: Int = 0,
    val hikeUseLit: Float = 0.0f,
    val hikeUseTracks: Float = 0.5f,
    // Motorcycle
    val motoUseHighways: Float = 0.35f,
    val motoUseTolls: Float = 0.25f,
    val motoUseTrails: Float = 0.15f,
    val motoUseTracks: Float = 0.5f,
    // Auto
    val autoUseHighways: Float = 0.95f,
    val autoUseTolls: Float = 0.75f,
    val autoUseTracks: Float = 0.0f,
    // Shared
    val useFerry: Float = 0.5f
) {
    fun sanitized(): ValhallaRoutingOptions = copy(
        bikeCyclingSpeedKmh = bikeCyclingSpeedKmh.coerceIn(5f, 45f),
        bikeUseRoads = bikeUseRoads.coerceIn(0f, 1f),
        bikeUseHills = bikeUseHills.coerceIn(0f, 1f),
        bikeAvoidBadSurfaces = bikeAvoidBadSurfaces.coerceIn(0f, 1f),
        hikeWalkingSpeedKmh = hikeWalkingSpeedKmh.coerceIn(1.5f, 10f),
        hikeUseHills = hikeUseHills.coerceIn(0f, 1f),
        hikeMaxDifficulty = hikeMaxDifficulty.coerceIn(0, 6),
        hikeStepPenalty = hikeStepPenalty.coerceIn(0, 600),
        hikeUseLit = hikeUseLit.coerceIn(0f, 1f),
        hikeUseTracks = hikeUseTracks.coerceIn(0f, 1f),
        motoUseHighways = motoUseHighways.coerceIn(0f, 1f),
        motoUseTolls = motoUseTolls.coerceIn(0f, 1f),
        motoUseTrails = motoUseTrails.coerceIn(0f, 1f),
        motoUseTracks = motoUseTracks.coerceIn(0f, 1f),
        autoUseHighways = autoUseHighways.coerceIn(0f, 1f),
        autoUseTolls = autoUseTolls.coerceIn(0f, 1f),
        autoUseTracks = autoUseTracks.coerceIn(0f, 1f),
        useFerry = useFerry.coerceIn(0f, 1f)
    )

    fun withAvoidRoadsPreset(profile: ActivityProfile, avoidRoads: Boolean): ValhallaRoutingOptions = when (profile) {
        ActivityProfile.BIKE -> if (avoidRoads) {
            copy(bicycleType = ValhallaBicycleType.MOUNTAIN, bikeUseRoads = 0.25f, bikeAvoidBadSurfaces = 0.15f)
        } else {
            copy(bicycleType = ValhallaBicycleType.HYBRID, bikeUseRoads = 0.65f, bikeAvoidBadSurfaces = 0.25f)
        }
        ActivityProfile.HIKE, ActivityProfile.CUSTOM -> if (avoidRoads) {
            copy(hikeUseTracks = 0.85f)
        } else {
            copy(hikeUseTracks = 0.45f)
        }
        ActivityProfile.MOTO -> if (avoidRoads) {
            copy(motoUseHighways = 0.05f, motoUseTolls = 0.05f, motoUseTrails = 0.45f, motoUseTracks = 0.65f)
        } else {
            copy(motoUseHighways = 0.35f, motoUseTolls = 0.25f, motoUseTrails = 0.15f, motoUseTracks = 0.35f)
        }
        ActivityProfile.DRIVE -> if (avoidRoads) {
            copy(autoUseHighways = 0.55f, autoUseTolls = 0.35f)
        } else {
            copy(autoUseHighways = 0.95f, autoUseTolls = 0.75f)
        }
    }

    fun resetProfile(profile: ActivityProfile): ValhallaRoutingOptions = when (profile) {
        ActivityProfile.BIKE -> copy(
            bicycleType = DEFAULT.bicycleType,
            bikeCyclingSpeedKmh = DEFAULT.bikeCyclingSpeedKmh,
            bikeUseRoads = DEFAULT.bikeUseRoads,
            bikeUseHills = DEFAULT.bikeUseHills,
            bikeAvoidBadSurfaces = DEFAULT.bikeAvoidBadSurfaces,
            bikeShortest = DEFAULT.bikeShortest,
            useFerry = DEFAULT.useFerry
        )
        ActivityProfile.HIKE, ActivityProfile.CUSTOM -> copy(
            hikeWalkingSpeedKmh = DEFAULT.hikeWalkingSpeedKmh,
            hikeUseHills = DEFAULT.hikeUseHills,
            hikeMaxDifficulty = DEFAULT.hikeMaxDifficulty,
            hikeStepPenalty = DEFAULT.hikeStepPenalty,
            hikeUseLit = DEFAULT.hikeUseLit,
            hikeUseTracks = DEFAULT.hikeUseTracks,
            useFerry = DEFAULT.useFerry
        )
        ActivityProfile.MOTO -> copy(
            motoUseHighways = DEFAULT.motoUseHighways,
            motoUseTolls = DEFAULT.motoUseTolls,
            motoUseTrails = DEFAULT.motoUseTrails,
            motoUseTracks = DEFAULT.motoUseTracks,
            useFerry = DEFAULT.useFerry
        )
        ActivityProfile.DRIVE -> copy(
            autoUseHighways = DEFAULT.autoUseHighways,
            autoUseTolls = DEFAULT.autoUseTolls,
            autoUseTracks = DEFAULT.autoUseTracks,
            useFerry = DEFAULT.useFerry
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        val s = sanitized()
        put("bicycleType", s.bicycleType.name)
        put("bikeCyclingSpeedKmh", s.bikeCyclingSpeedKmh.toDouble())
        put("bikeUseRoads", s.bikeUseRoads.toDouble())
        put("bikeUseHills", s.bikeUseHills.toDouble())
        put("bikeAvoidBadSurfaces", s.bikeAvoidBadSurfaces.toDouble())
        put("bikeShortest", s.bikeShortest)
        put("hikeWalkingSpeedKmh", s.hikeWalkingSpeedKmh.toDouble())
        put("hikeUseHills", s.hikeUseHills.toDouble())
        put("hikeMaxDifficulty", s.hikeMaxDifficulty)
        put("hikeStepPenalty", s.hikeStepPenalty)
        put("hikeUseLit", s.hikeUseLit.toDouble())
        put("hikeUseTracks", s.hikeUseTracks.toDouble())
        put("motoUseHighways", s.motoUseHighways.toDouble())
        put("motoUseTolls", s.motoUseTolls.toDouble())
        put("motoUseTrails", s.motoUseTrails.toDouble())
        put("motoUseTracks", s.motoUseTracks.toDouble())
        put("autoUseHighways", s.autoUseHighways.toDouble())
        put("autoUseTolls", s.autoUseTolls.toDouble())
        put("autoUseTracks", s.autoUseTracks.toDouble())
        put("useFerry", s.useFerry.toDouble())
    }

    companion object {
        val DEFAULT = ValhallaRoutingOptions()

        fun fromJson(obj: JSONObject?): ValhallaRoutingOptions {
            if (obj == null) return DEFAULT
            return ValhallaRoutingOptions(
                bicycleType = ValhallaBicycleType.fromStored(obj.optString("bicycleType", DEFAULT.bicycleType.name)),
                bikeCyclingSpeedKmh = obj.optDouble("bikeCyclingSpeedKmh", DEFAULT.bikeCyclingSpeedKmh.toDouble()).toFloat(),
                bikeUseRoads = obj.optDouble("bikeUseRoads", DEFAULT.bikeUseRoads.toDouble()).toFloat(),
                bikeUseHills = obj.optDouble("bikeUseHills", DEFAULT.bikeUseHills.toDouble()).toFloat(),
                bikeAvoidBadSurfaces = obj.optDouble("bikeAvoidBadSurfaces", DEFAULT.bikeAvoidBadSurfaces.toDouble()).toFloat(),
                bikeShortest = obj.optBoolean("bikeShortest", DEFAULT.bikeShortest),
                hikeWalkingSpeedKmh = obj.optDouble("hikeWalkingSpeedKmh", DEFAULT.hikeWalkingSpeedKmh.toDouble()).toFloat(),
                hikeUseHills = obj.optDouble("hikeUseHills", DEFAULT.hikeUseHills.toDouble()).toFloat(),
                hikeMaxDifficulty = obj.optInt("hikeMaxDifficulty", DEFAULT.hikeMaxDifficulty),
                hikeStepPenalty = obj.optInt("hikeStepPenalty", DEFAULT.hikeStepPenalty),
                hikeUseLit = obj.optDouble("hikeUseLit", DEFAULT.hikeUseLit.toDouble()).toFloat(),
                hikeUseTracks = obj.optDouble("hikeUseTracks", DEFAULT.hikeUseTracks.toDouble()).toFloat(),
                motoUseHighways = obj.optDouble("motoUseHighways", DEFAULT.motoUseHighways.toDouble()).toFloat(),
                motoUseTolls = obj.optDouble("motoUseTolls", DEFAULT.motoUseTolls.toDouble()).toFloat(),
                motoUseTrails = obj.optDouble("motoUseTrails", DEFAULT.motoUseTrails.toDouble()).toFloat(),
                motoUseTracks = obj.optDouble("motoUseTracks", DEFAULT.motoUseTracks.toDouble()).toFloat(),
                autoUseHighways = obj.optDouble("autoUseHighways", DEFAULT.autoUseHighways.toDouble()).toFloat(),
                autoUseTolls = obj.optDouble("autoUseTolls", DEFAULT.autoUseTolls.toDouble()).toFloat(),
                autoUseTracks = obj.optDouble("autoUseTracks", DEFAULT.autoUseTracks.toDouble()).toFloat(),
                useFerry = obj.optDouble("useFerry", DEFAULT.useFerry.toDouble()).toFloat()
            ).sanitized()
        }

        fun fromJsonString(raw: String?): ValhallaRoutingOptions {
            if (raw.isNullOrBlank()) return DEFAULT
            return runCatching { fromJson(JSONObject(raw)) }.getOrDefault(DEFAULT)
        }
    }
}

enum class NavManeuverType {
    START,
    CONTINUE,
    SLIGHT_LEFT,
    LEFT,
    SHARP_LEFT,
    SLIGHT_RIGHT,
    RIGHT,
    SHARP_RIGHT,
    UTURN,
    ROUNDABOUT,
    ARRIVE
}

data class NavRoutePoint(
    val lat: Double,
    val lon: Double
)

data class NavStep(
    val type: NavManeuverType,
    val distanceMeters: Double,
    val startIndex: Int,
    val endIndex: Int,
    val roundaboutExit: Int = 0
)

data class NavRoute(
    val destLat: Double,
    val destLon: Double,
    val destLabel: String,
    val profile: ActivityProfile,
    val avoidRoads: Boolean,
    val points: List<NavRoutePoint>,
    val steps: List<NavStep>,
    val totalDistanceM: Double,
    val totalDurationSec: Double,
    val provider: String,
    val isFollowTrack: Boolean = false,
    val isReversed: Boolean = false,
    val followTrackStartIndex: Int = 0,
    val directPointRanges: List<IntRange> = emptyList()
)

data class PlannerWaypoint(
    val lat: Double,
    val lon: Double,
    val label: String = "",
    val directToNext: Boolean = false
)

data class PlaceSearchResult(
    val name: String,
    val subtitle: String,
    val lat: Double,
    val lon: Double
)

enum class PlannerFailureKind {
    NONE,
    DISTANCE_LIMIT,
    NO_PATH,
    OTHER
}

data class NavState(
    val isActive: Boolean = false,
    val isLoading: Boolean = false,
    val isRerouting: Boolean = false,
    val route: NavRoute? = null,
    val currentStepIndex: Int = 0,
    val distanceToNextM: Double = 0.0,
    val remainingDistanceM: Double = 0.0,
    val remainingDurationSec: Double = 0.0,
    val isOffRoute: Boolean = false,
    val isOnApproach: Boolean = false,
    val hasArrived: Boolean = false,
    val voiceEnabled: Boolean = true,
    val avoidRoads: Boolean = true,
    val routingOptions: ValhallaRoutingOptions = ValhallaRoutingOptions.DEFAULT,
    val avoidPoints: List<NavRoutePoint> = emptyList(),
    val isPlanning: Boolean = false,
    val plannerWaypoints: List<PlannerWaypoint> = emptyList(),
    val plannerInsertBeforeFinish: Boolean = false,
    val selectedPlannerIndex: Int? = null,
    val plannerDirectMode: Boolean = false,
    val lastPlannerRouteFailed: Boolean = false,
    val plannerFailureKind: PlannerFailureKind = PlannerFailureKind.NONE,
    val plannerFailureDetail: String? = null,
    val plannedRoute: NavRoute? = null,
    val errorMessage: String? = null,
    val searchResults: List<PlaceSearchResult> = emptyList(),
    val isSearching: Boolean = false
) {
    val currentStep: NavStep?
        get() = route?.steps?.getOrNull(currentStepIndex)
}

/**
 * Decodes Google/Valhalla encoded polylines (precision 1e6 for Valhalla/OSRM polyline6).
 */
object PolylineDecoder {
    fun decode(encoded: String, precision: Double = 1e6): List<NavRoutePoint> {
        val result = ArrayList<NavRoutePoint>()
        var index = 0
        val len = encoded.length
        var lat = 0L
        var lon = 0L

        while (index < len) {
            var shift = 0
            var chunk = 0L
            do {
                if (index >= len) break
                val b = encoded[index++].code - 63
                chunk = chunk or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20)
            val dLat = if ((chunk and 1L) != 0L) (chunk shr 1).inv() else (chunk shr 1)
            lat += dLat

            shift = 0
            chunk = 0L
            do {
                if (index >= len) break
                val b = encoded[index++].code - 63
                chunk = chunk or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20)
            val dLon = if ((chunk and 1L) != 0L) (chunk shr 1).inv() else (chunk shr 1)
            lon += dLon

            result.add(NavRoutePoint(lat / precision, lon / precision))
        }
        return result
    }
}
