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
        if (track == VideoSoundtrack.NONE || volume <= 0.001f) return out

        val gain = volume.coerceIn(0f, 1.2f).toDouble()
        for (i in 0 until sampleCount) {
            val globalIdx = startSampleIndex + i
            val tSec = globalIdx.toDouble() / SAMPLE_RATE.toDouble()

            var sample = when (track) {
                VideoSoundtrack.NONE -> 0.0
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
     * 1. Cairn Organic Beats: Deep acoustic kick, warm frame tom, wooden rim click,
     * and subtle filtered organic shaker with a warm sub-bass drone.
     */
    private fun synthOrganicBeats(t: Double): Double {
        val stepDur = 60.0 / 106.0 / 4.0 // 106 BPM 16th notes (~0.1415s)
        val totalSteps = (t / stepDur).toLong()
        val step = (totalSteps % 16).toInt()
        val localT = t - totalSteps * stepDur
        val bar = ((totalSteps / 16) % 4).toInt()

        var mix = 0.0

        // Warm acoustic kick (steps 0, 6, 8, 14)
        val kickSteps = intArrayOf(0, 6, 8, 14)
        val kickGhost = (bar % 2 == 1 && step == 3)
        if (step in kickSteps || kickGhost) {
            val amp = if (kickGhost) 0.52 else if (step == 0 || step == 8) 1.0 else 0.76
            val env = smoothAttack(localT, 0.003) * exp(-localT * 11.0)
            val phase = TWO_PI * (45.0 * localT + (75.0 / 26.0) * (1.0 - exp(-localT * 26.0)))
            mix += amp * env * (0.88 * sin(phase) + 0.12 * sin(phase * 2.0)) * 0.62
        }

        // Wooden frame tom accents (steps 4, 10, 12)
        if (step == 4 || step == 10 || step == 12 || (bar == 3 && step == 15)) {
            val amp = if (step == 4) 0.68 else 0.48
            val env = smoothAttack(localT, 0.002) * exp(-localT * 16.0)
            val baseFreq = if (step == 10) 112.0 else 92.0
            val phase = TWO_PI * (baseFreq * localT + (50.0 / 20.0) * (1.0 - exp(-localT * 20.0)))
            mix += amp * env * sin(phase) * 0.45
        }

        // Natural bamboo / woodblock rim click (steps 2, 7, 11)
        if (step == 2 || step == 7 || (bar % 2 == 0 && step == 11)) {
            val env = smoothAttack(localT, 0.0006) * exp(-localT * 45.0)
            val tone = 0.7 * sin(TWO_PI * 680.0 * localT) + 0.3 * sin(TWO_PI * 1020.0 * localT)
            mix += env * tone * 0.22
        }

        // Soft filtered organic shaker on off-beats
        if (step % 2 == 1) {
            val env = smoothAttack(localT, 0.002) * exp(-localT * 48.0)
            val accent = if (step % 4 == 2) 0.16 else 0.09
            mix += env * filteredNoise(t, 2800.0) * accent
        }

        // Warm sub-bass drone (C2 = 65.41Hz)
        val drone = sin(TWO_PI * 65.41 * t) * 0.12
        mix += drone

        return mix
    }

    /**
     * 2. Acoustic Arpeggio: Warm acoustic guitar / plucked strings in A minor (~112 BPM).
     */
    private fun synthAcousticArpeggio(t: Double): Double {
        val stepDur = 60.0 / 112.0 / 4.0
        val totalSteps = (t / stepDur).toLong()
        val step = (totalSteps % 16).toInt()
        val bar = ((totalSteps / 16) % 4).toInt()
        val localT = t - totalSteps * stepDur

        var mix = 0.0

        // Soft muted kick on quarter notes
        if (step % 4 == 0) {
            val env = smoothAttack(localT, 0.0025) * exp(-localT * 13.0)
            val phase = TWO_PI * (50.0 * localT + (60.0 / 25.0) * (1.0 - exp(-localT * 25.0)))
            mix += env * sin(phase) * 0.48
        }

        // Gentle organic shaker
        if (step % 4 == 2) {
            val env = smoothAttack(localT, 0.002) * exp(-localT * 44.0)
            mix += env * filteredNoise(t, 3400.0) * 0.12
        }

        // Warm chord pad (Am - F - C - G)
        val rootFreqs = doubleArrayOf(110.0, 87.31, 130.81, 98.0)
        val rootF = rootFreqs[bar]
        val padEnv = smoothAttack(localT, 0.05) * exp(-localT * 0.6)
        mix += padEnv * (0.75 * sin(TWO_PI * rootF * t) + 0.25 * sin(TWO_PI * rootF * 1.5 * t)) * 0.18

    // Plucked string arpeggio notes (warm triangle-like harmonic mix)
        if (step % 2 == 0) {
            val arp = when (bar) {
                0 -> doubleArrayOf(440.0, 523.25, 659.25, 523.25, 880.0, 659.25, 523.25, 587.33)
                1 -> doubleArrayOf(349.23, 440.0, 523.25, 440.0, 698.46, 523.25, 440.0, 523.25)
                2 -> doubleArrayOf(523.25, 659.25, 783.99, 659.25, 1046.5, 783.99, 659.25, 523.25)
                else -> doubleArrayOf(392.0, 493.88, 587.33, 493.88, 783.99, 587.33, 493.88, 587.33)
            }
            val f = arp[(step / 2) % 8]
            val env = smoothAttack(localT, 0.002) * exp(-localT * 7.5)
            val pluck = 0.82 * sin(TWO_PI * f * localT) + 0.18 * sin(TWO_PI * f * 2.0 * localT) * exp(-localT * 15.0)
            mix += env * pluck * 0.24
        }

        return mix
    }

    /**
     * 3. Ambient Marimba: Warm wooden marimbas, soft hand percussion and airy chords (~86 BPM).
     */
    private fun synthAmbientMarimba(t: Double): Double {
        val stepDur = 60.0 / 86.0 / 4.0
        val totalSteps = (t / stepDur).toLong()
        val step = (totalSteps % 16).toInt()
        val bar = ((totalSteps / 16) % 4).toInt()
        val localT = t - totalSteps * stepDur

        var mix = 0.0

        // Soft hand drum
        if (step == 0 || step == 6 || step == 8) {
            val amp = if (step == 0) 0.50 else 0.35
            val env = smoothAttack(localT, 0.004) * exp(-localT * 12.0)
            val phase = TWO_PI * (74.0 * localT + (42.0 / 22.0) * (1.0 - exp(-localT * 22.0)))
            mix += amp * env * sin(phase) * 0.45
        }

        // Soft brush
        if (step == 4 || step == 12) {
            val env = smoothAttack(localT, 0.003) * exp(-localT * 34.0)
            mix += env * filteredNoise(t, 2200.0) * 0.08
        }

        // Warm wooden marimba melody
        if (step % 2 == 0) {
            val motif = when (bar) {
                0 -> doubleArrayOf(523.25, 659.25, 783.99, 987.77, 783.99, 659.25, 587.33, 659.25)
                1 -> doubleArrayOf(392.00, 493.88, 587.33, 783.99, 587.33, 493.88, 523.25, 587.33)
                2 -> doubleArrayOf(440.00, 523.25, 659.25, 783.99, 659.25, 523.25, 587.33, 659.25)
                else -> doubleArrayOf(349.23, 440.00, 523.25, 659.25, 523.25, 440.00, 493.88, 523.25)
            }
            val f = motif[(step / 2) % 8]
            val env = smoothAttack(localT, 0.003) * exp(-localT * 5.8)
            val woody = 0.88 * sin(TWO_PI * f * localT) + 0.12 * sin(TWO_PI * f * 3.0 * localT) * exp(-localT * 22.0)
            mix += env * woody * 0.28
        }

        // Airy pad
        val roots = doubleArrayOf(130.81, 98.0, 110.0, 87.31)
        mix += sin(TWO_PI * roots[bar] * t) * 0.10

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
        if (track == VideoSoundtrack.NONE || durationSeconds <= 0.5) return null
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
        if (track == VideoSoundtrack.NONE || volume <= 0.001f) return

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
