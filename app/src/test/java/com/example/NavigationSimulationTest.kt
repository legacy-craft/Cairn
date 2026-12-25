package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ActivityProfile
import com.example.data.GeoUtils
import com.example.data.GpxCodec
import com.example.data.TrackPointEntity
import com.example.maps.Map3DCamera
import com.example.nav.GpxTurnExtractor
import com.example.nav.NavManeuverType
import com.example.nav.NavRoute
import com.example.nav.NavRoutePoint
import com.example.nav.NavStep
import com.example.nav.NavigationController
import com.example.nav.OsmRoutingClient
import com.example.nav.PlannerWaypoint
import com.example.video.ReliveFrameRenderer
import kotlinx.coroutines.runBlocking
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
    fun `off-route alert requires three consecutive reliable fixes and recovers when back on track`() {
        val line = buildSegment(43.9300, 10.9100, 43.9390, 10.9100, 40)
        NavigationController.startFollowTrack(context, "Line", ActivityProfile.BIKE, line, voiceEnabled = false)

        // On route
        NavigationController.onLocationUpdate(line[2].lat, line[2].lon, accuracyM = 5f)
        assertFalse(NavigationController.state.value.isOffRoute)

        // Noisy cell fix (> 45m accuracy) must NOT count as off-route
        NavigationController.onLocationUpdate(line[2].lat, line[2].lon + 0.0015, accuracyM = 60f)
        assertFalse("Inaccurate fix should not trigger off-route", NavigationController.state.value.isOffRoute)

        // 1st and 2nd reliable off-route fixes (~120 m East) -> should NOT flag off-route yet
        NavigationController.onLocationUpdate(line[2].lat, line[2].lon + 0.0015, accuracyM = 6f)
        assertFalse("1st off-route fix should not trigger off-route", NavigationController.state.value.isOffRoute)
        NavigationController.onLocationUpdate(line[2].lat, line[2].lon + 0.0015, accuracyM = 6f)
        assertFalse("2nd off-route fix should not trigger off-route", NavigationController.state.value.isOffRoute)

        // 3rd consecutive reliable off-route fix -> flags off-route (and keeps GPX route intact!)
        NavigationController.onLocationUpdate(line[2].lat, line[2].lon + 0.0015, accuracyM = 6f)
        assertTrue("Three consecutive reliable off-route fixes should trigger isOffRoute", NavigationController.state.value.isOffRoute)
        assertTrue(NavigationController.state.value.route!!.isFollowTrack)

        // Return on route -> clears off-route
        NavigationController.onLocationUpdate(line[3].lat, line[3].lon, accuracyM = 5f)
        assertFalse("Returning to track should clear isOffRoute", NavigationController.state.value.isOffRoute)
    }

    @Test
    fun `segment projection keeps user on route halfway between sparse straight vertices`() {
        // Two vertices ~300 m apart straight North (midpoint is ~150 m from either vertex, 0 m from segment!)
        val midDist = GeoUtils.pointToSegmentMeters(43.93135, 10.9100, 43.9300, 10.9100, 43.9327, 10.9100)
        assertTrue("Midpoint should project cleanly onto segment (<1m), was $midDist", midDist < 1.0)
        val sideDist = GeoUtils.pointToSegmentMeters(43.93135, 10.91025, 43.9300, 10.9100, 43.9327, 10.9100)
        assertTrue("Lateral offset ~20m should stay near 20m, was $sideDist", sideDist in 17.0..23.0)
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

    @Test
    fun `closed loop nearest-point near end rotates full loop and approach transitions cleanly`() {
        val loop = buildSegment(43.9300, 10.9100, 43.9327, 10.9100, 20) +
            buildSegment(43.9327, 10.9100, 43.9327, 10.9138, 20).drop(1) +
            buildSegment(43.9327, 10.9138, 43.9300, 10.9138, 20).drop(1) +
            buildSegment(43.9300, 10.9138, 43.9300, 10.9100, 20).drop(1)

        // User is closest to index 70 (near end of loop!) — must rotate full loop, not truncate to ~80 m
        val nearEnd = loop[loop.lastIndex - 6]
        val started = NavigationController.startFollowTrack(
            context = context,
            title = "Loop Rotate",
            profile = ActivityProfile.BIKE,
            points = loop,
            voiceEnabled = false,
            reverse = false,
            startFromNearest = true,
            navigateToStart = false,
            currentGpsLat = nearEnd.lat + 0.0001,
            currentGpsLon = nearEnd.lon
        )
        assertTrue(started)
        val rotatedRoute = NavigationController.state.value.route!!
        assertTrue(
            "Rotated closed loop should keep full distance (>1000m), was ${rotatedRoute.totalDistanceM}",
            rotatedRoute.totalDistanceM > 1000.0
        )

        // Now attach an approach leg leading to the rotated join point and simulate riding it
        val approachPts = listOf(
            NavRoutePoint(rotatedRoute.points.first().lat, rotatedRoute.points.first().lon - 0.0040),
            NavRoutePoint(rotatedRoute.points.first().lat, rotatedRoute.points.first().lon - 0.0020),
            rotatedRoute.points.first()
        )
        val approach = NavRoute(
            destLat = rotatedRoute.points.first().lat,
            destLon = rotatedRoute.points.first().lon,
            destLabel = "Join",
            profile = ActivityProfile.BIKE,
            avoidRoads = true,
            points = approachPts,
            steps = listOf(
                NavStep(NavManeuverType.START, 300.0, 0, 2),
                NavStep(NavManeuverType.ARRIVE, 0.0, 2, 2)
            ),
            totalDistanceM = 300.0,
            totalDurationSec = 75.0,
            provider = "Valhalla",
            isFollowTrack = false
        )
        val merged = NavigationController.mergeApproachWithFollowTrack(approach, rotatedRoute)
        NavigationController.activateFollowRoute(context, merged, voiceEnabled = false, isApproach = true)

        assertTrue("Should start in approach mode", NavigationController.state.value.isOnApproach)
        assertFalse(NavigationController.state.value.hasArrived)

        // Walk along the approach leg -> must NOT trigger arrival
        NavigationController.onLocationUpdate(approachPts[0].lat, approachPts[0].lon)
        assertTrue(NavigationController.state.value.isOnApproach)
        assertFalse(NavigationController.state.value.hasArrived)

        NavigationController.onLocationUpdate(approachPts[1].lat, approachPts[1].lon)
        assertTrue(NavigationController.state.value.isOnApproach)
        assertFalse(NavigationController.state.value.hasArrived)

        // Reach exact join point (which is also the loop finish coordinate!) -> must transition to track, NOT arrive
        NavigationController.onLocationUpdate(approachPts[2].lat, approachPts[2].lon)
        assertFalse("Should exit approach state upon joining track", NavigationController.state.value.isOnApproach)
        assertFalse("Must NOT say arrived right when joining the loop!", NavigationController.state.value.hasArrived)

        // Ride the full rotated GPX loop to the end
        for (i in (merged.followTrackStartIndex + 2) until (merged.points.lastIndex - 3) step 3) {
            NavigationController.onLocationUpdate(merged.points[i].lat, merged.points[i].lon)
            assertFalse("Should not arrive early at merged idx=$i", NavigationController.state.value.hasArrived)
        }
        NavigationController.onLocationUpdate(merged.points.last().lat, merged.points.last().lon)
        assertTrue("Should arrive after completing the rotated loop", NavigationController.state.value.hasArrived)
    }

    @Test
    fun `homogeneous near-plane clipping eliminates behind-camera inversions`() {
        val behindA = Map3DCamera.HomogeneousPoint(-20f, -50f, -0.5f)
        val behindB = Map3DCamera.HomogeneousPoint(30f, -80f, -0.1f)
        assertEquals(null, Map3DCamera.clipSegmentByW(behindA, behindB))

        val front = Map3DCamera.HomogeneousPoint(100f, 200f, 1.0f)
        val behind = Map3DCamera.HomogeneousPoint(-100f, -400f, -0.5f)
        val clipped = Map3DCamera.clipSegmentByW(front, behind)
        assertNotNull(clipped)
        assertEquals(100f, clipped!!.first.first, 0.01f)
        assertEquals(200f, clipped.first.second, 0.01f)
        assertTrue("Clipped endpoint must be finite", clipped.second.first.isFinite() && clipped.second.second.isFinite())
        assertTrue("Clipped Y should stay above/near horizon without sign-flip spike", clipped.second.second < 200f)
    }

    @Test
    fun `gpx parser skips missing out-of-range and null-island trackpoints`() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <trk><name>Clean Test</name><trkseg>
                <trkpt lat="43.9300" lon="10.9100"><ele>100</ele></trkpt>
                <trkpt lat="0.0" lon="0.0"><ele>0</ele></trkpt>
                <trkpt><ele>50</ele></trkpt>
                <trkpt lat="99.0" lon="10.9110"><ele>110</ele></trkpt>
                <trkpt lat="43.9310" lon="10.9110"><ele>120</ele></trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent()
        val (name, pts) = GpxCodec.parseGpx(gpx.byteInputStream(), "Fallback")
        assertEquals("Clean Test", name)
        assertEquals(2, pts.size)
        assertEquals(43.9300, pts[0].lat, 1e-6)
        assertEquals(43.9310, pts[1].lat, 1e-6)
    }

    @Test
    fun `sparse closed loop with 6 points does not arrive prematurely at approach join`() {
        // Minimal 6-point closed square (~1.2 km) where start and finish are the same point
        val sparseLoop = listOf(
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 43.9300, lon = 10.9100, ele = 100.0, timeMs = 1_700_000_000_000L, speedMs = 4.5f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 43.9327, lon = 10.9100, ele = 100.0, timeMs = 1_700_000_060_000L, speedMs = 4.5f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 43.9327, lon = 10.9138, ele = 100.0, timeMs = 1_700_000_120_000L, speedMs = 4.5f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 43.9300, lon = 10.9138, ele = 100.0, timeMs = 1_700_000_180_000L, speedMs = 4.5f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 43.9300, lon = 10.9119, ele = 100.0, timeMs = 1_700_000_210_000L, speedMs = 4.5f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 43.9300, lon = 10.9100, ele = 100.0, timeMs = 1_700_000_240_000L, speedMs = 4.5f, accuracyM = 4f)
        )
        val trackRoute = GpxTurnExtractor.buildFollowRoute("Sparse Loop", ActivityProfile.BIKE, sparseLoop)!!
        val approachPts = listOf(
            NavRoutePoint(43.9300, 10.9060),
            NavRoutePoint(43.9300, 10.9080),
            trackRoute.points.first()
        )
        val approach = NavRoute(
            destLat = trackRoute.points.first().lat,
            destLon = trackRoute.points.first().lon,
            destLabel = "Sparse Loop",
            profile = ActivityProfile.BIKE,
            avoidRoads = true,
            points = approachPts,
            steps = listOf(
                NavStep(NavManeuverType.START, 320.0, 0, 2),
                NavStep(NavManeuverType.ARRIVE, 0.0, 2, 2)
            ),
            totalDistanceM = 320.0,
            totalDurationSec = 80.0,
            provider = "Valhalla",
            isFollowTrack = false
        )
        val merged = NavigationController.mergeApproachWithFollowTrack(approach, trackRoute)
        NavigationController.activateFollowRoute(context, merged, voiceEnabled = false, isApproach = true)

        NavigationController.onLocationUpdate(approachPts[1].lat, approachPts[1].lon)
        assertTrue(NavigationController.state.value.isOnApproach)
        assertFalse(NavigationController.state.value.hasArrived)

        // Reaching exact join coordinate (identical to loop finish) must transition to track, NOT trigger arrival
        NavigationController.onLocationUpdate(approachPts[2].lat, approachPts[2].lon)
        assertFalse(NavigationController.state.value.isOnApproach)
        assertFalse("Sparse 6-point loop must NOT trigger arrival on join!", NavigationController.state.value.hasArrived)

        // Walk the remaining 5 GPX vertices and finish
        for (i in (merged.followTrackStartIndex + 1) until merged.points.lastIndex) {
            NavigationController.onLocationUpdate(merged.points[i].lat, merged.points[i].lon)
            assertFalse("Should not arrive early at merged idx=$i", NavigationController.state.value.hasArrived)
        }
        NavigationController.onLocationUpdate(merged.points.last().lat, merged.points.last().lon)
        assertTrue("Should arrive at end of sparse loop", NavigationController.state.value.hasArrived)
    }

    @Test
    fun `planner waypoint reorder remove and direct-leg toggles preserve invariants`() {
        NavigationController.init(context, avoidRoads = true, voiceEnabled = false)
        NavigationController.startPlanner()
        assertFalse(NavigationController.state.value.plannerDirectMode)

        NavigationController.addPlannerWaypoint(43.9300, 10.9100, "S", ActivityProfile.HIKE)
        NavigationController.addPlannerWaypoint(43.9315, 10.9110, "M", ActivityProfile.HIKE)
        NavigationController.togglePlannerDirectMode()
        assertTrue(NavigationController.state.value.plannerDirectMode)
        NavigationController.addPlannerWaypoint(43.9330, 10.9125, "F", ActivityProfile.HIKE)

        var wps = NavigationController.state.value.plannerWaypoints
        assertEquals(3, wps.size)
        assertFalse(wps[0].directToNext)
        assertTrue("New leg added under direct mode should mark previous waypoint directToNext", wps[1].directToNext)
        assertFalse("Final waypoint should never have outgoing directToNext", wps[2].directToNext)

        // Select middle waypoint and move it earlier (becomes index 0)
        NavigationController.selectPlannerWaypoint(1)
        assertEquals(1, NavigationController.state.value.selectedPlannerIndex)
        NavigationController.movePlannerWaypoint(1, -1, ActivityProfile.HIKE)
        wps = NavigationController.state.value.plannerWaypoints
        assertEquals("M", wps[0].label)
        assertEquals("S", wps[1].label)
        assertEquals("F", wps[2].label)
        assertEquals(0, NavigationController.state.value.selectedPlannerIndex)
        assertFalse("Last waypoint remains non-direct after reorder", wps.last().directToNext)

        // Toggle leg 0 direct flag
        val beforeLeg0 = wps[0].directToNext
        NavigationController.togglePlannerLegDirect(0, ActivityProfile.HIKE)
        assertEquals(!beforeLeg0, NavigationController.state.value.plannerWaypoints[0].directToNext)

        // Remove middle waypoint ("S")
        NavigationController.removePlannerWaypoint(1, ActivityProfile.HIKE)
        wps = NavigationController.state.value.plannerWaypoints
        assertEquals(2, wps.size)
        assertEquals("M", wps[0].label)
        assertEquals("F", wps[1].label)
        assertFalse(wps.last().directToNext)
    }

    @Test
    fun `offline straight-line planner builds interpolated route and direct point ranges`() = runBlocking {
        val waypoints = listOf(
            PlannerWaypoint(43.9300, 10.9100, "S", directToNext = true),
            PlannerWaypoint(43.9327, 10.9100, "P1", directToNext = true),
            PlannerWaypoint(43.9327, 10.9138, "F", directToNext = false)
        )
        val res = OsmRoutingClient().fetchMixedPlannerRoute(
            waypoints = waypoints,
            destLabel = "Cresta Offline",
            profile = ActivityProfile.HIKE,
            avoidRoads = true
        )
        assertTrue("Offline straight-line planning must succeed without network", res.isSuccess)
        val route = res.getOrThrow()
        assertEquals("Linea d'aria", route.provider)
        assertTrue("Straight segments should interpolate ~35m points, got ${route.points.size}", route.points.size > 12)
        assertEquals(listOf(0..route.points.lastIndex), route.directPointRanges)
        val expectedDist = GeoUtils.haversineMeters(43.9300, 10.9100, 43.9327, 10.9100) +
            GeoUtils.haversineMeters(43.9327, 10.9100, 43.9327, 10.9138)
        assertEquals(expectedDist, route.totalDistanceM, 5.0)
        assertEquals(NavManeuverType.START, route.steps.first().type)
        assertEquals(NavManeuverType.ARRIVE, route.steps.last().type)
    }

    @Test
    fun `route preview inserts intermediate waypoints before destination`() {
        NavigationController.init(context, avoidRoads = true, voiceEnabled = false)
        NavigationController.openRoutePreview(
            start = PlannerWaypoint(43.9300, 10.9100, "Partenza"),
            destination = PlannerWaypoint(43.9500, 10.9300, "Destinazione"),
            profile = ActivityProfile.HIKE
        )
        assertTrue(NavigationController.state.value.isPlanning)
        assertTrue(NavigationController.state.value.plannerInsertBeforeFinish)
        assertEquals(listOf("Partenza", "Destinazione"), NavigationController.state.value.plannerWaypoints.map { it.label })

        // Adding stops in preview mode must insert right before Destinazione
        NavigationController.addPlannerWaypoint(43.9400, 10.9200, "Tappa 1", ActivityProfile.HIKE)
        assertEquals(
            listOf("Partenza", "Tappa 1", "Destinazione"),
            NavigationController.state.value.plannerWaypoints.map { it.label }
        )

        NavigationController.togglePlannerDirectMode()
        NavigationController.addPlannerWaypoint(43.9450, 10.9250, "Tappa 2", ActivityProfile.HIKE)
        val wps = NavigationController.state.value.plannerWaypoints
        assertEquals(listOf("Partenza", "Tappa 1", "Tappa 2", "Destinazione"), wps.map { it.label })
        assertTrue("Previous leg should be marked directToNext in straight-line mode", wps[1].directToNext)
        assertFalse("Final destination never has directToNext", wps.last().directToNext)
    }

    @Test
    fun `preset map sources exclude API key maps and include free verified maps`() {
        val ids = com.example.data.PresetMapSources.all.map { it.id }
        assertFalse("OpenTopoMap must be removed from presets", ids.contains("opentopomap"))
        assertFalse("CartoDB Voyager requires API key and must be excluded", ids.contains("carto_voyager"))
        assertFalse("Thunderforest requires API key and must be excluded", ids.contains("thunderforest_outdoors"))
        val esriTopo = com.example.data.PresetMapSources.all.find { it.id == "esri_topo" }
        assertNotNull(esriTopo)
        assertTrue(esriTopo!!.urlTemplate.contains("World_Topo_Map/MapServer/tile/{z}/{y}/{x}"))
        val esriStreet = com.example.data.PresetMapSources.all.find { it.id == "esri_street" }
        assertNotNull(esriStreet)
        assertTrue(esriStreet!!.urlTemplate.contains("World_Street_Map/MapServer/tile/{z}/{y}/{x}"))
        val esriHill = com.example.data.PresetMapSources.all.find { it.id == "esri_hillshade" }
        assertNotNull(esriHill)
        assertTrue(esriHill!!.urlTemplate.contains("Elevation/World_Hillshade/MapServer/tile/{z}/{y}/{x}"))
        val waymarked = com.example.data.PresetMapSources.all.find { it.id == "waymarked_hiking" }
        assertNotNull(waymarked)
        assertTrue(waymarked!!.urlTemplate.contains("tile.waymarkedtrails.org/hiking"))
        assertEquals("osm_standard", ids.first())
    }

    @Test
    fun `video export resolution defaults to 720p under 12MB and renders grounded track cleanly`() {
        val cfg720 = com.example.data.VideoExportConfig()
        assertEquals(720, cfg720.exportWidth)
        assertEquals(1280, cfg720.exportHeight)
        assertTrue("720p default size estimate should be ~9 MB, got ${cfg720.estimatedSizeMb}", cfg720.estimatedSizeMb in 6.0..12.0)

        val cfg1080 = cfg720.copy(
            resolution = com.example.data.VideoResolution.FHD_1080,
            bitrateKbps = com.example.data.VideoResolution.FHD_1080.recommendedBitrateKbps
        )
        assertEquals(1080, cfg1080.exportWidth)
        assertEquals(1920, cfg1080.exportHeight)
        assertTrue("1080p bitrate should be >= 5000 kbps", cfg1080.bitrateKbps >= 5000)

        val pts = buildSegment(43.918, 10.918, 43.928, 10.928, 40)
        val bbox = GeoUtils.computeBoundingBox(pts)!!
        val stats = GeoUtils.computeStats(pts)
        val cumDist = GeoUtils.cumulativeDistances(pts)
        val zoom = com.example.video.ReliveFrameRenderer.chooseBestZoom(bbox, cfg720.format.width, cfg720.format.height)

        for (rawT in listOf(0.0f, 0.35f, 0.80f, 0.96f)) {
            val bmp = android.graphics.Bitmap.createBitmap(720, 1280, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            com.example.video.ReliveFrameRenderer.renderFrame(
                canvas = canvas,
                width = 720,
                height = 1280,
                rawT = rawT,
                title = "Casale - Prato",
                activityProfile = "Trekking",
                points = pts,
                stats = stats,
                cumDistances = cumDist,
                bbox = bbox,
                tileZoom = zoom,
                baseTiles = emptyMap(),
                overlayTiles = emptyMap(),
                photoPins = emptyList(),
                photoBitmaps = emptyMap(),
                config = cfg720
            )
            bmp.recycle()
        }
    }

    @Test
    fun `photo stop freezes route progress completely and all soundtracks render cleanly`() {
        val pin = com.example.data.PhotoPinItem(
            id = "p1",
            uriString = "content://test/p1",
            fileName = "lake.jpg",
            progress = 0.50f
        )
        val cfg = com.example.data.VideoExportConfig(pauseAtPhotos = true)
        val samples = (0..1000).map { i ->
            com.example.video.ReliveFrameRenderer.sampleTimeline(
                rawT = i / 1000f,
                photoPins = listOf(pin),
                peakProgress = 0.85f,
                config = cfg
            )
        }
        val active = samples.filter { it.activePhoto?.id == "p1" }
        assertTrue("Expected a substantial photo stop window, got ${active.size} samples", active.size >= 40)
        assertTrue(
            "routeProgress must stay completely frozen at photo pin (0.50f) during photo stop",
            active.all { kotlin.math.abs(it.routeProgress - 0.50f) < 1e-5f }
        )
        assertTrue("Photo should reach full opacity", active.any { it.activePhotoAlpha >= 0.99f })

        // Verify monotonicity across the entire timeline
        for (i in 1 until samples.size) {
            assertTrue(
                "routeProgress must never move backward",
                samples[i].routeProgress + 1e-5f >= samples[i - 1].routeProgress
            )
        }

        // Verify all 3 audio tracks synthesize non-silent, well-bounded PCM blocks
        for (track in listOf(
            com.example.data.VideoSoundtrack.CAIRN_DRUMS,
            com.example.data.VideoSoundtrack.ALPINE_PULSE,
            com.example.data.VideoSoundtrack.RIDGE_HORIZON
        )) {
            val pcm = com.example.audio.SoundtrackSynthesizer.renderPcmBlock(
                track = track,
                startSampleIndex = 44_100L, // after fade-in
                sampleCount = 8_192,
                volume = 0.7f,
                totalDurationSamples = 44_100L * 20L
            )
            val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }
            assertTrue("Track $track should produce audible signal, peak=$peak", peak > 2_000)
            assertTrue("Track $track should not hard-clip, peak=$peak", peak < 32_000)
        }
    }

    @Test
    fun `custom audio estimate and zoomed-in video zoom bounds are configured correctly`() {
        assertEquals(0.0f, com.example.data.VideoExportConfig.MIN_MAP_ZOOM_OFFSET, 1e-4f)
        assertTrue(com.example.data.VideoExportConfig.MAX_MAP_ZOOM_OFFSET >= 3.0f)

        val noAudio = com.example.data.VideoExportConfig(soundtrack = com.example.data.VideoSoundtrack.NONE, durationSeconds = 28)
        val builtIn = noAudio.copy(soundtrack = com.example.data.VideoSoundtrack.CAIRN_DRUMS)
        val customEmpty = noAudio.copy(soundtrack = com.example.data.VideoSoundtrack.CUSTOM, customAudioUri = null)
        val customSet = noAudio.copy(
            soundtrack = com.example.data.VideoSoundtrack.CUSTOM,
            customAudioUri = "content://media/song.mp3",
            customAudioDurationMs = 180_000L,
            customAudioStartMs = 45_000L
        )

        assertFalse(customEmpty.hasActiveAudio)
        assertTrue(customSet.hasActiveAudio)
        assertEquals(noAudio.estimatedSizeMb, customEmpty.estimatedSizeMb, 1e-6)
        assertTrue(
            "Custom 128kbps stereo audio should add < 0.6 MB over silent for 28s",
            (customSet.estimatedSizeMb - noAudio.estimatedSizeMb) in 0.35..0.55
        )
        assertTrue(
            "Custom audio should add < 0.25 MB over built-in 96kbps audio for 28s",
            (customSet.estimatedSizeMb - builtIn.estimatedSizeMb) < 0.25
        )
        assertEquals("0:45", com.example.audio.CustomAudioProcessor.formatTimeMs(45_000L))
        assertEquals("3:05", com.example.audio.CustomAudioProcessor.formatTimeMs(185_000L))
    }

    @Test
    fun `landscape format exports 16px-aligned dimensions and closes on overview ribbon`() {
        val defaultCfg = com.example.data.VideoExportConfig()

        val endSample = com.example.video.ReliveFrameRenderer.sampleTimeline(
            rawT = 1.0f,
            photoPins = emptyList(),
            peakProgress = 0.6f,
            config = defaultCfg
        )
        assertEquals(1f, endSample.overviewWeight, 1e-5f)
        assertEquals(1f, endSample.overviewRibbonAlpha, 1e-5f)

        val landscape720 = defaultCfg.copy(
            format = com.example.data.VideoAspectFormat.LANDSCAPE_16_9,
            resolution = com.example.data.VideoResolution.HD_720
        )
        assertEquals(1280, landscape720.exportWidth)
        assertEquals(720, landscape720.exportHeight)
        assertEquals(0, landscape720.exportWidth % 16)
        assertEquals(0, landscape720.exportHeight % 16)

        val landscape1080 = landscape720.copy(resolution = com.example.data.VideoResolution.FHD_1080)
        assertEquals(1920, landscape1080.exportWidth)
        assertEquals(1080, landscape1080.exportHeight)

        val pts = buildSegment(44.22, 10.65, 44.24, 10.69, 40)
        val bbox = GeoUtils.computeBoundingBox(pts)!!
        val stats = GeoUtils.computeStats(pts)
        val cumDist = GeoUtils.cumulativeDistances(pts)
        val zoom = com.example.video.ReliveFrameRenderer.chooseBestZoom(
            bbox,
            landscape720.format.width,
            landscape720.format.height
        )

        for (t in listOf(0.03f, 0.45f, 0.95f)) {
            val bmp = android.graphics.Bitmap.createBitmap(
                landscape720.exportWidth,
                landscape720.exportHeight,
                android.graphics.Bitmap.Config.ARGB_8888
            )
            com.example.video.ReliveFrameRenderer.renderFrame(
                canvas = android.graphics.Canvas(bmp),
                width = landscape720.exportWidth,
                height = landscape720.exportHeight,
                rawT = t,
                title = "Cresta Panorama",
                activityProfile = "Trekking",
                points = pts,
                stats = stats,
                cumDistances = cumDist,
                bbox = bbox,
                tileZoom = zoom,
                baseTiles = emptyMap(),
                overlayTiles = emptyMap(),
                photoPins = emptyList(),
                photoBitmaps = emptyMap(),
                config = landscape720
            )
            bmp.recycle()
        }
    }

    @Test
    fun `activity profiles map to pure valhalla costing options and recalculate planned routes`() = runBlocking {
        val router = OsmRoutingClient()

        val custom = com.example.nav.ValhallaRoutingOptions(
            bicycleType = com.example.nav.ValhallaBicycleType.CROSS,
            bikeCyclingSpeedKmh = 26f,
            bikeUseRoads = 0.72f,
            bikeUseHills = 0.30f,
            bikeAvoidBadSurfaces = 0.65f,
            bikeShortest = true,
            hikeWalkingSpeedKmh = 4.2f,
            hikeUseHills = 0.40f,
            hikeMaxDifficulty = 4,
            hikeStepPenalty = 120,
            hikeUseLit = 0.8f,
            hikeUseTracks = 0.9f,
            motoUseHighways = 0.1f,
            motoUseTolls = 0.05f,
            motoUseTrails = 0.8f,
            motoUseTracks = 0.7f,
            autoUseHighways = 0.9f,
            autoUseTolls = 0.5f,
            autoUseTracks = 0.1f,
            useFerry = 0.2f
        )

        val roundTrip = com.example.nav.ValhallaRoutingOptions.fromJson(custom.toJson())
        assertEquals(custom, roundTrip)

        val clamped = custom.copy(bikeCyclingSpeedKmh = 999f, hikeMaxDifficulty = 99, useFerry = -2f).sanitized()
        assertEquals(45f, clamped.bikeCyclingSpeedKmh, 0.001f)
        assertEquals(6, clamped.hikeMaxDifficulty)
        assertEquals(0f, clamped.useFerry, 0.001f)

        val (vBikeCost, vBikeOpts) = router.buildValhallaCosting(ActivityProfile.BIKE, avoidRoads = true, options = custom)
        assertEquals("bicycle", vBikeCost)
        val bikeObj = vBikeOpts.getJSONObject("bicycle")
        assertEquals("Cross", bikeObj.getString("bicycle_type"))
        assertEquals(26.0, bikeObj.getDouble("cycling_speed"), 0.001)
        assertEquals(0.72, bikeObj.getDouble("use_roads"), 0.001)
        assertEquals(0.30, bikeObj.getDouble("use_hills"), 0.001)
        assertEquals(0.65, bikeObj.getDouble("avoid_bad_surfaces"), 0.001)
        assertEquals(0.20, bikeObj.getDouble("use_ferry"), 0.001)
        assertTrue(bikeObj.getBoolean("shortest"))
        assertFalse("Valhalla bicycle costing should not send undocumented use_tracks", bikeObj.has("use_tracks"))

        val (vHikeCost, vHikeOpts) = router.buildValhallaCosting(ActivityProfile.HIKE, avoidRoads = true, options = custom)
        assertEquals("pedestrian", vHikeCost)
        val hikeObj = vHikeOpts.getJSONObject("pedestrian")
        assertEquals(4, hikeObj.getInt("max_hiking_difficulty"))
        assertEquals(120.0, hikeObj.getDouble("step_penalty"), 0.001)
        assertEquals(0.8, hikeObj.getDouble("use_lit"), 0.001)
        assertEquals(0.9, hikeObj.getDouble("use_tracks"), 0.001)
        assertEquals(0.2, hikeObj.getDouble("use_ferry"), 0.001)

        val (vMotoCost, vMotoOpts) = router.buildValhallaCosting(ActivityProfile.MOTO, avoidRoads = true, options = custom)
        val (vDriveCost, vDriveOpts) = router.buildValhallaCosting(ActivityProfile.DRIVE, avoidRoads = true, options = custom)
        assertEquals("motorcycle", vMotoCost)
        assertEquals("auto", vDriveCost)
        assertTrue(
            "Auto should keep higher highway weight than Moto",
            vDriveOpts.getJSONObject("auto").getDouble("use_highways") >
                vMotoOpts.getJSONObject("motorcycle").getDouble("use_highways")
        )
        assertEquals(0.8, vMotoOpts.getJSONObject("motorcycle").getDouble("use_trails"), 0.001)

        NavigationController.init(context, avoidRoads = true, voiceEnabled = false, routingOptions = custom)
        assertEquals(custom, NavigationController.state.value.routingOptions)
        NavigationController.startPlanner()
        NavigationController.togglePlannerDirectMode()
        NavigationController.addPlannerWaypoint(43.9300, 10.9100, "A", ActivityProfile.DRIVE)
        NavigationController.addPlannerWaypoint(43.9330, 10.9135, "B", ActivityProfile.DRIVE)

        val deadline1 = System.currentTimeMillis() + 3000L
        while (NavigationController.state.value.plannedRoute == null && System.currentTimeMillis() < deadline1) {
            kotlinx.coroutines.delay(25L)
        }
        assertEquals(ActivityProfile.DRIVE, NavigationController.state.value.plannedRoute?.profile)

        NavigationController.onProfileChanged(ActivityProfile.BIKE)
        val deadline2 = System.currentTimeMillis() + 3000L
        while (NavigationController.state.value.plannedRoute?.profile != ActivityProfile.BIKE && System.currentTimeMillis() < deadline2) {
            kotlinx.coroutines.delay(25L)
        }
        assertEquals(ActivityProfile.BIKE, NavigationController.state.value.plannedRoute?.profile)
        assertEquals(ActivityProfile.HIKE, ActivityProfile.HIKE)
    }

    @Test
    fun `closing overview zooms out independently of userZoomOffset and frames entire extended track`() {
        // 90 km diagonal extended ride across Tuscany
        val pts = buildSegment(43.50, 10.30, 44.15, 11.25, 120)
        val bbox = GeoUtils.computeBoundingBox(pts)!!
        val stats = GeoUtils.computeStats(pts)
        val cumDist = GeoUtils.cumulativeDistances(pts)
        val centerLat = (bbox.minLat + bbox.maxLat) / 2.0
        val centerLon = (bbox.minLon + bbox.maxLon) / 2.0
        val (cWx, cWy) = GeoUtils.latLonToWorldNormalized(centerLat, centerLon)

        for (format in com.example.data.VideoAspectFormat.entries) {
            val w = format.width
            val h = format.height
            val scale = kotlin.math.min(w, h) / 1080f
            val pivotX = w / 2f
            val overviewPivotY = if (w == h || w > h) 0.545f else 0.525f
            val pivotY = h * overviewPivotY
            val overviewTiltDeg = 28f

            val ovZoom = com.example.video.ReliveFrameRenderer.computeOverviewFitZoom(
                bbox = bbox,
                points = pts,
                viewW = w,
                viewH = h,
                scale = scale,
                overviewTiltDeg = overviewTiltDeg,
                overviewPivotY = overviewPivotY
            )
            // Verify zoomed-in follow offset produces a much tighter follow zoom than overview,
            // while every point of the 90km route still projects inside safe screen bounds at overviewZoom.
            val maxCfg = com.example.data.VideoExportConfig(
                format = format,
                resolution = com.example.data.VideoResolution.HD_720,
                cameraMode = com.example.data.CameraOrientationMode.POV,
                mapZoomOffset = com.example.data.VideoExportConfig.MAX_MAP_ZOOM_OFFSET
            )
            assertTrue("MAX_MAP_ZOOM_OFFSET should allow >= 4.0 zoom levels on extended tours", maxCfg.mapZoomOffset >= 4.0f)

            val persp = com.example.maps.Map3DCamera.buildPerspectiveMatrix(
                pivotX = pivotX,
                pivotY = pivotY,
                rotationDeg = 0f,
                tiltDeg = overviewTiltDeg,
                viewW = w.toFloat(),
                viewH = h.toFloat(),
                zoomBoost = 1f + 0.14f * (overviewTiltDeg / 46f),
                depthFactor = 1.24f
            )
            val matValues = FloatArray(9).also { persp.getValues(it) }
            val worldPx = (256.0 * Math.pow(2.0, ovZoom.toDouble()) * scale).toFloat()

            for (pt in pts) {
                val (wx, wy) = GeoUtils.latLonToWorldNormalized(pt.lat, pt.lon)
                val sx0 = pivotX + ((wx - cWx) * worldPx).toFloat()
                val sy0 = pivotY + ((wy - cWy) * worldPx).toFloat()
                val hp = com.example.maps.Map3DCamera.projectHomogeneous(matValues, sx0, sy0)
                assertTrue("Point in $format overview must stay in front of camera", hp.isInFront)
                val sx = hp.x / hp.w
                val sy = hp.y / hp.w
                assertTrue("Point X=$sx out of horizontal frame [0..$w] in $format", sx in (w * 0.05f)..(w * 0.95f))
                assertTrue("Point Y=$sy clips ribbon/edge in $format (h=$h)", sy in (128f * scale)..(h * 0.92f))
            }

            // Render end-of-video overview frame with max userZoomOffset cleanly
            val expW = maxCfg.exportWidth
            val expH = maxCfg.exportHeight
            val bmp = android.graphics.Bitmap.createBitmap(expW, expH, android.graphics.Bitmap.Config.ARGB_8888)
            val tileZ = (com.example.video.ReliveFrameRenderer.chooseBestZoom(bbox, w, h) + maxCfg.mapZoomOffset.toInt()).coerceIn(5, 16)
            com.example.video.ReliveFrameRenderer.renderFrame(
                canvas = android.graphics.Canvas(bmp),
                width = expW,
                height = expH,
                rawT = 1.0f,
                title = "Giro Esteso 90km",
                activityProfile = "Bike",
                points = pts,
                stats = stats,
                cumDistances = cumDist,
                bbox = bbox,
                tileZoom = tileZ,
                baseTiles = emptyMap(),
                overlayTiles = emptyMap(),
                photoPins = emptyList(),
                photoBitmaps = emptyMap(),
                config = maxCfg
            )
            bmp.recycle()
        }
    }

    @Test
    fun `pov camera rotation stays continuous across 180-degree South and full loop`() {
        // Closed 22 km elliptical loop crossing N -> E -> S (180 deg) -> W -> N
        val loopPts = (0..180).map { i ->
            val theta = (i.toDouble() / 180.0) * 2.0 * Math.PI
            TrackPointEntity(
                trackId = 2L,
                segmentIndex = 0,
                lat = 43.82 + 0.035 * kotlin.math.cos(theta),
                lon = 10.95 + 0.055 * kotlin.math.sin(theta),
                ele = 200.0 + 90.0 * kotlin.math.sin(theta),
                timeMs = 1_700_000_000_000L + i * 60_000L,
                speedMs = 5.5f,
                accuracyM = 4.0f
            )
        }
        val stats = GeoUtils.computeStats(loopPts)
        val cumDist = GeoUtils.cumulativeDistances(loopPts)
        val povCfg = com.example.data.VideoExportConfig(
            cameraMode = com.example.data.CameraOrientationMode.POV,
            durationSeconds = 28,
            fps = 30
        )
        val totalFrames = 28 * 30
        var prevBearing = com.example.video.ReliveFrameRenderer.sampleCameraBearing(
            points = loopPts,
            cumDistances = cumDist,
            rawT = 0f,
            stats = stats,
            photoPins = emptyList(),
            config = povCfg
        )
        var maxStepDeg = 0f
        for (f in 1..totalFrames) {
            val rawT = f.toFloat() / totalFrames.toFloat()
            val curBearing = com.example.video.ReliveFrameRenderer.sampleCameraBearing(
                points = loopPts,
                cumDistances = cumDist,
                rawT = rawT,
                stats = stats,
                photoPins = emptyList(),
                config = povCfg
            )
            var delta = (curBearing - prevBearing) % 360f
            if (delta > 180f) delta -= 360f
            if (delta < -180f) delta += 360f
            val absStep = kotlin.math.abs(delta)
            if (absStep > maxStepDeg) maxStepDeg = absStep
            assertTrue(
                "POV camera jumped by $absStep deg at frame $f (rawT=$rawT)",
                absStep < 4.5f
            )
            prevBearing = curBearing
        }
        assertTrue("Expected smooth non-zero loop rotation, maxStepDeg=$maxStepDeg", maxStepDeg in 0.1f..4.5f)
    }

    @Test
    fun `map preferences active tab and video editor session survive store recreation`() = runBlocking {
        val store1 = com.example.data.PreferencesStore(context)
        store1.setBaseSourceId("esri_topo")
        store1.setOverlaySourceId("waymarked_hiking")
        store1.setOverlayOpacity(0.55f)
        store1.saveLastCamera(44.1234, 10.9876, 14.5f)
        store1.saveActiveTab("VIDEO")

        val cfg = com.example.data.VideoExportConfig(
            format = com.example.data.VideoAspectFormat.LANDSCAPE_16_9,
            resolution = com.example.data.VideoResolution.FHD_1080,
            durationSeconds = 36,
            baseDurationSeconds = 36,
            mapZoomOffset = 2.5f,
            cameraMode = com.example.data.CameraOrientationMode.POV,
            routeColorMode = com.example.data.RouteColorMode.ELEVATION,
            soundtrack = com.example.data.VideoSoundtrack.ALPINE_PULSE
        )
        val pin = com.example.data.PhotoPinItem(
            id = "pin_1",
            uriString = "content://media/external/images/media/42",
            fileName = "cresta.jpg",
            lat = 44.125,
            lon = 10.990,
            timestampMs = 1_700_000_000_000L,
            matchSource = "EXIF GPS",
            progress = 0.42f,
            hasExifGps = true,
            hasExifTime = true,
            noteText = "Vista dalla cresta"
        )
        store1.saveVideoSession(
            com.example.data.SavedVideoSession(
                trackId = 77L,
                baseSourceId = "esri_imagery",
                overlaySourceId = "waymarked_mtb",
                config = cfg,
                photoPins = listOf(pin),
                photoFilter = com.example.data.PhotoPlacementFilter.EXIF_GPS,
                photoAddMode = com.example.data.PhotoAddMode.AUTO_EXIF,
                exportFilePath = "/tmp/cairn_test.mp4",
                exportGalleryUri = "content://media/external/video/media/99"
            )
        )

        // Fresh PreferencesStore instance (simulating process / Activity recreation)
        val store2 = com.example.data.PreferencesStore(context)
        val fastSnap = store2.readFastPrefsSnapshot()
        assertEquals("esri_topo", fastSnap.baseSourceId)
        assertEquals("waymarked_hiking", fastSnap.overlaySourceId)
        assertEquals(0.55f, fastSnap.overlayOpacity, 1e-4f)
        assertTrue(fastSnap.hasSavedCamera)
        assertEquals(44.1234, fastSnap.lastMapLat, 1e-5)
        assertEquals(10.9876, fastSnap.lastMapLon, 1e-5)
        assertEquals(14.5f, fastSnap.lastMapZoom, 1e-4f)
        assertEquals("VIDEO", store2.readActiveTab())

        val restoredVideo = store2.readVideoSession()
        assertNotNull(restoredVideo)
        assertEquals(77L, restoredVideo!!.trackId)
        assertEquals("esri_imagery", restoredVideo.baseSourceId)
        assertEquals("waymarked_mtb", restoredVideo.overlaySourceId)
        assertEquals(com.example.data.VideoAspectFormat.LANDSCAPE_16_9, restoredVideo.config.format)
        assertEquals(com.example.data.VideoResolution.FHD_1080, restoredVideo.config.resolution)
        assertEquals(2.5f, restoredVideo.config.mapZoomOffset, 1e-4f)
        assertEquals(com.example.data.PhotoPlacementFilter.EXIF_GPS, restoredVideo.photoFilter)
        assertEquals(1, restoredVideo.photoPins.size)
        assertEquals("Vista dalla cresta", restoredVideo.photoPins.first().noteText)
        assertEquals("/tmp/cairn_test.mp4", restoredVideo.exportFilePath)
        assertEquals("content://media/external/video/media/99", restoredVideo.exportGalleryUri)
    }

    @Test
    fun `overview zoom is scale invariant across preview 720p 1080p and tracks route extent`() {
        // Build 3 loops of very different geographic extents around Tuscany
        fun makeLoop(dLat: Double, dLon: Double): List<TrackPointEntity> = (0..120).map { i ->
            val theta = (i.toDouble() / 120.0) * 2.0 * Math.PI
            TrackPointEntity(
                trackId = 10L,
                segmentIndex = 0,
                lat = 43.82 + dLat * kotlin.math.cos(theta),
                lon = 10.95 + dLon * kotlin.math.sin(theta),
                ele = 180.0 + 100.0 * kotlin.math.sin(theta),
                timeMs = 1_700_000_000_000L + i * 30_000L,
                speedMs = 4.0f,
                accuracyM = 4.0f
            )
        }
        val shortHike = makeLoop(0.008, 0.011)   // ~2.5 km
        val medLoop = makeLoop(0.027, 0.038)     // ~23 km Montalbano-like loop from screenshot
        val longTour = makeLoop(0.18, 0.25)      // ~110 km extended tour

        val ovShort = com.example.video.ReliveFrameRenderer.computeOverviewFitZoom(
            GeoUtils.computeBoundingBox(shortHike)!!, shortHike, 1920, 1080, 1f, 24f, 0.545f
        )
        val ovMed1080 = com.example.video.ReliveFrameRenderer.computeOverviewFitZoom(
            GeoUtils.computeBoundingBox(medLoop)!!, medLoop, 1920, 1080, 1f, 24f, 0.545f
        )
        val ovMed720 = com.example.video.ReliveFrameRenderer.computeOverviewFitZoom(
            GeoUtils.computeBoundingBox(medLoop)!!, medLoop, 1280, 720, 720f / 1080f, 24f, 0.545f
        )
        val ovMedPreview = com.example.video.ReliveFrameRenderer.computeOverviewFitZoom(
            GeoUtils.computeBoundingBox(medLoop)!!, medLoop, 1000, 562, 562f / 1080f, 24f, 0.545f
        )
        val ovLong = com.example.video.ReliveFrameRenderer.computeOverviewFitZoom(
            GeoUtils.computeBoundingBox(longTour)!!, longTour, 1920, 1080, 1f, 24f, 0.545f
        )

        // Track extent strictly drives overview zoom
        assertTrue("Short hike ($ovShort) must zoom closer than 23km loop ($ovMed1080)", ovShort > ovMed1080 + 1.0f)
        assertTrue("23km loop ($ovMed1080) must zoom closer than 110km tour ($ovLong)", ovMed1080 > ovLong + 1.5f)

        // Scale invariance: Preview, 720p, and 1080p must compute the EXACT same framing zoom
        assertEquals("720p overview zoom must match 1080p", ovMed1080, ovMed720, 0.03f)
        assertEquals("Preview overview zoom must match 1080p", ovMed1080, ovMedPreview, 0.04f)

        // Verify the 23km loop actually fills the preview frame (NOT a tiny ~24% speck!)
        val medBbox = GeoUtils.computeBoundingBox(medLoop)!!
        val (cWx, cWy) = GeoUtils.latLonToWorldNormalized((medBbox.minLat + medBbox.maxLat) / 2.0, (medBbox.minLon + medBbox.maxLon) / 2.0)
        val scalePrev = 562f / 1080f
        val pivotX = 500f
        val pivotY = 562f * 0.545f
        val persp = com.example.maps.Map3DCamera.buildPerspectiveMatrix(
            pivotX, pivotY, 0f, 24f, 1000f, 562f, 1f + 0.14f * (24f / 46f), 1.24f
        )
        val mv = FloatArray(9).also { persp.getValues(it) }
        val worldPx = (256.0 * Math.pow(2.0, ovMedPreview.toDouble()) * scalePrev).toFloat()
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (pt in medLoop) {
            val (wx, wy) = GeoUtils.latLonToWorldNormalized(pt.lat, pt.lon)
            val hp = com.example.maps.Map3DCamera.projectHomogeneous(
                mv,
                pivotX + ((wx - cWx) * worldPx).toFloat(),
                pivotY + ((wy - cWy) * worldPx).toFloat()
            )
            assertTrue(hp.isInFront)
            val sy = hp.y / hp.w
            if (sy < minY) minY = sy
            if (sy > maxY) maxY = sy
        }
        val heightFrac = (maxY - minY) / 562f
        assertTrue("23km loop in 16:9 preview should fill >= 55% of frame height, got $heightFrac", heightFrac >= 0.55f)
        assertTrue("23km loop top ($minY) must clear top stats ribbon", minY >= 150f * scalePrev)
    }

    @Test
    fun `backup v2 round-trip restores custom maps orientation nav flags and video session after clean wipe`() = runBlocking {
        val db1 = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.SentieroDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val db2 = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.SentieroDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = com.example.data.PreferencesStore(context)
        val backupFile = java.io.File(context.cacheDir, "cairn_v2_test_backup.json")
        try {
            // Seed custom map source with ?apikey= template (e.g. optional Thunderforest-style map)
            val customSrc = com.example.data.MapSourceEntity(
                id = "custom_tf_outdoors",
                name = "Thunderforest Custom",
                type = com.example.data.SourceType.XYZ.name,
                urlTemplate = "https://tile.thunderforest.com/outdoors/{z}/{x}/{y}.png?apikey=DEMO_KEY",
                attribution = "Thunderforest",
                isPreset = false
            )
            db1.mapSourceDao().upsert(customSrc)

            val trackPts = buildSegment(44.10, 10.90, 44.12, 10.92, 12)
            val startedMs = 1_735_000_000_000L
            val origTrackId = db1.trackDao().insertTrack(
                com.example.data.TrackEntity(
                    title = "Anello Backup",
                    activityProfile = ActivityProfile.BIKE.displayName,
                    startedAtMs = startedMs,
                    endedAtMs = startedMs + 60_000L,
                    durationMs = 60_000L,
                    distanceMeters = 2_800.0,
                    elevationGainM = 120.0,
                    elevationLossM = 120.0,
                    maxAltitudeM = 620.0,
                    maxSpeedKmh = 28.0,
                    pointCount = trackPts.size,
                    segmentCount = 1,
                    gpxFilePath = ""
                )
            )
            db1.trackDao().insertPoints(trackPts.map { it.copy(trackId = origTrackId) })
            db1.viewpointDao().insert(
                com.example.data.ViewpointEntity(
                    name = "Passo Test",
                    note = "Ottima vista",
                    category = com.example.data.ViewpointCategory.PANORAMA.name,
                    lat = 44.11,
                    lon = 10.91,
                    ele = 620.0,
                    createdAtMs = startedMs + 10_000L
                )
            )

            // Save user map choices, orientation, nav flags, camera, and active video session
            prefs.restorePreferences(
                com.example.data.UserMapPreferences(
                    baseSourceId = customSrc.id,
                    overlaySourceId = "waymarked_hiking",
                    overlayOpacity = 0.65f,
                    activityProfile = ActivityProfile.BIKE,
                    hasSavedCamera = true,
                    lastMapLat = 44.1123,
                    lastMapLon = 10.9145,
                    lastMapZoom = 13.5f,
                    recordCameraMode = com.example.data.CameraOrientationMode.POV,
                    mapOrientationMode = com.example.data.MapOrientationMode.POV_3D,
                    navAvoidRoads = false,
                    navVoiceEnabled = false
                )
            )
            val savedCfg = com.example.data.VideoExportConfig(
                format = com.example.data.VideoAspectFormat.LANDSCAPE_16_9,
                resolution = com.example.data.VideoResolution.FHD_1080,
                durationSeconds = 32,
                baseDurationSeconds = 32,
                bitrateMbps = 6,
                bitrateKbps = 6_000,
                mapZoomOffset = 2.0f,
                cameraMode = com.example.data.CameraOrientationMode.POV
            )
            prefs.saveVideoSession(
                com.example.data.SavedVideoSession(
                    trackId = origTrackId,
                    baseSourceId = "esri_imagery",
                    overlaySourceId = customSrc.id,
                    config = savedCfg,
                    photoPins = listOf(
                        com.example.data.PhotoPinItem(
                            id = "bp1",
                            uriString = "content://media/external/images/media/7",
                            fileName = "cima.jpg",
                            progress = 0.6f,
                            noteText = "Vetta"
                        )
                    ),
                    photoFilter = com.example.data.PhotoPlacementFilter.EXIF_GPS,
                    photoAddMode = com.example.data.PhotoAddMode.AUTO_EXIF,
                    exportFilePath = "/tmp/old_install.mp4",
                    exportGalleryUri = "content://media/old/video"
                )
            )

            // Export v2 backup JSON
            val exportUri = android.net.Uri.fromFile(backupFile)
            val exportRes = com.example.data.BackupManager.exportToUri(context, db1, prefs, exportUri)
            assertTrue("Backup export failed: ${exportRes.exceptionOrNull()}", exportRes.isSuccess)
            val rawJson = org.json.JSONObject(backupFile.readText(Charsets.UTF_8))
            assertEquals(2, rawJson.getInt("formatVersion"))

            // Simulate uninstall + reinstall (reset prefs + clear video session + fresh empty DB db2)
            prefs.restorePreferences(com.example.data.UserMapPreferences())
            prefs.clearVideoSession()
            // Insert a dummy track in db2 so the restored track gets a DIFFERENT Room ID
            db2.trackDao().insertTrack(
                com.example.data.TrackEntity(
                    title = "Traccia Preesistente",
                    activityProfile = ActivityProfile.HIKE.displayName,
                    startedAtMs = 1_600_000_000_000L,
                    endedAtMs = 1_600_000_010_000L,
                    durationMs = 10_000L,
                    distanceMeters = 500.0,
                    elevationGainM = 20.0,
                    elevationLossM = 10.0,
                    maxAltitudeM = 300.0,
                    maxSpeedKmh = 5.0,
                    pointCount = 2,
                    segmentCount = 1,
                    gpxFilePath = ""
                )
            )

            val restoreRes = com.example.data.BackupManager.restoreFromFileUri(
                context = context,
                db = db2,
                prefsStore = prefs,
                sourceUri = exportUri,
                restoreSettings = true
            )
            assertTrue("Backup restore failed: ${restoreRes.exceptionOrNull()}", restoreRes.isSuccess)
            val summary = restoreRes.getOrThrow()
            assertEquals(1, summary.restoredMapSources)
            assertEquals(1, summary.restoredTracks)
            assertEquals(1, summary.restoredViewpoints)
            assertTrue(summary.restoredSettings)

            // Verify custom map source restored with ?apikey= intact
            val restoredSrc = db2.mapSourceDao().getAll().find { it.id == customSrc.id }
            assertNotNull(restoredSrc)
            assertTrue(restoredSrc!!.urlTemplate.contains("?apikey=DEMO_KEY"))

            // Verify map preferences, orientation mode, and nav flags restored
            val restoredPrefs = prefs.readFastPrefsSnapshot()
            assertEquals(customSrc.id, restoredPrefs.baseSourceId)
            assertEquals("waymarked_hiking", restoredPrefs.overlaySourceId)
            assertEquals(0.65f, restoredPrefs.overlayOpacity, 1e-4f)
            assertEquals(com.example.data.MapOrientationMode.POV_3D, restoredPrefs.mapOrientationMode)
            assertFalse(restoredPrefs.navAvoidRoads)
            assertFalse(restoredPrefs.navVoiceEnabled)
            assertTrue(restoredPrefs.hasSavedCamera)
            assertEquals(44.1123, restoredPrefs.lastMapLat, 1e-5)
            assertEquals(10.9145, restoredPrefs.lastMapLon, 1e-5)
            assertEquals(13.5f, restoredPrefs.lastMapZoom, 1e-4f)

            // Verify activeVideoSession re-linked to the NEW track ID in db2
            val newTrack = db2.trackDao().getCompletedTracks().first { it.title == "Anello Backup" }
            assertTrue("Expected restored track to receive a different Room ID", newTrack.id != origTrackId)
            val restoredVideo = prefs.readVideoSession()
            assertNotNull(restoredVideo)
            assertEquals(newTrack.id, restoredVideo!!.trackId)
            assertEquals("esri_imagery", restoredVideo.baseSourceId)
            assertEquals(customSrc.id, restoredVideo.overlaySourceId)
            assertEquals(com.example.data.VideoAspectFormat.LANDSCAPE_16_9, restoredVideo.config.format)
            assertEquals(com.example.data.VideoResolution.FHD_1080, restoredVideo.config.resolution)
            assertEquals(2.0f, restoredVideo.config.mapZoomOffset, 1e-4f)
            assertEquals(com.example.data.PhotoPlacementFilter.EXIF_GPS, restoredVideo.photoFilter)
            assertEquals(1, restoredVideo.photoPins.size)
            assertEquals("Vetta", restoredVideo.photoPins.first().noteText)
            assertEquals(null, restoredVideo.exportFilePath)
            assertEquals(null, restoredVideo.exportGalleryUri)
        } finally {
            backupFile.delete()
            db1.close()
            db2.close()
        }
    }

    @Test
    fun `sweeping multi-segment curve registers as a single right turn without duplicates`() {
        // Straight North 120 m, then sweeping 90° curve (radius ~45 m, 9 segments of 10°), then straight East 120 m
        val pts = ArrayList<TrackPointEntity>()
        val startLat = 43.9300
        val startLon = 10.9100
        val mPerDegLat = 111_132.92
        val mPerDegLon = 111_319.49 * kotlin.math.cos(Math.toRadians(startLat))
        var t = 1_700_000_000_000L

        fun addLocal(xM: Double, yM: Double) {
            pts.add(
                TrackPointEntity(
                    trackId = 1L,
                    segmentIndex = 0,
                    lat = startLat + yM / mPerDegLat,
                    lon = startLon + xM / mPerDegLon,
                    ele = 100.0,
                    timeMs = t,
                    speedMs = 4.5f,
                    accuracyM = 4f
                )
            )
            t += 2_000L
        }

        for (y in 0..120 step 10) addLocal(0.0, y.toDouble())
        val r = 45.0
        for (deg in 10..90 step 10) {
            val rad = Math.toRadians(deg.toDouble())
            addLocal(r * (1.0 - kotlin.math.cos(rad)), 120.0 + r * kotlin.math.sin(rad))
        }
        for (x in 55..170 step 10) addLocal(x.toDouble(), 120.0 + r)

        val route = GpxTurnExtractor.buildFollowRoute("Sweeping Curve", ActivityProfile.BIKE, pts)
        assertNotNull(route)
        val turns = route!!.steps.filter { it.type != NavManeuverType.START && it.type != NavManeuverType.ARRIVE }
        assertEquals("Sweeping 90° curve should emit exactly 1 turn, got $turns", 1, turns.size)
        assertEquals(NavManeuverType.RIGHT, turns.first().type)
    }

    @Test
    fun `tight canceling wiggle produces zero bogus turn prompts`() {
        val startLat = 43.9300
        val startLon = 10.9100
        val mPerDegLat = 111_132.92
        val mPerDegLon = 111_319.49 * kotlin.math.cos(Math.toRadians(startLat))
        val coords = listOf(
            0.0 to 0.0, 0.0 to 30.0, 0.0 to 60.0,
            4.0 to 70.0, 0.0 to 80.0, // brief 10m sideways wiggle (+22° then -22°)
            0.0 to 110.0, 0.0 to 140.0, 0.0 to 170.0
        )
        val pts = coords.mapIndexed { i, (x, y) ->
            TrackPointEntity(
                trackId = 1L,
                segmentIndex = 0,
                lat = startLat + y / mPerDegLat,
                lon = startLon + x / mPerDegLon,
                ele = 100.0,
                timeMs = 1_700_000_000_000L + i * 3_000L,
                speedMs = 4.5f,
                accuracyM = 4f
            )
        }
        val route = GpxTurnExtractor.buildFollowRoute("Wiggle", ActivityProfile.BIKE, pts)
        assertNotNull(route)
        val turns = route!!.steps.filter { it.type != NavManeuverType.START && it.type != NavManeuverType.ARRIVE }
        assertTrue("Canceling wiggle should produce zero turns, got $turns", turns.isEmpty())
    }

    @Test
    fun `off-route hysteresis prevents boundary oscillation and clears cleanly on return`() {
        val line = buildSegment(43.9300, 10.9100, 43.9390, 10.9100, 40)
        NavigationController.startFollowTrack(context, "Hysteresis", ActivityProfile.BIKE, line, voiceEnabled = false)

        val baseLat = line[5].lat
        val baseLon = line[5].lon
        val mPerDegLon = 111_319.49 * kotlin.math.cos(Math.toRadians(baseLat))
        // BIKE at accuracy=6m: posTol=38m, offRouteThreshold=66.5m
        // 3 reliable fixes at ~90 m East -> enter off-route
        val farLon = baseLon + 90.0 / mPerDegLon
        repeat(3) {
            NavigationController.onLocationUpdate(baseLat, farLon, accuracyM = 6f)
        }
        assertTrue(NavigationController.state.value.isOffRoute)

        // Single fix at ~52 m East (~0.78x threshold, inside 1.0x but outside 0.65x) -> MUST stay off-route (hysteresis!)
        val edgeLon = baseLon + 52.0 / mPerDegLon
        NavigationController.onLocationUpdate(baseLat, edgeLon, accuracyM = 6f)
        assertTrue("Single borderline fix should stay off-route due to hysteresis", NavigationController.state.value.isOffRoute)

        // Second consecutive reliable fix inside threshold -> exits off-route cleanly
        NavigationController.onLocationUpdate(baseLat, edgeLon, accuracyM = 6f)
        assertFalse("Two consecutive reliable fixes inside threshold should clear off-route", NavigationController.state.value.isOffRoute)

        // Trigger off-route again, then jump straight onto route (<= 0.65x) -> immediate recovery
        repeat(3) {
            NavigationController.onLocationUpdate(baseLat, farLon, accuracyM = 6f)
        }
        assertTrue(NavigationController.state.value.isOffRoute)
        NavigationController.onLocationUpdate(baseLat, baseLon + 10.0 / mPerDegLon, accuracyM = 6f)
        assertFalse("Returning firmly onto track must clear off-route immediately", NavigationController.state.value.isOffRoute)
    }

    @Test
    fun `speed-adaptive voice alert timing scales with speed and respects profile clamps`() {
        val slowNow = NavigationController.immediateThreshold(ActivityProfile.BIKE, speedMs = 1.8f)
        val fastNow = NavigationController.immediateThreshold(ActivityProfile.BIKE, speedMs = 10.0f)
        assertTrue("Faster bike speed should give earlier immediate alert ($fastNow > $slowNow)", fastNow > slowNow)

        val slowPre = NavigationController.preAlertThreshold(ActivityProfile.BIKE, speedMs = 1.8f)
        val fastPre = NavigationController.preAlertThreshold(ActivityProfile.BIKE, speedMs = 10.0f)
        assertTrue("Faster bike speed should give earlier pre-alert ($fastPre > $slowPre)", fastPre > slowPre)
        assertTrue("Pre-alert stays within BIKE clamp [110..280], was $fastPre", fastPre in 110.0..280.0)
        assertTrue("Slow pre-alert respects minimum floor >= 110m, was $slowPre", slowPre >= 110.0)
    }

    @Test
    fun `chained voice engine formats rapid consecutive turns with then connector`() {
        val engine = com.example.nav.NavigationVoiceEngine(context)
        try {
            val s1 = NavStep(NavManeuverType.RIGHT, 25.0, 1, 2)
            val s2 = NavStep(NavManeuverType.LEFT, 100.0, 2, 5)
            val chained = engine.formatChainedActionText(s1, s2)
            assertTrue("Chained text should contain both directions, got '$chained'", chained.contains("right", ignoreCase = true) || chained.contains("destra", ignoreCase = true))
            assertTrue("Chained text should contain second turn, got '$chained'", chained.contains("left", ignoreCase = true) || chained.contains("sinistra", ignoreCase = true))
            assertTrue("Chained text should contain then/poi connector, got '$chained'", chained.contains("then", ignoreCase = true) || chained.contains("poi", ignoreCase = true))

            val arriveNext = NavStep(NavManeuverType.ARRIVE, 0.0, 2, 2)
            assertEquals(engine.formatActionText(s1), engine.formatChainedActionText(s1, arriveNext))
        } finally {
            engine.shutdown()
        }
    }

    @Test
    fun `osmand elevation analyzer suppresses flat gps jitter and rejects vertical spikes`() {
        val mPerDegLat = 111_132.92
        val startLat = 43.9300
        val startLon = 10.9100

        // 1. Flat 600 m walk with oscillating ±5 m GPS altitude noise -> gain/loss must stay near 0
        val noisyFlat = (0..60).map { i ->
            TrackPointEntity(
                trackId = 1L,
                segmentIndex = 0,
                lat = startLat + (i * 10.0) / mPerDegLat,
                lon = startLon,
                ele = 200.0 + (if (i % 2 == 0) -5.0 else 5.0),
                timeMs = 1_700_000_000_000L + i * 5_000L,
                speedMs = 1.5f,
                accuracyM = 6f
            )
        }
        val flatStats = GeoUtils.computeStats(noisyFlat)
        assertTrue(
            "Flat noisy walk should not inflate elevation gain (${flatStats.elevationGainM} m)",
            flatStats.elevationGainM < 5.0
        )
        assertTrue(
            "Flat noisy walk should not inflate elevation loss (${flatStats.elevationLossM} m)",
            flatStats.elevationLossM < 5.0
        )

        // 2. Steady 120 m climb (200 m -> 320 m over 1.2 km) with an impossible +180 m single-point spike
        val climbWithSpike = (0..60).map { i ->
            val baseEle = 200.0 + i * 2.0
            val ele = if (i == 30) baseEle + 180.0 else baseEle
            TrackPointEntity(
                trackId = 1L,
                segmentIndex = 0,
                lat = startLat + (i * 20.0) / mPerDegLat,
                lon = startLon,
                ele = ele,
                timeMs = 1_700_000_000_000L + i * 8_000L,
                speedMs = 2.0f,
                accuracyM = 5f
            )
        }
        val climbStats = GeoUtils.computeStats(climbWithSpike)
        assertTrue(
            "Steady 120 m climb with spike should stay near ~120 m (got ${climbStats.elevationGainM} m)",
            climbStats.elevationGainM in 105.0..135.0
        )
        assertTrue(
            "Pure climb with rejected spike should have minimal loss (got ${climbStats.elevationLossM} m)",
            climbStats.elevationLossM < 15.0
        )
    }

    @Test
    fun `osmand turn now threshold scales down to 12m positioning tolerance at slow climbing speed`() {
        val slowClimb = NavigationController.immediateThreshold(ActivityProfile.BIKE, speedMs = 1.5f)
        val cruising = NavigationController.immediateThreshold(ActivityProfile.BIKE, speedMs = 4.8f)
        val fastDescent = NavigationController.immediateThreshold(ActivityProfile.BIKE, speedMs = 11.0f)
        assertEquals(12.0, slowClimb, 0.5)
        assertTrue("Cruising ($cruising) should exceed slow climb ($slowClimb)", cruising > slowClimb)
        assertTrue("Fast descent ($fastDescent) should exceed cruising ($cruising)", fastDescent > cruising)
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

    @Test
    fun interpolateAlongTrack_usesDistanceNotIndexOnUnevenDensity() {
        val mPerDegLat = 111_132.0
        val pts = mutableListOf<TrackPointEntity>()
        // 11 dense points spanning first 100 m north
        for (i in 0..10) {
            pts.add(
                TrackPointEntity(
                    trackId = 1L, segmentIndex = 0,
                    lat = 45.0 + (i * 10.0) / mPerDegLat, lon = 9.0,
                    ele = 100.0 + i * 2.0, timeMs = 1_700_000_000_000L + i * 1_000L,
                    speedMs = 2f, accuracyM = 4f
                )
            )
        }
        // Single sparse segment spanning the remaining 900 m north (total = 1000 m)
        pts.add(
            TrackPointEntity(
                trackId = 1L, segmentIndex = 0,
                lat = 45.0 + 1000.0 / mPerDegLat, lon = 9.0,
                ele = 300.0, timeMs = 1_700_000_100_000L,
                speedMs = 8f, accuracyM = 4f
            )
        )
        val cum = GeoUtils.cumulativeDistances(pts)
        val mid = ReliveFrameRenderer.interpolateAlongTrack(pts, cum, 0.5f)
        assertTrue("Expected ~500m traveled, got ${mid.distanceTraveled}", kotlin.math.abs(mid.distanceTraveled - 500.0) < 2.0)
        assertEquals(10, mid.segmentIndex)
        assertTrue("Expected ele ~200m (400m into 120->300 climb), got ${mid.ele}", mid.ele in 198.0..202.0)
    }

    @Test
    fun interpolateAlongTrack_recoversBearingAcrossDuplicatePlateau() {
        val mPerDegLat = 111_132.0
        val pts = listOf(
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 45.0, lon = 9.0, ele = 100.0, timeMs = 1000L, speedMs = 3f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 45.0 + 100.0 / mPerDegLat, lon = 9.0, ele = 110.0, timeMs = 2000L, speedMs = 0f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 45.0 + 100.0 / mPerDegLat, lon = 9.0, ele = 110.0, timeMs = 3000L, speedMs = 0f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 45.0 + 100.0 / mPerDegLat, lon = 9.0, ele = 110.0, timeMs = 4000L, speedMs = 0f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 45.0 + 200.0 / mPerDegLat, lon = 9.0, ele = 120.0, timeMs = 5000L, speedMs = 3f, accuracyM = 4f)
        )
        val cum = GeoUtils.cumulativeDistances(pts)
        val atPlateau = ReliveFrameRenderer.interpolateAlongTrack(pts, cum, 0.5f)
        val diffFromNorth = GeoUtils.angleDiffDegrees(atPlateau.bearingDeg, 0f)
        assertTrue("Expected bearing recovered near North (0°), got ${atPlateau.bearingDeg}", diffFromNorth < 2.0f)
    }

    @Test
    fun interpolateAlongTrack_doesNotBlendAcrossSegmentBreak() {
        val mPerDegLat = 111_132.0
        val pts = listOf(
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 45.0, lon = 9.0, ele = 100.0, timeMs = 1000L, speedMs = 3f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 0, lat = 45.0 + 100.0 / mPerDegLat, lon = 9.0, ele = 100.0, timeMs = 2000L, speedMs = 3f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 1, lat = 45.2, lon = 9.2, ele = 200.0, timeMs = 10_000L, speedMs = 3f, accuracyM = 4f),
            TrackPointEntity(trackId = 1L, segmentIndex = 1, lat = 45.2 + 100.0 / mPerDegLat, lon = 9.2, ele = 200.0, timeMs = 11_000L, speedMs = 3f, accuracyM = 4f)
        )
        val cum = GeoUtils.cumulativeDistances(pts)
        val atBreak = ReliveFrameRenderer.interpolateAlongTrack(pts, cum, 0.5f)
        assertTrue("Must stay snapped to segment 0 end or segment 1 start, got lat=${atBreak.lat}", atBreak.lat < 45.01 || atBreak.lat > 45.19)
    }

    @Test
    fun geoUtils_antimeridianShortestDeltaAndNormalize() {
        assertEquals(2.0, GeoUtils.shortestLngDelta(179.0, -179.0), 1e-6)
        assertEquals(-2.0, GeoUtils.shortestLngDelta(-179.0, 179.0), 1e-6)
        assertEquals(-179.0, GeoUtils.normalizeLng(181.0), 1e-6)
        assertEquals(179.0, GeoUtils.normalizeLng(-181.0), 1e-6)
    }

    @Test
    fun geoUtils_bucketElevationProfilePreservesSharpPeak() {
        val mPerDegLat = 111_132.0
        val pts = (0 until 200).map { i ->
            TrackPointEntity(
                trackId = 1L,
                segmentIndex = 0,
                lat = 45.0 + (i * 10.0) / mPerDegLat,
                lon = 9.0,
                ele = if (i == 97) 500.0 else 100.0,
                timeMs = 1_700_000_000_000L + i * 1_000L,
                speedMs = 3f,
                accuracyM = 4f
            )
        }
        val cum = GeoUtils.cumulativeDistances(pts)
        val bucketed = GeoUtils.bucketElevationProfile(pts, cum, maxBuckets = 10)
        assertTrue("Downsampled profile should stay compact (${bucketed.size})", bucketed.size <= 22)
        assertTrue("Sharp 500m peak must be preserved", bucketed.any { it.ele == 500.0 })
    }
}
