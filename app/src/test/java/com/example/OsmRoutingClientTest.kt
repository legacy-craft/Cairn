package com.example

import com.example.data.ActivityProfile
import com.example.nav.NavManeuverType
import com.example.nav.NavRoutePoint
import com.example.nav.OsmRoutingClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OsmRoutingClientTest {

    private fun encodePolyline6(points: List<NavRoutePoint>): String {
        val out = StringBuilder()
        var lastLat = 0L
        var lastLon = 0L
        fun encodeValue(v: Long) {
            var num = if (v < 0) (v shl 1).inv() else (v shl 1)
            while (num >= 0x20L) {
                out.append(((0x20L or (num and 0x1fL)) + 63L).toInt().toChar())
                num = num shr 5
            }
            out.append((num + 63L).toInt().toChar())
        }
        for (p in points) {
            val lat = Math.round(p.lat * 1e6)
            val lon = Math.round(p.lon * 1e6)
            encodeValue(lat - lastLat)
            encodeValue(lon - lastLon)
            lastLat = lat
            lastLon = lon
        }
        return out.toString()
    }

    @Test
    fun parseValhallaRoute_missingManeuvers_extractsTurnsAndPlacesArriveAtEnd() {
        val pts = listOf(
            NavRoutePoint(45.0000, 9.0000),
            NavRoutePoint(45.0000, 9.0010),
            NavRoutePoint(45.0000, 9.0020),
            NavRoutePoint(45.0010, 9.0020),
            NavRoutePoint(45.0020, 9.0020)
        )
        val shape = encodePolyline6(pts)
        val json = """
            {
              "trip": {
                "status": 0,
                "summary": { "length": 0.38, "time": 320.0 },
                "legs": [
                  { "shape": "$shape" }
                ]
              }
            }
        """.trimIndent()

        val route = OsmRoutingClient().parseValhallaRoute(
            body = json,
            waypoints = listOf(pts.first(), pts.last()),
            destLabel = "Test Loop",
            profile = ActivityProfile.HIKE,
            avoidRoads = false
        )

        assertTrue("Expected at least START and ARRIVE steps", route.steps.size >= 2)
        assertEquals(NavManeuverType.START, route.steps.first().type)
        assertEquals(NavManeuverType.ARRIVE, route.steps.last().type)
        assertEquals(route.points.lastIndex, route.steps.last().startIndex)
        assertTrue("ARRIVE must not sit at start index 0", route.steps.last().startIndex > 0)
        assertEquals(380.0, route.totalDistanceM, 0.1)
    }

    @Test
    fun parseValhallaRoute_singleArriveAtZero_fallsBackToValidStartAndEnd() {
        val pts = listOf(
            NavRoutePoint(45.0000, 9.0000),
            NavRoutePoint(45.0100, 9.0000)
        )
        val shape = encodePolyline6(pts)
        val json = """
            {
              "trip": {
                "status": 0,
                "summary": { "length": 1.11, "time": 900.0 },
                "legs": [
                  {
                    "shape": "$shape",
                    "maneuvers": [
                      { "type": 4, "length": 1.11, "begin_shape_index": 0, "end_shape_index": 1 }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val route = OsmRoutingClient().parseValhallaRoute(
            body = json,
            waypoints = listOf(pts.first(), pts.last()),
            destLabel = "Straight Test",
            profile = ActivityProfile.HIKE,
            avoidRoads = false
        )

        assertEquals(2, route.steps.size)
        assertEquals(NavManeuverType.START, route.steps[0].type)
        assertEquals(NavManeuverType.ARRIVE, route.steps[1].type)
        assertEquals(route.points.lastIndex, route.steps[1].startIndex)
    }

    @Test
    fun parseValhallaRoute_validManeuvers_preservesTurnsAndArrive() {
        val pts = listOf(
            NavRoutePoint(45.0000, 9.0000),
            NavRoutePoint(45.0000, 9.0020),
            NavRoutePoint(45.0020, 9.0020)
        )
        val shape = encodePolyline6(pts)
        val json = """
            {
              "trip": {
                "status": 0,
                "summary": { "length": 0.38, "time": 300.0 },
                "legs": [
                  {
                    "shape": "$shape",
                    "maneuvers": [
                      { "type": 1, "length": 0.16, "begin_shape_index": 0, "end_shape_index": 1 },
                      { "type": 15, "length": 0.22, "begin_shape_index": 1, "end_shape_index": 2 },
                      { "type": 4, "length": 0.0, "begin_shape_index": 2, "end_shape_index": 2 }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val route = OsmRoutingClient().parseValhallaRoute(
            body = json,
            waypoints = listOf(pts.first(), pts.last()),
            destLabel = "Corner Test",
            profile = ActivityProfile.BIKE,
            avoidRoads = false
        )

        assertEquals(3, route.steps.size)
        assertEquals(NavManeuverType.START, route.steps[0].type)
        assertEquals(NavManeuverType.LEFT, route.steps[1].type)
        assertEquals(NavManeuverType.ARRIVE, route.steps[2].type)
        assertEquals(2, route.steps[2].startIndex)
    }

    @Test
    fun parseValhallaError_classifiesDistanceLimitAndNoPath() {
        val client = OsmRoutingClient()
        val distErr = client.parseValhallaError(
            httpCode = 400,
            body = """{"error_code":154,"error":"Path distance exceeds the max distance limit: 250000 meters"}"""
        )
        assertEquals(154, distErr.errorCode)
        assertTrue(distErr.isDistanceLimitError())

        val noPathErr = client.parseValhallaError(
            httpCode = 400,
            body = """{"error_code":442,"error":"No path could be found for input"}"""
        )
        assertEquals(442, noPathErr.errorCode)
        assertTrue(noPathErr.isNoPathError())
    }
}
