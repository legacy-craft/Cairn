package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ActivityProfile
import com.example.data.GeoUtils
import com.example.data.TrackPointEntity
import com.example.nav.GpxTurnExtractor
import com.example.nav.NavManeuverType
import com.example.nav.NavRoute
import com.example.nav.NavRoutePoint
import com.example.nav.NavStep
import com.example.nav.NavigationController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Deterministic JVM/Robolectric simulations for Cairn's navigation, GPX follow-track,
 * closed-loop handling, reverse direction, nearest-point join, approach merge, and avoid points.
 * Lives exclusively in src/test so zero demo/sample data ships inside the production APK.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NavigationSimulationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        NavigationController.stopNavigation()
        NavigationController.stopPlanner()
        NavigationController.clearAvoidPoints(null, null, ActivityProfile.BIKE)
    }

    @After
    fun tearDown() {
        NavigationController.stopNavigation()
        NavigationController.stopPlanner()
        NavigationController.clearAvoidPoints(null, null, ActivityProfile.BIKE)
    }

    @Test
    fun `l-shaped track turns right forward and left reversed`() {
        // Go North 300 m, then turn East 300 m
        val pts = buildSegment(43.9300, 10.9100, 43.9327, 10.9100, 25) +
            buildSegment(43.9327, 10.9100, 43.9327, 10.9138, 25).drop(1)

        val forward = GpxTurnExtractor.buildFollowRoute("Test L", ActivityProfile.BIKE, pts, isReversed = false)
        assertNotNull(forward)
        val fwdTurns = forward!!.steps.filter { it.type != NavManeuverType.START && it.type != NavManeuverType.ARRIVE }
        assertTrue("Forward L-turn should detect RIGHT turn, got $fwdTurns", fwdTurns.any { it.type == NavManeuverType.RIGHT })

        val reversed = GpxTurnExtractor.buildFollowRoute("Test L", ActivityProfile.BIKE, pts.reversed(), isReversed = true)
        assertNotNull(reversed)
        assertTrue(reversed!!.isReversed)
        val revTurns = reversed.steps.filter { it.type != NavManeuverType.START && it.type != NavManeuverType.ARRIVE }
        assertTrue("Reversed L-turn should detect LEFT turn, got $revTurns", revTurns.any { it.type == NavManeuverType.LEFT })
    }

    @Test
    fun `closed loop does not prematurely arrive at start and finishes on return`() {
        // ~1.2 km square bike loop (starts and ends at exact same coordinate)
        val loop = buildSegment(43.9300, 10.9100, 43.9327, 10.9100, 20) +
            buildSegment(43.9327, 10.9100, 43.9327, 10.9138, 20).drop(1) +
            buildSegment(43.9327, 10.9138, 43.9300, 10.9138, 20).drop(1) +
            buildSegment(43.9300, 10.9138, 43.9300, 10.9100, 20).drop(1)

        val ok = NavigationController.startFollowTrack(
            context = context,
            title = "Square Loop",
            profile = ActivityProfile.BIKE,
            points = loop,
            voiceEnabled = false,
            reverse = false,
            startFromNearest = false,
            navigateToStart = false
        )
        assertTrue(ok)

        // Fix at exact start point (also identical to finish coordinate!)
        NavigationController.onLocationUpdate(loop.first().lat, loop.first().lon)
        val atStart = NavigationController.state.value
        assertFalse("Closed loop must NOT trigger arrival right at start!", atStart.hasArrived)
        assertTrue("Remaining distance at start should be > 800m, was ${atStart.remainingDistanceM}", atStart.remainingDistanceM > 800.0)

        var prevRem = atStart.remainingDistanceM
        // Walk every 3rd point around the entire loop up to the final arrival zone (~50 m from finish)
        for (i in 3 until (loop.lastIndex - 3) step 3) {
            NavigationController.onLocationUpdate(loop[i].lat, loop[i].lon)
            val st = NavigationController.state.value
            assertFalse("Should not arrive early at idx=$i/${loop.lastIndex}", st.hasArrived)
            assertFalse("Should stay on route at idx=$i", st.isOffRoute)
            assertTrue("Remaining distance should decrease: prev=$prevRem curr=${st.remainingDistanceM}", st.remainingDistanceM <= prevRem + 30.0)
            prevRem = st.remainingDistanceM
        }

        // Finally reach finish
        NavigationController.onLocationUpdate(loop.last().lat, loop.last().lon)
        assertTrue("Should trigger arrival upon completing the loop", NavigationController.state.value.hasArrived)
    }

    @Test
    fun `off-route alert requires two consecutive fixes and recovers when back on track`() {
        val line = buildSegment(43.9300, 10.9100, 43.9390, 10.9100, 40)
        NavigationController.startFollowTrack(context, "Line", ActivityProfile.BIKE, line, voiceEnabled = false)

        // On route
        NavigationController.onLocationUpdate(line[2].lat, line[2].lon)
        assertFalse(NavigationController.state.value.isOffRoute)

        // Single noisy fix ~120 m East -> should NOT flag off-route yet
        NavigationController.onLocationUpdate(line[2].lat, line[2].lon + 0.0015)
        assertFalse("Single noisy fix should not trigger off-route", NavigationController.state.value.isOffRoute)

        // Second consecutive fix ~120 m East -> flags off-route (and keeps GPX route intact!)
        NavigationController.onLocationUpdate(line[2].lat, line[2].lon + 0.0015)
        assertTrue("Two consecutive off-route fixes should trigger isOffRoute", NavigationController.state.value.isOffRoute)
        assertTrue(NavigationController.state.value.route!!.isFollowTrack)

        // Return on route -> clears off-route
        NavigationController.onLocationUpdate(line[3].lat, line[3].lon)
        assertFalse("Returning to track should clear isOffRoute", NavigationController.state.value.isOffRoute)
    }

    @Test
    fun `start from nearest point skips passed half of track`() {
        // Straight 1 km track going North
        val track = buildSegment(43.9300, 10.9100, 43.9390, 10.9100, 50)
        val fullDist = GeoUtils.haversineMeters(track.first().lat, track.first().lon, track.last().lat, track.last().lon)
        val midPt = track[25]

        val ok = NavigationController.startFollowTrack(
            context = context,
            title = "Halfway Test",
            profile = ActivityProfile.BIKE,
            points = track,
            voiceEnabled = false,
            reverse = false,
            startFromNearest = true,
            navigateToStart = false,
            currentGpsLat = midPt.lat,
            currentGpsLon = midPt.lon + 0.0001
        )
        assertTrue(ok)
        val rem = NavigationController.state.value.remainingDistanceM
        assertTrue("Expected ~half distance (~${fullDist / 2}m), got ${rem}m", rem in (fullDist * 0.42)..(fullDist * 0.58))
    }

    @Test
    fun `merge approach with follow track stitches geometry and reverses only gpx segment`() {
        // Road approach: West -> East
        val approachPts = listOf(
            NavRoutePoint(43.9300, 10.9050),
            NavRoutePoint(43.9300, 10.9075),
            NavRoutePoint(43.9300, 10.9100)
        )
        val approach = NavRoute(
            destLat = 43.9300,
            destLon = 10.9100,
            destLabel = "Track",
            profile = ActivityProfile.BIKE,
            avoidRoads = true,
            points = approachPts,
            steps = listOf(
                NavStep(NavManeuverType.START, 400.0, 0, 2),
                NavStep(NavManeuverType.ARRIVE, 0.0, 2, 2)
            ),
            totalDistanceM = 400.0,
            totalDurationSec = 90.0,
            provider = "Valhalla",
            isFollowTrack = false
        )

        // GPX track: North 300 m then East 300 m
        val gpxPts = buildSegment(43.9300, 10.9100, 43.9327, 10.9100, 15) +
            buildSegment(43.9327, 10.9100, 43.9327, 10.9138, 15).drop(1)
        val trackRoute = GpxTurnExtractor.buildFollowRoute("Ridge GPX", ActivityProfile.BIKE, gpxPts)!!

        val merged = NavigationController.mergeApproachWithFollowTrack(approach, trackRoute)
        assertEquals(approach.points.size + trackRoute.points.size - 1, merged.points.size)
        assertEquals(2, merged.followTrackStartIndex)
        assertTrue(merged.isFollowTrack)
        assertEquals("Valhalla+GPX", merged.provider)
        assertEquals(1, merged.steps.count { it.type == NavManeuverType.ARRIVE })
        assertEquals(merged.points.lastIndex, merged.steps.last().startIndex)

        // Confirm GPX portion ends at original GPX finish, not approach start
        assertEquals(trackRoute.destLat, merged.destLat, 1e-6)
        assertEquals(trackRoute.destLon, merged.destLon, 1e-6)
        assertTrue("Total distance should sum approach + GPX", merged.totalDistanceM > trackRoute.totalDistanceM + 350.0)
    }

    @Test
    fun `in-place reverse flips direction and targets original start`() {
        val pts = buildSegment(43.9300, 10.9100, 43.9327, 10.9100, 20) +
            buildSegment(43.9327, 10.9100, 43.9327, 10.9138, 20).drop(1)

        NavigationController.startFollowTrack(context, "Reverse Test", ActivityProfile.BIKE, pts, voiceEnabled = false)
        assertFalse(NavigationController.state.value.route!!.isReversed)

        // Reverse while near the middle corner
        val ok = NavigationController.reverseActiveFollowTrack(43.9327, 10.9100)
        assertTrue(ok)
        val revRoute = NavigationController.state.value.route!!
        assertTrue(revRoute.isReversed)
        // Destination after reversing should be the original start
        assertEquals(pts.first().lat, revRoute.destLat, 0.0002)
        assertEquals(pts.first().lon, revRoute.destLon, 0.0002)
    }

    @Test
    fun `avoid points and planner waypoint lifecycle`() {
        NavigationController.init(context, avoidRoads = true, voiceEnabled = false)
        NavigationController.addAvoidPoint(43.9310, 10.9110, null, null, ActivityProfile.BIKE)
        NavigationController.addAvoidPoint(43.9320, 10.9120, null, null, ActivityProfile.BIKE)
        assertEquals(2, NavigationController.state.value.avoidPoints.size)

        NavigationController.removeAvoidPoint(0, null, null, ActivityProfile.BIKE)
        assertEquals(1, NavigationController.state.value.avoidPoints.size)

        NavigationController.clearAvoidPoints(null, null, ActivityProfile.BIKE)
        assertTrue(NavigationController.state.value.avoidPoints.isEmpty())

        // Planner start, undo, stop
        NavigationController.startPlanner()
        assertTrue(NavigationController.state.value.isPlanning)
        NavigationController.addPlannerWaypoint(43.9300, 10.9100, "Start", ActivityProfile.BIKE)
        assertEquals(1, NavigationController.state.value.plannerWaypoints.size)
        NavigationController.undoPlannerWaypoint(ActivityProfile.BIKE)
        assertTrue(NavigationController.state.value.plannerWaypoints.isEmpty())
        NavigationController.stopPlanner()
        assertFalse(NavigationController.state.value.isPlanning)
    }

    private fun buildSegment(
        lat0: Double,
        lon0: Double,
        lat1: Double,
        lon1: Double,
        count: Int
    ): List<TrackPointEntity> = (0 until count).map { i ->
        val f = i.toDouble() / (count - 1).coerceAtLeast(1)
        TrackPointEntity(
            trackId = 1L,
            segmentIndex = 0,
            lat = lat0 + (lat1 - lat0) * f,
            lon = lon0 + (lon1 - lon0) * f,
            ele = 100.0,
            timeMs = 1_700_000_000_000L + i * 5_000L,
            speedMs = 4.5f,
            accuracyM = 4.0f
        )
    }
}
