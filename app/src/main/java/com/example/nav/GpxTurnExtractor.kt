package com.example.nav

import com.example.data.ActivityProfile
import com.example.data.GeoUtils
import com.example.data.TrackPointEntity
import kotlin.math.abs

/**
 * Pure offline geometry analyzer that extracts concise, noise-filtered turn-by-turn
 * maneuvers from any saved or imported GPX track so Cairn can "Segui traccia" with voice
 * guidance and zero internet connection.
 */
object GpxTurnExtractor {

    fun buildFollowRoute(
        title: String,
        profile: ActivityProfile,
        rawPoints: List<TrackPointEntity>,
        isReversed: Boolean = false
    ): NavRoute? = buildFollowRouteFromCoords(
        title = title,
        profile = profile,
        rawPoints = rawPoints.map { NavRoutePoint(it.lat, it.lon) },
        isReversed = isReversed
    )

    fun buildFollowRouteFromCoords(
        title: String,
        profile: ActivityProfile,
        rawPoints: List<NavRoutePoint>,
        isReversed: Boolean = false
    ): NavRoute? {
        if (rawPoints.size < 2) return null

        // Light deduplication (~4 m minimum step) for fast matching & clean polyline
        val points = ArrayList<NavRoutePoint>(rawPoints.size.coerceAtMost(4000))
        points.add(NavRoutePoint(rawPoints.first().lat, rawPoints.first().lon))
        var totalDistM = 0.0
        for (i in 1 until rawPoints.size) {
            val prev = points.last()
            val cur = rawPoints[i]
            val d = GeoUtils.haversineMeters(prev.lat, prev.lon, cur.lat, cur.lon)
            if (d >= 4.0 || i == rawPoints.lastIndex) {
                points.add(NavRoutePoint(cur.lat, cur.lon))
                totalDistM += d
            }
        }
        if (points.size < 2) return null

        // Cumulative distance array
        val cumDist = DoubleArray(points.size)
        for (i in 1 until points.size) {
            cumDist[i] = cumDist[i - 1] + GeoUtils.haversineMeters(
                points[i - 1].lat, points[i - 1].lon,
                points[i].lat, points[i].lon
            )
        }
        totalDistM = cumDist.last()

        val lookM = when (profile) {
            ActivityProfile.HIKE, ActivityProfile.CUSTOM -> 22.0
            ActivityProfile.BIKE -> 28.0
            ActivityProfile.MOTO, ActivityProfile.DRIVE -> 40.0
        }
        val minSpacingM = lookM * 1.4

        val rawTurns = ArrayList<Pair<Int, Pair<NavManeuverType, Float>>>()
        var i = 1
        while (i < points.lastIndex) {
            val curDist = cumDist[i]
            if (curDist < lookM || totalDistM - curDist < lookM) {
                i++
                continue
            }
            var backIdx = i
            while (backIdx > 0 && curDist - cumDist[backIdx] < lookM) backIdx--
            var fwdIdx = i
            while (fwdIdx < points.lastIndex && cumDist[fwdIdx] - curDist < lookM) fwdIdx++

            val inBrg = GeoUtils.bearingDegrees(points[backIdx].lat, points[backIdx].lon, points[i].lat, points[i].lon)
            val outBrg = GeoUtils.bearingDegrees(points[i].lat, points[i].lon, points[fwdIdx].lat, points[fwdIdx].lon)
            var delta = outBrg - inBrg
            while (delta > 180f) delta -= 360f
            while (delta < -180f) delta += 360f
            val absD = abs(delta)

            val turnType = when {
                absD >= 152f -> NavManeuverType.UTURN
                absD >= 118f -> if (delta < 0) NavManeuverType.SHARP_LEFT else NavManeuverType.SHARP_RIGHT
                absD >= 56f -> if (delta < 0) NavManeuverType.LEFT else NavManeuverType.RIGHT
                absD >= 30f -> if (delta < 0) NavManeuverType.SLIGHT_LEFT else NavManeuverType.SLIGHT_RIGHT
                else -> null
            }

            if (turnType != null) {
                val prev = rawTurns.lastOrNull()
                if (prev != null && cumDist[i] - cumDist[prev.first] < minSpacingM) {
                    if (absD > prev.second.second) {
                        rawTurns[rawTurns.lastIndex] = i to (turnType to absD)
                    }
                } else {
                    rawTurns.add(i to (turnType to absD))
                }
            }
            i++
        }

        val steps = ArrayList<NavStep>(rawTurns.size + 2)
        steps.add(NavStep(NavManeuverType.START, 0.0, 0, rawTurns.firstOrNull()?.first ?: points.lastIndex))
        for (idx in rawTurns.indices) {
            val (ptIdx, pair) = rawTurns[idx]
            val nextPtIdx = rawTurns.getOrNull(idx + 1)?.first ?: points.lastIndex
            steps.add(
                NavStep(
                    type = pair.first,
                    distanceMeters = (cumDist[nextPtIdx] - cumDist[ptIdx]).coerceAtLeast(0.0),
                    startIndex = ptIdx,
                    endIndex = nextPtIdx
                )
            )
        }
        steps.add(NavStep(NavManeuverType.ARRIVE, 0.0, points.lastIndex, points.lastIndex))

        val avgSpeedMs = when (profile) {
            ActivityProfile.HIKE, ActivityProfile.CUSTOM -> 1.15
            ActivityProfile.BIKE -> 4.6
            ActivityProfile.MOTO -> 14.0
            ActivityProfile.DRIVE -> 16.5
        }
        val estDurSec = (totalDistM / avgSpeedMs).coerceAtLeast(60.0)

        return NavRoute(
            destLat = points.last().lat,
            destLon = points.last().lon,
            destLabel = title,
            profile = profile,
            avoidRoads = false,
            points = points,
            steps = steps,
            totalDistanceM = totalDistM,
            totalDurationSec = estDurSec,
            provider = "GPX",
            isFollowTrack = true,
            isReversed = isReversed,
            followTrackStartIndex = 0
        )
    }
}
