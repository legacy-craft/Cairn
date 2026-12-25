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

        // Profile-tuned geometry windows (meters)
        val lookM = when (profile) {
            ActivityProfile.HIKE, ActivityProfile.CUSTOM -> 20.0
            ActivityProfile.BIKE -> 25.0
            ActivityProfile.MOTO, ActivityProfile.DRIVE -> 36.0
        }
        // BRouter VoiceHintProcessor catching range: nearby bends within this span sum their signed angles
        val catchingRangeM = when (profile) {
            ActivityProfile.HIKE, ActivityProfile.CUSTOM -> 14.0
            ActivityProfile.BIKE -> 18.0
            ActivityProfile.MOTO, ActivityProfile.DRIVE -> 28.0
        }
        val minSpacingM = lookM * 1.15
        val distinctPairMinGapM = when (profile) {
            ActivityProfile.HIKE, ActivityProfile.CUSTOM, ActivityProfile.BIKE -> 24.0
            ActivityProfile.MOTO, ActivityProfile.DRIVE -> 35.0
        }

        // Collect local peak candidates using a slightly shorter arm inside sweeping curves so
        // adjacent sub-bends can accumulate inside catchingRangeM rather than smearing into one reading.
        data class TurnCandidate(val index: Int, val signedDelta: Float)

        fun classifyTurn(signedDelta: Float): NavManeuverType? {
            val absD = abs(signedDelta)
            return when {
                absD >= 159f -> NavManeuverType.UTURN
                absD >= 110f -> if (signedDelta < 0) NavManeuverType.SHARP_LEFT else NavManeuverType.SHARP_RIGHT
                absD >= 45f -> if (signedDelta < 0) NavManeuverType.LEFT else NavManeuverType.RIGHT
                absD >= 21f -> if (signedDelta < 0) NavManeuverType.SLIGHT_LEFT else NavManeuverType.SLIGHT_RIGHT
                else -> null
            }
        }

        fun chordDeltaAt(idx: Int, armM: Double): Float {
            val curDist = cumDist[idx]
            var backIdx = idx
            while (backIdx > 0 && curDist - cumDist[backIdx] < armM) backIdx--
            var fwdIdx = idx
            while (fwdIdx < points.lastIndex && cumDist[fwdIdx] - curDist < armM) fwdIdx++
            val inBrg = GeoUtils.bearingDegrees(points[backIdx].lat, points[backIdx].lon, points[idx].lat, points[idx].lon)
            val outBrg = GeoUtils.bearingDegrees(points[idx].lat, points[idx].lon, points[fwdIdx].lat, points[fwdIdx].lon)
            return GeoUtils.signedAngleDiffDegrees(inBrg, outBrg)
        }

        // Pass 1: Local turn candidates over lookM (sharp corners & crisp forks)
        val localArmM = lookM
        val rawDeltas = FloatArray(points.size)
        for (i in 1 until points.lastIndex) {
            val curDist = cumDist[i]
            if (curDist < localArmM * 0.6 || totalDistM - curDist < localArmM * 0.6) continue
            rawDeltas[i] = chordDeltaAt(i, localArmM)
        }

        // Pass 2: Catch strict-left local extrema >= 14° (strict '>' avoids double-firing on flat plateaus)
        val candidates = ArrayList<TurnCandidate>()
        for (i in 1 until points.lastIndex) {
            val d = rawDeltas[i]
            val absD = abs(d)
            if (absD < 14f) continue
            val isLocalPeak = absD > abs(rawDeltas[i - 1]) && absD >= abs(rawDeltas[i + 1])
            if (isLocalPeak) {
                candidates.add(TurnCandidate(i, d))
            }
        }

        // Computes the net non-overlapping bearing change across [startIdx..endIdx] using outer lookM arms.
        // Unlike summing overlapping wide chords, this gives the exact physical turn angle:
        // two 45° kinks forming a 90° corner measure 90°; an S-chicane (+25° then -25°) cancels near 0°.
        fun netSpanDelta(startIdx: Int, endIdx: Int, armM: Double): Float {
            var backIdx = startIdx
            val sDist = cumDist[startIdx]
            while (backIdx > 0 && sDist - cumDist[backIdx] < armM) backIdx--
            var fwdIdx = endIdx
            val eDist = cumDist[endIdx]
            while (fwdIdx < points.lastIndex && cumDist[fwdIdx] - eDist < armM) fwdIdx++
            val inBrg = GeoUtils.bearingDegrees(points[backIdx].lat, points[backIdx].lon, points[startIdx].lat, points[startIdx].lon)
            val outBrg = GeoUtils.bearingDegrees(points[endIdx].lat, points[endIdx].lon, points[fwdIdx].lat, points[fwdIdx].lon)
            return GeoUtils.signedAngleDiffDegrees(inBrg, outBrg)
        }

        // Pass 3: BRouter catching-range merge using exact net-span delta (eliminates canceling chicanes
        // and merges adjacent sub-bends into one crisp turn without double-counting angle).
        val merged = ArrayList<TurnCandidate>()
        var clusterStart = -1
        var clusterEnd = -1
        var clusterPeakIdx = -1
        var clusterPeakAbs = 0f

        fun flushCluster() {
            if (clusterStart == -1) return
            val netDelta = netSpanDelta(clusterStart, clusterEnd, lookM)
            if (abs(netDelta) >= 21f) {
                merged.add(TurnCandidate(clusterPeakIdx, netDelta))
            }
            clusterStart = -1
            clusterEnd = -1
            clusterPeakIdx = -1
            clusterPeakAbs = 0f
        }

        for (cand in candidates) {
            if (clusterStart == -1) {
                clusterStart = cand.index
                clusterEnd = cand.index
                clusterPeakIdx = cand.index
                clusterPeakAbs = abs(cand.signedDelta)
            } else if (cumDist[cand.index] - cumDist[clusterEnd] <= catchingRangeM) {
                clusterEnd = cand.index
                if (abs(cand.signedDelta) >= clusterPeakAbs) {
                    clusterPeakIdx = cand.index
                    clusterPeakAbs = abs(cand.signedDelta)
                }
            } else {
                flushCluster()
                clusterStart = cand.index
                clusterEnd = cand.index
                clusterPeakIdx = cand.index
                clusterPeakAbs = abs(cand.signedDelta)
            }
        }
        flushCluster()

        // Pass 4: Sweeping multi-segment curve check — catch gradual turns (>= 45° over ~2.2x lookM)
        // where no individual vertex spike crossed the threshold on its own.
        val sweepArmM = lookM * 2.2
        if (totalDistM > sweepArmM * 1.4) {
            var bestSweepIdx = -1
            var bestSweepDelta = 0f
            for (i in 1 until points.lastIndex) {
                val curDist = cumDist[i]
                if (curDist < lookM || totalDistM - curDist < lookM) continue
                val nearExisting = merged.any { abs(cumDist[it.index] - curDist) < minSpacingM }
                if (nearExisting) {
                    if (bestSweepIdx != -1 && abs(bestSweepDelta) >= 45f) {
                        merged.add(TurnCandidate(bestSweepIdx, bestSweepDelta))
                    }
                    bestSweepIdx = -1
                    bestSweepDelta = 0f
                    continue
                }
                val sweepDelta = chordDeltaAt(i, sweepArmM)
                if (abs(sweepDelta) >= 45f && abs(sweepDelta) > abs(bestSweepDelta)) {
                    bestSweepIdx = i
                    bestSweepDelta = sweepDelta
                } else if (bestSweepIdx != -1 && abs(sweepDelta) < 35f) {
                    merged.add(TurnCandidate(bestSweepIdx, bestSweepDelta))
                    bestSweepIdx = -1
                    bestSweepDelta = 0f
                }
            }
            if (bestSweepIdx != -1 && abs(bestSweepDelta) >= 45f) {
                merged.add(TurnCandidate(bestSweepIdx, bestSweepDelta))
            }
            merged.sortBy { it.index }
        }

        // Pass 5: Enforce minimum spacing outside catching range, while keeping distinct sharp pairs.
        // Also merge same-direction trailing slight shoulders (< 45°) inside a continuous sweeping arc.
        val arcContinuationGapM = lookM * 1.9
        val rawTurns = ArrayList<Pair<Int, Pair<NavManeuverType, Float>>>()
        val rawTurnSigned = ArrayList<Float>()
        for (cand in merged) {
            val turnType = classifyTurn(cand.signedDelta) ?: continue
            val absD = abs(cand.signedDelta)
            val prev = rawTurns.lastOrNull()
            val prevSigned = rawTurnSigned.lastOrNull() ?: 0f
            val gap = if (prev != null) cumDist[cand.index] - cumDist[prev.first] else Double.MAX_VALUE
            val sameSign = prev != null && ((prevSigned >= 0f && cand.signedDelta >= 0f) || (prevSigned < 0f && cand.signedDelta < 0f))
            val isTrailingArcShoulder = prev != null &&
                sameSign &&
                gap <= arcContinuationGapM &&
                (absD < 45f || prev.second.second < 45f)
            val keepBoth = prev != null &&
                !isTrailingArcShoulder &&
                gap >= distinctPairMinGapM &&
                absD >= 42f &&
                prev.second.second >= 42f
            if (prev != null && (gap < minSpacingM || isTrailingArcShoulder) && !keepBoth) {
                if (isTrailingArcShoulder) {
                    val combinedNet = netSpanDelta(prev.first, cand.index, lookM)
                    val combinedType = classifyTurn(combinedNet) ?: prev.second.first
                    val anchorIdx = if (absD > prev.second.second) cand.index else prev.first
                    rawTurns[rawTurns.lastIndex] = anchorIdx to (combinedType to abs(combinedNet))
                    rawTurnSigned[rawTurnSigned.lastIndex] = combinedNet
                } else if (absD > prev.second.second) {
                    rawTurns[rawTurns.lastIndex] = cand.index to (turnType to absD)
                    rawTurnSigned[rawTurnSigned.lastIndex] = cand.signedDelta
                }
            } else {
                rawTurns.add(cand.index to (turnType to absD))
                rawTurnSigned.add(cand.signedDelta)
            }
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
