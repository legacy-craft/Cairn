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
 * 100% procedural, zero-asset soundtrack synthesizer for Cairn.
 * Generates warm drum rhythms & ambient motifs in pure Kotlin DSP (~0 KB APK footprint)
 * with live AudioTrack preview and MediaCodec AAC encoding for MP4 export.
 */
object SoundtrackSynthesizer {

    const val SAMPLE_RATE = 44_100
    private const val AAC_BITRATE = 96_000
    private const val TWO_PI = 2.0 * PI

    /**
     * Synthesizes [sampleCount] 16-bit mono PCM samples starting at [startSampleIndex].
     * Applies optional video fade-in/out over [totalDurationSamples] when non-zero.
     */
    fun renderPcmBlock(
        track: VideoSoundtrack,
        startSampleIndex: Long,
        sampleCount: Int,
        volume: Float,
        totalDurationSamples: Long = 0L
    ): ShortArray {
        val out = ShortArray(sampleCount)
        if (track == VideoSoundtrack.NONE || volume <= 0.001f) return out

        val gain = volume.coerceIn(0f, 1.2f).toDouble()
        for (i in 0 until sampleCount) {
            val globalIdx = startSampleIndex + i
            val tSec = globalIdx.toDouble() / SAMPLE_RATE.toDouble()

            var sample = when (track) {
                VideoSoundtrack.NONE -> 0.0
                VideoSoundtrack.CAIRN_DRUMS -> synthCairnDrums(tSec)
                VideoSoundtrack.ALPINE_PULSE -> synthAlpinePulse(tSec)
                VideoSoundtrack.RIDGE_HORIZON -> synthRidgeHorizon(tSec)
            }

            // Smooth start fade-in (0.45s) and end fade-out (1.3s) for finite MP4 export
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

            val limited = tanh(sample * gain * 0.92)
            out[i] = (limited * 30_000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    /**
     * Cairn signature rhythm (~108 BPM): deep taiko kick, syncopated frame tom,
     * crisp wooden/stone clack, trail shaker, and subtle mountain fifth drone.
     */
    private fun synthCairnDrums(t: Double): Double {
        val stepDur = 60.0 / 108.0 / 4.0 // 16th note (~0.1389s)
        val totalSteps = (t / stepDur).toLong()
        val step = (totalSteps % 16).toInt()
        val localT = t - totalSteps * stepDur
        val bar = ((totalSteps / 16) % 4).toInt()

        var mix = 0.0

        // Deep Taiko Kick pattern (steps: 0, 3, 6, 8, 10, 14)
        val kickSteps = intArrayOf(0, 6, 8, 14)
        val kickGhost = (bar % 2 == 1 && step == 3)
        if (step in kickSteps || kickGhost) {
            val amp = if (kickGhost) 0.55 else if (step == 0 || step == 8) 1.0 else 0.78
            val env = smoothAttack(localT, 0.0025) * exp(-localT * 10.5)
            // Analytical integral of f0 + df * exp(-k*t) avoids phase discontinuities
            val phase = TWO_PI * (46.0 * localT + (82.0 / 28.0) * (1.0 - exp(-localT * 28.0)))
            mix += amp * env * (0.85 * sin(phase) + 0.18 * sin(phase * 2.0)) * 0.65
        }

        // Warm Frame-Drum / Tom accents (steps: 4, 10, 12, and turnaround fill 15)
        if (step == 4 || step == 10 || step == 12 || (bar == 3 && (step == 13 || step == 15))) {
            val amp = if (step == 4 || step == 12) 0.72 else 0.52
            val env = smoothAttack(localT, 0.002) * exp(-localT * 15.0)
            val baseFreq = if (step == 10) 118.0 else if (step == 15) 136.0 else 98.0
            val phase = TWO_PI * (baseFreq * localT + (55.0 / 22.0) * (1.0 - exp(-localT * 22.0)))
            mix += amp * env * sin(phase) * 0.48
        }

        // Stone / Woodblock cairn rim click (steps: 2, 7, 11)
        if (step == 2 || step == 7 || (bar % 2 == 0 && step == 11)) {
            val env = smoothAttack(localT, 0.0008) * exp(-localT * 42.0)
            val tone = 0.65 * sin(TWO_PI * 740.0 * localT) + 0.35 * sin(TWO_PI * 1110.0 * localT)
            mix += env * tone * 0.24
        }

        // Trail shaker on steady 8th off-beats & 16ths
        if (step % 2 == 1) {
            val env = smoothAttack(localT, 0.001) * exp(-localT * 52.0)
            val accent = if (step % 4 == 2 || step == 3 || step == 11) 0.22 else 0.14
            mix += env * pseudoNoise(t) * accent
        }

        // Very soft warm mountain drone in D (D2=73.42Hz + A2=110Hz) for cohesive pulse
        val drone = 0.6 * sin(TWO_PI * 73.42 * t) + 0.4 * sin(TWO_PI * 110.0 * t)
        mix += drone * 0.085

        return mix
    }

    /**
     * Energetic electro-trail groove (~116 BPM) with muted kick & A-minor pentatonic arpeggio.
     */
    private fun synthAlpinePulse(t: Double): Double {
        val stepDur = 60.0 / 116.0 / 4.0
        val totalSteps = (t / stepDur).toLong()
        val step = (totalSteps % 16).toInt()
        val bar = ((totalSteps / 16) % 4).toInt()
        val localT = t - totalSteps * stepDur

        var mix = 0.0

        // Four-on-the-floor soft kick (steps 0, 4, 8, 12)
        if (step % 4 == 0) {
            val env = smoothAttack(localT, 0.002) * exp(-localT * 12.0)
            val phase = TWO_PI * (48.0 * localT + (65.0 / 30.0) * (1.0 - exp(-localT * 30.0)))
            mix += env * sin(phase) * 0.56
        }

        // Crisp off-beat hat
        if (step % 4 == 2) {
            val env = smoothAttack(localT, 0.001) * exp(-localT * 48.0)
            mix += env * pseudoNoise(t) * 0.16
        }

        // Warm chord bass pad (Am - F - C - G)
        val roots = doubleArrayOf(110.0, 87.31, 130.81, 98.0)
        val rootF = roots[bar]
        val barPos = (t - (totalSteps - step) * stepDur)
        val padEnv = smoothAttack(barPos, 0.04) * exp(-barPos * 0.45)
        mix += padEnv * (0.7 * sin(TWO_PI * rootF * t) + 0.3 * sin(TWO_PI * rootF * 1.5 * t)) * 0.22

        // Uplifting pentatonic arpeggio pluck on every 8th note
        if (step % 2 == 0) {
            val arpNotes = when (bar) {
                0 -> doubleArrayOf(440.0, 523.25, 659.25, 523.25, 783.99, 659.25, 523.25, 587.33) // Am
                1 -> doubleArrayOf(349.23, 440.0, 523.25, 440.0, 698.46, 523.25, 440.0, 523.25) // F
                2 -> doubleArrayOf(523.25, 659.25, 783.99, 659.25, 1046.5, 783.99, 659.25, 523.25) // C
                else -> doubleArrayOf(392.0, 493.88, 587.33, 493.88, 783.99, 587.33, 493.88, 587.33) // G
            }
            val noteF = arpNotes[(step / 2) % 8]
            val env = smoothAttack(localT, 0.003) * exp(-localT * 8.5)
            val tone = 0.78 * sin(TWO_PI * noteF * localT) + 0.22 * sin(TWO_PI * noteF * 2.0 * localT)
            mix += env * tone * 0.26
        }

        return mix
    }

    /**
     * Scenic acoustic marimba & light organic hand-drum pulse (~88 BPM).
     */
    private fun synthRidgeHorizon(t: Double): Double {
        val stepDur = 60.0 / 88.0 / 4.0
        val totalSteps = (t / stepDur).toLong()
        val step = (totalSteps % 16).toInt()
        val bar = ((totalSteps / 16) % 4).toInt()
        val localT = t - totalSteps * stepDur

        var mix = 0.0

        // Gentle organic hand drum (0, 6, 8)
        if (step == 0 || step == 6 || step == 8) {
            val amp = if (step == 0) 0.55 else 0.38
            val env = smoothAttack(localT, 0.003) * exp(-localT * 11.0)
            val phase = TWO_PI * (78.0 * localT + (48.0 / 24.0) * (1.0 - exp(-localT * 24.0)))
            mix += amp * env * sin(phase) * 0.50
        }

        // Light brush shaker
        if (step == 4 || step == 12 || step == 14) {
            val env = smoothAttack(localT, 0.002) * exp(-localT * 38.0)
            mix += env * pseudoNoise(t) * 0.11
        }

        // Warm marimba chime pattern (steps 0, 2, 4, 6, 8, 10, 12, 14)
        if (step % 2 == 0) {
            val motif = when (bar) {
                0 -> doubleArrayOf(523.25, 659.25, 783.99, 987.77, 783.99, 659.25, 587.33, 659.25) // Cmaj7
                1 -> doubleArrayOf(392.00, 493.88, 587.33, 783.99, 587.33, 493.88, 523.25, 587.33) // G
                2 -> doubleArrayOf(440.00, 523.25, 659.25, 783.99, 659.25, 523.25, 587.33, 659.25) // Am7
                else -> doubleArrayOf(349.23, 440.00, 523.25, 659.25, 523.25, 440.00, 493.88, 523.25) // Fmaj7
            }
            val f = motif[(step / 2) % 8]
            val env = smoothAttack(localT, 0.004) * exp(-localT * 6.5)
            val woody = 0.86 * sin(TWO_PI * f * localT) + 0.14 * sin(TWO_PI * f * 3.98 * localT) * exp(-localT * 28.0)
            mix += env * woody * 0.30
        }

        // Airy low pad
        val roots = doubleArrayOf(130.81, 98.0, 110.0, 87.31)
        mix += sin(TWO_PI * roots[bar] * t) * 0.13

        return mix
    }

    private fun smoothAttack(t: Double, attackSec: Double): Double {
        return if (t < attackSec) (t / attackSec).coerceIn(0.0, 1.0) else 1.0
    }

    private fun pseudoNoise(t: Double): Double {
        val n = (t * SAMPLE_RATE).toLong()
        var x = (n * 1103515245L + 12345L) and 0x7fffffffL
        x = (x * 1664525L + 1013904223L) and 0x7fffffffL
        return (x.toDouble() / 0x3fffffffL.toDouble()) - 1.0
    }

    /**
     * Encodes the full [durationSeconds] soundtrack into AAC packets ready for MediaMuxer.
     * Takes ~0.1–0.25s on background thread and avoids any dual-MediaMuxer deadlock.
     */
    fun encodeToAac(
        track: VideoSoundtrack,
        durationSeconds: Int,
        volume: Float
    ): EncodedAudioTrack? {
        if (track == VideoSoundtrack.NONE) return null

        var audioCodec: MediaCodec? = null
        return try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AAC_BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            audioCodec = codec
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val totalSamples = durationSeconds.coerceIn(10, 120).toLong() * SAMPLE_RATE.toLong()
            val chunkSamples = 2048
            var sampleCursor = 0L
            var inputDone = false
            var outputFormat: MediaFormat? = null
            val chunks = mutableListOf<EncodedAudioChunk>()
            val info = MediaCodec.BufferInfo()

            while (true) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (sampleCursor >= totalSamples) {
                            codec.queueInputBuffer(
                                inIdx,
                                0,
                                0,
                                (sampleCursor * 1_000_000L) / SAMPLE_RATE.toLong(),
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else if (inBuf != null) {
                            inBuf.clear()
                            val remaining = (totalSamples - sampleCursor).toInt().coerceAtMost(chunkSamples)
                            val maxSamplesForBuf = inBuf.remaining() / 2
                            val count = remaining.coerceAtMost(maxSamplesForBuf)
                            val pcm = renderPcmBlock(track, sampleCursor, count, volume, totalSamples)
                            val byteBuf = ByteArray(count * 2)
                            for (i in 0 until count) {
                                val s = pcm[i].toInt()
                                byteBuf[i * 2] = (s and 0xFF).toByte()
                                byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                            }
                            inBuf.put(byteBuf)
                            val ptsUs = (sampleCursor * 1_000_000L) / SAMPLE_RATE.toLong()
                            codec.queueInputBuffer(inIdx, 0, byteBuf.size, ptsUs, 0)
                            sampleCursor += count
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        outputFormat = codec.outputFormat
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0)) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val copy = ByteArray(info.size)
                            outBuf.get(copy)
                            chunks.add(EncodedAudioChunk(copy, info.presentationTimeUs, info.flags))
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }

            codec.stop()
            codec.release()
            audioCodec = null

            val resolvedFormat = outputFormat ?: return null
            EncodedAudioTrack(resolvedFormat, chunks)
        } catch (_: Exception) {
            runCatching { audioCodec?.stop() }
            runCatching { audioCodec?.release() }
            null
        }
    }
}

/**
 * Lightweight streaming AudioTrack preview player for the Video Editor screen.
 */
class LiveSoundtrackPlayer {
    private var job: Job? = null
    @Volatile
    private var currentVolume: Float = 0.65f

    fun start(scope: CoroutineScope, track: VideoSoundtrack, volume: Float) {
        stop()
        if (track == VideoSoundtrack.NONE) return
        currentVolume = volume
        job = scope.launch(Dispatchers.Default) {
            var audioTrack: AudioTrack? = null
            try {
                val minBufBytes = AudioTrack.getMinBufferSize(
                    SoundtrackSynthesizer.SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                val at = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SoundtrackSynthesizer.SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBufBytes * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                audioTrack = at
                at.play()

                val blockSize = 2048
                var cursor = 0L
                while (isActive) {
                    val pcm = SoundtrackSynthesizer.renderPcmBlock(
                        track = track,
                        startSampleIndex = cursor,
                        sampleCount = blockSize,
                        volume = currentVolume,
                        totalDurationSamples = 0L
                    )
                    cursor += blockSize
                    val written = at.write(pcm, 0, pcm.size)
                    if (written < 0) break
                }
            } catch (_: Exception) {
                // Ignore if audio device unavailable (e.g. headless test runner)
            } finally {
                runCatching { audioTrack?.pause() }
                runCatching { audioTrack?.flush() }
                runCatching { audioTrack?.stop() }
                runCatching { audioTrack?.release() }
            }
        }
    }

    fun updateVolume(volume: Float) {
        currentVolume = volume
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
