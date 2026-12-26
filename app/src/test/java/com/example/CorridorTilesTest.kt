package com.example

import com.example.data.BoundingBox
import com.example.data.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CorridorTilesTest {

    @Test
    fun emptyOrInvalidZoomReturnsEmpty() {
        val (tilesEmpty, truncEmpty) = GeoUtils.computeCorridorTiles(emptyList(), 500.0, 12, 15)
        assertTrue(tilesEmpty.isEmpty())
        assertFalse(truncEmpty)

        val (tilesBadZoom, truncBadZoom) = GeoUtils.computeCorridorTiles(
            listOf(46.54 to 12.14),
            500.0,
            15,
            12
        )
        assertTrue(tilesBadZoom.isEmpty())
        assertFalse(truncBadZoom)
    }

    @Test
    fun diagonalCorridorUsesFarFewerTilesThanBoundingBoxAndHasNoDuplicates() {
        val start = 43.75 to 10.75
        val end = 43.88 to 10.92
        val (corridor, truncated) = GeoUtils.computeCorridorTiles(
            points = listOf(start, end),
            bufferMeters = 300.0,
            minZoom = 12,
            maxZoom = 15
        )
        assertFalse(truncated)
        assertTrue(corridor.isNotEmpty())
        // No duplicates
        assertEquals(corridor.size, corridor.toSet().size)

        // Check midpoint tile at zoom 15 is covered (proves sparse segment interpolation)
        val midLat = (start.first + end.first) / 2.0
        val midLon = (start.second + end.second) / 2.0
        val (mx, my) = GeoUtils.latLonToTileXY(midLat, midLon, 15)
        assertTrue("Expected midpoint tile at z15 to be covered", corridor.contains(Triple(15, mx, my)))

        // Much smaller than full bounding box rectangle at z12..15
        val bbox = BoundingBox(start.first, start.second, end.first, end.second)
        val rectCount = GeoUtils.estimateTileCount(bbox, 12, 15)
        assertTrue(
            "Corridor (${corridor.size}) should be much smaller than rectangle ($rectCount)",
            corridor.size < rectCount
        )
    }

    @Test
    fun capPrioritizesLowerZoomsAndReportsTruncation() {
        val route = listOf(
            43.70 to 10.70,
            43.95 to 11.05
        )
        val (tiles, truncated) = GeoUtils.computeCorridorTiles(
            points = route,
            bufferMeters = 1000.0,
            minZoom = 12,
            maxZoom = 15,
            maxTiles = 40
        )
        assertTrue(truncated)
        assertEquals(40, tiles.size)
        // Lower zoom tiles must be populated before finer zoom tiles
        assertTrue(tiles.first().first == 12)
        assertTrue(tiles.any { it.first == 12 })
    }

    @Test
    fun simulateRealisticScenariosAndPrintSavings() {
        // 1) 12 km Tuscany bike/hike loop (similar scale to user screenshot)
        val loop = listOf(
            43.7800 to 10.7600,
            43.8050 to 10.7850,
            43.8220 to 10.8100,
            43.8010 to 10.8320,
            43.7760 to 10.8050,
            43.7800 to 10.7600
        )
        val bbox = BoundingBox(
            minLat = loop.minOf { it.first },
            minLon = loop.minOf { it.second },
            maxLat = loop.maxOf { it.first },
            maxLon = loop.maxOf { it.second }
        )
        val rect1215 = GeoUtils.estimateTileCount(bbox, 12, 15)
        val (c300, t300) = GeoUtils.computeCorridorTiles(loop, 300.0, 12, 15)
        val (c500, t500) = GeoUtils.computeCorridorTiles(loop, 500.0, 12, 15)
        val (c1000, t1000) = GeoUtils.computeCorridorTiles(loop, 1000.0, 12, 15)

        assertFalse(t300)
        assertFalse(t500)
        assertFalse(t1000)
        assertTrue(c300.size <= c500.size && c500.size <= c1000.size)

        // 2) Second overlapping track sharing the first two legs
        val overlapTrack = listOf(
            43.7800 to 10.7600,
            43.8050 to 10.7850,
            43.8220 to 10.8100,
            43.8400 to 10.8200
        )
        val (cOverlap, _) = GeoUtils.computeCorridorTiles(overlapTrack, 500.0, 12, 15)
        val alreadyCached = cOverlap.count { it in c500.toSet() }
        assertTrue("Overlapping track should reuse cached tiles", alreadyCached > 0)

        // 3) 95 km diagonal moto trip vs 300 km route cap check
        val motoTrip = listOf(43.77 to 10.80, 44.49 to 11.34)
        val (cMoto, tMoto) = GeoUtils.computeCorridorTiles(motoTrip, 500.0, 12, 15)
        val motoBbox = BoundingBox(43.77, 10.80, 44.49, 11.34)
        val motoRect = GeoUtils.estimateTileCount(motoBbox, 12, 15)
        assertTrue("95 km moto corridor (${cMoto.size}) must be far smaller than rectangle ($motoRect)", cMoto.size < motoRect / 5)

        val longTrip = listOf(43.77 to 10.80, 45.80 to 13.00)
        val (cLong, tLong) = GeoUtils.computeCorridorTiles(longTrip, 500.0, 12, 16)
        val longZ12 = GeoUtils.computeCorridorTiles(longTrip, 500.0, 12, 12).first.size
        println(
            "SIM_METRICS: rect_z12_15=$rect1215 " +
                "loop_300m=${c300.size} loop_500m=${c500.size} loop_1000m=${c1000.size} " +
                "overlap_total=${cOverlap.size} overlap_reused=$alreadyCached " +
                "moto95_corridor=${cMoto.size} moto95_rect=$motoRect moto95_trunc=$tMoto " +
                "long300_z12_16=${cLong.size} long300_trunc=$tLong long300_z12_kept=${cLong.count { it.first == 12 }}/$longZ12"
        )
        assertTrue("300 km z12..16 route should hit 2500 cap safely", tLong)
        assertEquals(GeoUtils.CORRIDOR_MAX_TILES, cLong.size)
        assertEquals("All z12 overview tiles must be kept", longZ12, cLong.count { it.first == 12 })

        // 4) Per-profile Valhalla options isolation simulation
        val defaults = com.example.nav.ValhallaRoutingOptions()
        val customized = defaults.copy(bikeUseHills = 0.9f, hikeMaxDifficulty = 5, motoUseTolls = 0.0f)
        val resetBikeOnly = customized.resetProfile(com.example.data.ActivityProfile.BIKE)
        assertEquals(defaults.bikeUseHills, resetBikeOnly.bikeUseHills, 0.001f)
        assertEquals(5, resetBikeOnly.hikeMaxDifficulty)
        assertEquals(0.0f, resetBikeOnly.motoUseTolls, 0.001f)

        println(
            "SIM_METRICS: rect_z12_15=$rect1215 " +
                "loop_300m=${c300.size} loop_500m=${c500.size} loop_1000m=${c1000.size} " +
                "overlap_total=${cOverlap.size} overlap_reused=$alreadyCached " +
                "moto95_corridor=${cMoto.size} moto95_rect=$motoRect moto95_trunc=$tMoto " +
                "long300_capped=${cLong.size} long300_z12_kept=$longZ12"
        )
    }
}
