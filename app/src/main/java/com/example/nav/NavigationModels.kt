package com.example.nav

import com.example.data.ActivityProfile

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
    val avoidPoints: List<NavRoutePoint> = emptyList(),
    val isPlanning: Boolean = false,
    val plannerWaypoints: List<PlannerWaypoint> = emptyList(),
    val plannerInsertBeforeFinish: Boolean = false,
    val selectedPlannerIndex: Int? = null,
    val plannerDirectMode: Boolean = false,
    val lastPlannerRouteFailed: Boolean = false,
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
