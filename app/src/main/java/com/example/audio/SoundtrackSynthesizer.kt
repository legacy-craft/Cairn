package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import com.example.data.VideoSoundtrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

data class EncodedAudioChunk(
    val data: ByteArray,
    val presentationTimeUs: Long,
    val flags: Int
)

data class EncodedAudioTrack(
    val format: MediaFormat,
    val chunks: List<EncodedAudioChunk>
)

/**
 * 100% procedural, warm organic soundtrack synthesizer for Cairn.
 * Replaces harsh square waves with acoustic taiko drums, warm wooden marimbas,
 * plucked ambient chords, and soft organic shakers (~0 KB APK footprint).
 */
object SoundtrackSynthesizer {

    const val SAMPLE_RATE = 44_100
    private const val AAC_BITRATE = 96_000
    private const val TWO_PI = 2.0 * PI

    fun renderPcmBlock(
        track: VideoSoundtrack,
        startSampleIndex: Long,
        sampleCount: Int,
        volume: Float,
        totalDurationSamples: Long = 0L
    ): ShortArray {
        val out = ShortArray(sampleCount)
            if (track == VideoSoundtrack.NONE || track == VideoSoundtrack.CUSTOM || volume <= 0.001f) return out

        val gain = volume.coerceIn(0f, 1.2f).toDouble()
        for (i in 0 until sampleCount) {
            val globalIdx = startSampleIndex + i
            val tSec = globalIdx.toDouble() / SAMPLE_RATE.toDouble()

            var sample = when (track) {
                VideoSoundtrack.NONE, VideoSoundtrack.CUSTOM -> 0.0
                VideoSoundtrack.CAIRN_DRUMS -> synthOrganicBeats(tSec)
                VideoSoundtrack.ALPINE_PULSE -> synthAcousticArpeggio(tSec)
                VideoSoundtrack.RIDGE_HORIZON -> synthAmbientMarimba(tSec)
            }

            if (totalDurationSamples > 0L) {
                val fadeInSamples = (SAMPLE_RATE * 0.45).toLong()
                val fadeOutSamples = (SAMPLE_RATE * 1.30).toLong()
                if (globalIdx < fadeInSamples) {
                    sample *= globalIdx.toDouble() / fadeInSamples.toDouble()
                }
                val rem = totalDurationSamples - globalIdx
                if (rem < fadeOutSamples) {
                    sample *= (rem.coerceAtLeast(0L).toDouble() / fadeOutSamples.toDouble())
                }
            }

            // Warm tube-like soft clipping instead of harsh distortion
            val limited = tanh(sample * gain * 0.88)
            out[i] = (limited * 30_000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    /**
     * 1. Tamburi Cairn: Energetic tribal percussion groove (116 BPM, E minor staccato bass).
     * Focused on punchy taiko hits, frame toms, sharp woodblocks, and crisp 16th-note shakers — no slow ambient pad.
     */
    private fun synthOrganicBeats(t: Double): Double {
        val beatDur = 60.0 / 116.0
        val stepDur = beatDur / 4.0 // 16th notes (~0.1293s)
        val curStep = (t / stepDur).toLong()

        var mix = 0.0

        val lookback = minOf(curStep, 3L).toInt()
        for (k in 0..lookback) {
            val sIdx = curStep - k
            val lt = t - sIdx * stepDur
            val step = (sIdx % 16).toInt()
            val sBar = ((sIdx / 16) % 4).toInt()

            // Driving tribal taiko kick on 1, 2&, 3, 4
            if (step == 0 || step == 6 || step == 8 || step == 12 || (sBar % 2 == 1 && step == 14)) {
                val amp = if (step == 0 || step == 8) 0.94 else if (step == 14) 0.48 else 0.70
                val env = smoothAttack(lt, 0.004) * exp(-lt * 9.5)
                val phase = TWO_PI * (50.0 * lt + (68.0 / 26.0) * (1.0 - exp(-lt * 26.0)))
                mix += amp * env * (0.86 * sin(phase) + 0.14 * sin(phase * 2.0) * exp(-lt * 18.0)) * 0.50
            }

            // Melodic tribal floor toms (E - D - C - D pattern)
            if (step == 3 || step == 4 || step == 10 || (sBar == 3 && step == 15)) {
                val amp = if (step == 4 || step == 10) 0.60 else 0.42
                val env = smoothAttack(lt, 0.004) * exp(-lt * 12.5)
                val baseFreq = when (sBar) {
                    0 -> 123.47 // B2
                    1 -> 110.00 // A2
                    2 -> 98.00  // G2
                    else -> 110.00
                }
                val phase = TWO_PI * (baseFreq * lt + (42.0 / 20.0) * (1.0 - exp(-lt * 20.0)))
                mix += amp * env * sin(phase) * 0.36
            }

            // Crisp wooden rim / clave syncopation
            if (step == 2 || step == 7 || step == 11 || step == 13) {
                val env = smoothAttack(lt, 0.0015) * exp(-lt * 38.0)
                val wood = 0.72 * sin(TWO_PI * 520.0 * lt) + 0.28 * sin(TWO_PI * 830.0 * lt) * exp(-lt * 28.0)
                mix += env * wood * if (step == 7) 0.17 else 0.11
            }

            // Short staccato low bass pluck (E2 - D2 - C2 - D2) — tight & punchy
            if (step == 0 || step == 6 || step == 8 || step == 12) {
                val bassFreq = when (sBar) {
                    0 -> 82.41
                    1 -> 73.42
                    2 -> 65.41
                    else -> 73.42
                }
                val bEnv = smoothAttack(lt, 0.006) * exp(-lt * 6.5)
                val bTone = 0.75 * sin(TWO_PI * bassFreq * lt) + 0.25 * sin(TWO_PI * bassFreq * 2.0 * lt) * exp(-lt * 9.0)
                mix += bEnv * bTone * 0.24
            }

            // Brisk double-time organic shaker
            if (step % 2 == 1 && lt < 0.085) {
                val env = smoothAttack(lt, 0.006) * exp(-lt * 44.0)
                mix += env * filteredNoise(t, 2600.0) * 0.08
            }
        }

        return mix
    }

    /**
     * 2. Impulso Alpino: Bright upbeat acoustic folk-guitar strumming + brushed backbeat snare (124 BPM, D major).
     * Vivid sunlit trail-running / gravel feel with multi-harmonic plucked strings and snare on 2 & 4.
     */
    private fun synthAcousticArpeggio(t: Double): Double {
        val beatDur = 60.0 / 124.0
        val stepDur = beatDur / 2.0 // upbeat 8th-note strums (~0.2419s)
        val totalSteps = (t / stepDur).toLong()

        var mix = 0.0

        val lookback = minOf(totalSteps, 3L).toInt()
        for (k in 0..lookback) {
            val sIdx = totalSteps - k
            val lt = t - sIdx * stepDur
            val step = (sIdx % 8).toInt()
            val sBar = ((sIdx / 8) % 4).toInt()

            // Crisp folk kick on 1 and 3
            if (step == 0 || step == 4) {
                val env = smoothAttack(lt, 0.005) * exp(-lt * 11.0)
                val phase = TWO_PI * (56.0 * lt + (40.0 / 24.0) * (1.0 - exp(-lt * 24.0)))
                mix += env * sin(phase) * 0.26
            }

            // Brushed acoustic snare backbeat strictly on 2 (step 2) and 4 (step 6)
            if (step == 2 || step == 6) {
                val sEnv = smoothAttack(lt, 0.003) * exp(-lt * 19.0)
                val body = sin(TWO_PI * 195.0 * lt) * exp(-lt * 26.0)
                val brush = filteredNoise(t, 3600.0)
                mix += sEnv * (0.28 * body + 0.72 * brush) * 0.19
            }

            // D major upbeat progression: D - A - Bm - G
            val chord = when (sBar) {
                0 -> doubleArrayOf(146.83, 220.00, 293.66, 369.99, 440.00) // D
                1 -> doubleArrayOf(110.00, 220.00, 277.18, 329.63, 440.00) // A
                2 -> doubleArrayOf(123.47, 185.00, 246.94, 293.66, 369.99) // Bm
                else -> doubleArrayOf(98.00, 196.00, 246.94, 293.66, 392.00) // G
            }

            // Syncopated guitar strum pattern: Down (0), Down (2), Up (3), Up (5), Down (6)
            val isStrum = step == 0 || step == 2 || step == 3 || step == 5 || step == 6
            if (isStrum) {
                val isUpstroke = step == 3 || step == 5
                val amp = if (step == 0) 0.115 else if (isUpstroke) 0.075 else 0.095
                for (i in chord.indices) {
                    val order = if (isUpstroke) (chord.lastIndex - i) else i
                    val ltNote = lt - order * 0.016
                    if (ltNote >= 0.0) {
                        val f = chord[i]
                        val nEnv = smoothAttack(ltNote, 0.004) * exp(-ltNote * 2.8)
                        // Bright plucked string harmonics (rich overtones decay faster than fundamental)
                        val plucked = 0.56 * sin(TWO_PI * f * ltNote) +
                            0.25 * sin(TWO_PI * f * 2.0 * ltNote) * exp(-ltNote * 3.5) +
                            0.12 * sin(TWO_PI * f * 3.0 * ltNote) * exp(-ltNote * 7.0) +
                            0.07 * sin(TWO_PI * f * 4.0 * ltNote) * exp(-ltNote * 12.0)
                        mix += nEnv * plucked * amp
                    }
                }
            }
        }

        return mix
    }

    /**
     * 3. Orizzonte: Slow, spacious drumless ambient piano & shimmer pad (72 BPM, Fmaj7 Lydian).
     * Zero kicks or snares — pure floating felt-piano arpeggios and warm swelling chords.
     */
    private fun synthAmbientMarimba(t: Double): Double {
        val beatDur = 60.0 / 72.0 // calm 72 BPM
        val stepDur = beatDur / 2.0 // gentle 8th notes (~0.4167s)
        val barDur = beatDur * 4.0
        val totalSteps = (t / stepDur).toLong()
        val barIdx = (t / barDur).toLong()
        val bar = (barIdx % 4).toInt()
        val barT = t - barIdx * barDur

        var mix = 0.0

        // Felt-piano / celesta bell arpeggio with long natural sustain across 5 steps (zero drums)
        val lookback = minOf(totalSteps, 4L).toInt()
        for (k in 0..lookback) {
            val sIdx = totalSteps - k
            val lt = t - sIdx * stepDur
            val step = (sIdx % 8).toInt()
            val sBar = ((sIdx / 8) % 4).toInt()

            if (step == 0 || step == 2 || step == 4 || step == 5 || step == 7) {
                val arp = when (sBar) {
                    0 -> doubleArrayOf(349.23, 440.00, 523.25, 659.25, 587.33, 523.25, 440.00, 659.25) // Fmaj7
                    1 -> doubleArrayOf(392.00, 493.88, 587.33, 659.25, 587.33, 493.88, 392.00, 659.25) // G6
                    2 -> doubleArrayOf(329.63, 392.00, 493.88, 587.33, 493.88, 392.00, 329.63, 587.33) // Em7
                    else -> doubleArrayOf(220.00, 329.63, 440.00, 523.25, 659.25, 523.25, 440.00, 493.88) // Am9
                }
                val f = arp[step]
                val vel = if (step == 0) 1.0 else 0.72
                val env = smoothAttack(lt, 0.025) * exp(-lt * 1.35)
                // Soft felt hammer tone + delicate octave shimmer
                val feltPiano = 0.82 * sin(TWO_PI * f * lt) +
                    0.13 * sin(TWO_PI * f * 2.0 * lt) * exp(-lt * 4.0) +
                    0.05 * sin(TWO_PI * f * 3.0 * lt) * exp(-lt * 8.0)
                mix += env * feltPiano * 0.145 * vel
            }
        }

        // Lush slow ocean-swell ambient pad (Fmaj7 - G6 - Em7 - Am9) with slow attack
        val padChords = when (bar) {
            0 -> doubleArrayOf(87.31, 174.61, 220.00, 261.63)  // Fmaj7
            1 -> doubleArrayOf(98.00, 196.00, 246.94, 329.63)  // G6
            2 -> doubleArrayOf(82.41, 164.81, 246.94, 293.66)  // Em7
            else -> doubleArrayOf(110.00, 164.81, 220.00, 246.94) // Am9
        }
        val swellEnv = smoothAttack(barT, 0.55) * exp(-barT * 0.32)
        for (idx in padChords.indices) {
            val f = padChords[idx]
            val detune = 1.0 + (idx - 1.5) * 0.0018
            val voice = sin(TWO_PI * f * barT) + 0.35 * sin(TWO_PI * f * detune * barT)
            mix += swellEnv * voice * (if (idx == 0) 0.13 else 0.055)
        }

        return mix
    }

    private fun smoothAttack(t: Double, attackSec: Double): Double {
        return if (t < attackSec) (t / attackSec).coerceIn(0.0, 1.0) else 1.0
    }

    private fun pseudoNoiseAt(sampleIdx: Long): Double {
        var x = (sampleIdx * 1103515245L + 12345L) and 0x7fffffffL
        x = (x * 1664525L + 1013904223L) and 0x7fffffffL
        return (x.toDouble() / 0x3fffffffL.toDouble()) - 1.0
    }

    /**
     * Stateless 4-tap moving-average low-pass noise filter so block boundaries
     * stay seamless while harsh metallic high-frequency fizz is removed.
     */
    private fun filteredNoise(t: Double, cutoffHz: Double): Double {
        val n = (t * SAMPLE_RATE).toLong()
        val avg = (
            pseudoNoiseAt(n) +
                pseudoNoiseAt(n - 1) * 1.6 +
                pseudoNoiseAt(n - 2) * 1.6 +
                pseudoNoiseAt(n - 3) +
                pseudoNoiseAt(n - 4) * 0.6
            ) / 5.8
        val softScale = (cutoffHz / 4500.0).coerceIn(0.35, 1.0)
        return avg * softScale
    }

    fun encodeToAac(
        track: VideoSoundtrack,
        durationSeconds: Double,
        volume: Float
    ): EncodedAudioTrack? {
        if (track == VideoSoundtrack.NONE || track == VideoSoundtrack.CUSTOM || durationSeconds <= 0.5) return null
        val totalSamples = (durationSeconds * SAMPLE_RATE).toLong()

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, AAC_BITRATE)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }

        val chunks = mutableListOf<EncodedAudioChunk>()
        val bufferInfo = MediaCodec.BufferInfo()
        val chunkDurationUs = (1024L * 1_000_000L) / SAMPLE_RATE

        var actualOutputFormat: MediaFormat? = null
        var currentSample = 0L
        var inputDone = false
        var outputDone = false
        var presentationUs = 0L

        try {
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(1000L)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)
                        if (buf != null) {
                            buf.clear()
                            val remainingSamples = totalSamples - currentSample
                            val toWrite = minOf(remainingSamples, 2048L).toInt()
                            if (toWrite > 0) {
                                val pcm = renderPcmBlock(track, currentSample, toWrite, volume, totalSamples)
                                for (s in pcm) {
                                    buf.putShort(s)
                                }
                                codec.queueInputBuffer(inIdx, 0, toWrite * 2, presentationUs, 0)
                                currentSample += toWrite
                                presentationUs += (toWrite * 1_000_000L) / SAMPLE_RATE
                            } else {
                                codec.queueInputBuffer(inIdx, 0, 0, presentationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 1000L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {}
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        actualOutputFormat = codec.outputFormat
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                val data = ByteArray(bufferInfo.size)
                                outBuf.position(bufferInfo.offset)
                                outBuf.get(data)
                                chunks.add(EncodedAudioChunk(data, bufferInfo.presentationTimeUs, bufferInfo.flags))
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            if (actualOutputFormat == null) {
                actualOutputFormat = codec.outputFormat
            }
        } finally {
            try {
                codec.stop()
            } catch (_: Exception) {
            }
            try {
                codec.release()
            } catch (_: Exception) {
            }
        }

        val resolvedFormat = actualOutputFormat ?: return null
        return EncodedAudioTrack(resolvedFormat, chunks)
    }
}

class LiveSoundtrackPlayer {
    private var audioTrack: AudioTrack? = null
    private var playerJob: Job? = null

    fun start(scope: CoroutineScope, track: VideoSoundtrack, volume: Float) {
        stop()
        if (track == VideoSoundtrack.NONE || track == VideoSoundtrack.CUSTOM || volume <= 0.001f) return

        playerJob = scope.launch(Dispatchers.IO) {
            val sampleRate = SoundtrackSynthesizer.SAMPLE_RATE
            val bufferSize = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val trackInstance = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            audioTrack = trackInstance
            trackInstance.play()

            var sampleIndex = 0L
            val blockSize = 2048

            try {
                while (isActive) {
                    val pcm = SoundtrackSynthesizer.renderPcmBlock(track, sampleIndex, blockSize, volume)
                    trackInstance.write(pcm, 0, pcm.size)
                    sampleIndex += blockSize
                }
            } catch (_: Exception) {
            }
        }
    }

    fun updateVolume(vol: Float) {
        try {
            audioTrack?.setVolume(vol.coerceIn(0f, 1f))
        } catch (_: Exception) {
        }
    }

    fun stop() {
        playerJob?.cancel()
        playerJob = null
        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {
        }
        audioTrack = null
    }
}
