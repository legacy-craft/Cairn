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
     * 1. Cairn Organic Beats: Warm taiko & frame-drum groove with soft wooden rim clicks,
     * brushed shaker, and a breathing chordal bass progression (~104 BPM).
     */
    private fun synthOrganicBeats(t: Double): Double {
        val beatDur = 60.0 / 104.0
        val stepDur = beatDur / 4.0 // 16th notes (~0.1442s)
        val barDur = beatDur * 4.0
        val curStep = (t / stepDur).toLong()
        val barIdx = (t / barDur).toLong()
        val bar = (barIdx % 4).toInt()
        val barT = t - barIdx * barDur

        var mix = 0.0

        // Evaluate overlapping percussion tails across the last 4 steps so drums ring naturally without clicks
        val lookback = minOf(curStep, 3L).toInt()
        for (k in 0..lookback) {
            val sIdx = curStep - k
            val lt = t - sIdx * stepDur
            val step = (sIdx % 16).toInt()
            val sBar = ((sIdx / 16) % 4).toInt()

            // Deep warm taiko kick (beats 1, 2&, 3, 4&)
            val kickGhost = (sBar % 2 == 1 && step == 3)
            if (step == 0 || step == 6 || step == 8 || step == 14 || kickGhost) {
                val amp = if (kickGhost) 0.42 else if (step == 0 || step == 8) 0.88 else 0.62
                val env = smoothAttack(lt, 0.006) * exp(-lt * 8.2)
                val phase = TWO_PI * (48.0 * lt + (56.0 / 22.0) * (1.0 - exp(-lt * 22.0)))
                mix += amp * env * (0.90 * sin(phase) + 0.10 * sin(phase * 2.0) * exp(-lt * 16.0)) * 0.48
            }

            // Resonant tuned frame tom groove (melodic warm pitch shift per bar)
            if (step == 4 || step == 10 || step == 12 || (sBar == 3 && step == 15)) {
                val amp = if (step == 4) 0.56 else 0.38
                val env = smoothAttack(lt, 0.005) * exp(-lt * 11.5)
                val baseFreq = when {
                    step == 10 -> 116.54 // Bb2 warm lift
                    sBar == 1 -> 98.00
                    sBar == 2 -> 110.00
                    else -> 92.50
                }
                val phase = TWO_PI * (baseFreq * lt + (36.0 / 18.0) * (1.0 - exp(-lt * 18.0)))
                mix += amp * env * sin(phase) * 0.34
            }

            // Mellow wooden clave / rim knock (soft, low-mid warmth)
            if (step == 2 || step == 7 || (sBar % 2 == 0 && step == 11)) {
                val env = smoothAttack(lt, 0.002) * exp(-lt * 34.0)
                val wood = 0.78 * sin(TWO_PI * 410.0 * lt) + 0.22 * sin(TWO_PI * 615.0 * lt) * exp(-lt * 24.0)
                mix += env * wood * 0.13
            }

            // Soft brushed organic shaker on off-beats
            if (step % 2 == 1 && lt < 0.10) {
                val env = smoothAttack(lt, 0.010) * exp(-lt * 38.0)
                val accent = if (step % 4 == 3) 0.085 else 0.055
                mix += env * filteredNoise(t, 1950.0) * accent
            }
        }

        // Warm breathing chordal bass + fifth pad (Am - F - C - G cinematic pulse, never a flat hum)
        val bassRoots = doubleArrayOf(110.00, 87.31, 130.81, 98.00)
        val rootF = bassRoots[bar]
        val padEnv = smoothAttack(barT, 0.12) * exp(-barT * 0.58)
        val pulse = 0.80 + 0.20 * sin(TWO_PI * (barT / (beatDur * 2.0)))
        val warmBass = (0.78 * sin(TWO_PI * rootF * barT) +
            0.16 * sin(TWO_PI * rootF * 1.5 * barT) +
            0.06 * sin(TWO_PI * rootF * 2.0 * barT))
        mix += padEnv * pulse * warmBass * 0.19

        return mix
    }

    /**
     * 2. Alpine Pulse: Warm acoustic-style sustained chords & gentle strummed guitar overtone motif (~104 BPM).
     */
    private fun synthAcousticArpeggio(t: Double): Double {
        val barDur = (60.0 / 104.0) * 4.0 // 4 beats per bar (~2.31s)
        val beatDur = 60.0 / 104.0
        val barIdx = (t / barDur).toLong()
        val bar = (barIdx % 4).toInt()
        val barT = t - barIdx * barDur
        val beatIdx = (barT / beatDur).toInt().coerceIn(0, 3)
        val beatT = barT - beatIdx * beatDur

        var mix = 0.0

        // Soft warm acoustic kick on beats 1 and 3 (muted, deep)
        if (beatIdx == 0 || beatIdx == 2) {
            val env = smoothAttack(beatT, 0.008) * exp(-beatT * 9.5)
            val phase = TWO_PI * (52.0 * beatT + (38.0 / 18.0) * (1.0 - exp(-beatT * 18.0)))
            mix += env * sin(phase) * 0.28
        }

        // Gentle brushed shaker on offbeats
        val halfBeatT = (barT % (beatDur * 0.5))
        if (halfBeatT < 0.09) {
            val env = smoothAttack(halfBeatT, 0.012) * exp(-halfBeatT * 32.0)
            mix += env * filteredNoise(t, 1800.0) * 0.06
        }

        // Warm sustained acoustic triad pad (C - G - Am - F major uplifting progression)
        val chord = when (bar) {
            0 -> doubleArrayOf(130.81, 196.00, 261.63, 329.63) // C
            1 -> doubleArrayOf(98.00, 146.83, 196.00, 246.94)  // G
            2 -> doubleArrayOf(110.00, 164.81, 220.00, 261.63) // Am
            else -> doubleArrayOf(87.31, 130.81, 174.61, 220.00) // F
        }

        // Strumming offsets create a natural guitar/ukulele roll across the bar
        val strumEnv = smoothAttack(barT, 0.08) * exp(-barT * 0.72)
        for (i in chord.indices) {
            val delay = i * 0.042
            val lt = barT - delay
            if (lt >= 0.0) {
                val f = chord[i]
                val nEnv = smoothAttack(lt, 0.018) * exp(-lt * 1.45)
                val tone = 0.78 * sin(TWO_PI * f * lt) +
                    0.16 * sin(TWO_PI * f * 2.0 * lt) * exp(-lt * 5.0) +
                    0.06 * sin(TWO_PI * f * 3.0 * lt) * exp(-lt * 9.0)
                mix += nEnv * tone * 0.115
            }
        }
        // Soft second half-bar re-strum for organic motion
        val reT = barT - beatDur * 2.0
        if (reT >= 0.0) {
            for (i in 1 until chord.size) {
                val lt = reT - (i - 1) * 0.038
                if (lt >= 0.0) {
                    val f = chord[i]
                    val nEnv = smoothAttack(lt, 0.016) * exp(-lt * 1.8)
                    val tone = 0.84 * sin(TWO_PI * f * lt) + 0.16 * sin(TWO_PI * f * 2.0 * lt) * exp(-lt * 6.0)
                    mix += nEnv * tone * 0.075
                }
            }
        }
        mix += strumEnv * sin(TWO_PI * chord[0] * barT) * 0.10
        return mix
    }

    /**
     * 3. Ambient Marimba: Warm wooden marimbas with overlapping resonant tails, soft hand drum,
     * and airy sustained horizon chords (~86 BPM).
     */
    private fun synthAmbientMarimba(t: Double): Double {
        val barDur = (60.0 / 86.0) * 4.0
        val stepDur = 60.0 / 86.0 / 2.0 // relaxed 8th notes (no frantic ringtone chatter)
        val totalSteps = (t / stepDur).toLong()
        val barIdx = (t / barDur).toLong()
        val bar = (barIdx % 4).toInt()
        val barT = t - barIdx * barDur

        var mix = 0.0

        // Overlapping marimba and soft hand-drum tails across recent 4 steps (eliminates abrupt note cutoffs)
        val lookback = minOf(totalSteps, 3L).toInt()
        for (k in 0..lookback) {
            val sIdx = totalSteps - k
            val lt = t - sIdx * stepDur
            val step = (sIdx % 8).toInt()
            val sBar = ((sIdx / 8) % 4).toInt()

            if (step == 0 || step == 4) {
                val amp = if (step == 0) 0.34 else 0.24
                val env = smoothAttack(lt, 0.009) * exp(-lt * 8.5)
                val phase = TWO_PI * (68.0 * lt + (32.0 / 18.0) * (1.0 - exp(-lt * 18.0)))
                mix += amp * env * sin(phase) * 0.34
            }

            if (step == 0 || step == 2 || step == 3 || step == 5 || step == 6) {
                val motif = when (sBar) {
                    0 -> doubleArrayOf(392.00, 493.88, 523.25, 659.25, 523.25, 493.88, 392.00, 440.00)
                    1 -> doubleArrayOf(329.63, 392.00, 440.00, 587.33, 440.00, 392.00, 329.63, 392.00)
                    2 -> doubleArrayOf(349.23, 440.00, 523.25, 659.25, 523.25, 440.00, 349.23, 440.00)
                    else -> doubleArrayOf(293.66, 392.00, 493.88, 587.33, 493.88, 392.00, 329.63, 392.00)
                }
                val vel = if (step == 0 || step == 3) 1.0 else 0.78
                val f = motif[step]
                val env = smoothAttack(lt, 0.014) * exp(-lt * 3.1)
                val woody = 0.90 * sin(TWO_PI * f * lt) + 0.10 * sin(TWO_PI * f * 2.0 * lt) * exp(-lt * 12.0)
                mix += env * woody * 0.145 * vel
            }
        }

        // Airy warm pad with clean bar-relative phase
        val roots = doubleArrayOf(130.81, 98.0, 110.0, 87.31)
        val padEnv = smoothAttack(barT, 0.16) * exp(-barT * 0.50)
        val r = roots[bar]
        mix += padEnv * (0.70 * sin(TWO_PI * r * barT) + 0.22 * sin(TWO_PI * r * 1.5 * barT) + 0.08 * sin(TWO_PI * r * 2.0 * barT)) * 0.15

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
