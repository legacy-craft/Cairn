package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.tanh

data class ImportedAudioMeta(
    val displayName: String,
    val durationMs: Long
)

/**
 * Local offline audio importer, frame-accurate trimmer, and AAC stereo encoder
 * for user-selected audio files (MP3, M4A, WAV, OGG, FLAC).
 */
object CustomAudioProcessor {

    const val TARGET_SAMPLE_RATE = 44_100
    const val TARGET_CHANNELS = 2
    const val CUSTOM_AAC_BITRATE = 128_000

    fun inspectAudio(context: Context, uri: Uri): ImportedAudioMeta? {
        var displayName = "Audio"
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) displayName = name
                    }
                }
            }
        } catch (_: Exception) {
        }

        val retriever = MediaMetadataRetriever()
        val durationMs = try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }

        return if (durationMs > 0L) ImportedAudioMeta(displayName, durationMs) else null
    }

    /**
     * Decodes a user-selected audio track starting at [startMs], trims it to exactly
     * [durationSeconds], resamples to 44.1 kHz stereo, applies fade-in/out + volume,
     * and encodes to AAC-LC stereo at 128 kbps.
     */
    fun encodeTrimmedCustomAudio(
        context: Context,
        uri: Uri,
        startMs: Long,
        durationSeconds: Double,
        volume: Float
    ): EncodedAudioTrack? {
        if (durationSeconds <= 0.5 || volume <= 0.001f) return null

        val targetFrames = (durationSeconds * TARGET_SAMPLE_RATE).toLong()
        val startUs = startMs.coerceAtLeast(0L) * 1_000L
        val endUs = startUs + (durationSeconds * 1_000_000.0).toLong()

        val pcmStereo = decodeAndResampleToStereoPcm(
            context = context,
            uri = uri,
            startUs = startUs,
            endUs = endUs,
            targetFrames = targetFrames,
            volume = volume.coerceIn(0f, 1.2f)
        ) ?: return null

        return encodeStereoPcmToAac(pcmStereo, targetFrames.toInt())
    }

    private fun decodeAndResampleToStereoPcm(
        context: Context,
        uri: Uri,
        startUs: Long,
        endUs: Long,
        targetFrames: Long,
        volume: Float
    ): ShortArray? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIdx = -1
            var srcFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    srcFormat = fmt
                    break
                }
            }
            if (audioTrackIdx < 0 || srcFormat == null) return null

            val mime = srcFormat.getString(MediaFormat.KEY_MIME) ?: return null
            var srcSampleRate = srcFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            var srcChannels = srcFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            extractor.selectTrack(audioTrackIdx)
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val dec = MediaCodec.createDecoderByType(mime)
            decoder = dec
            dec.configure(srcFormat, null, null, 0)
            dec.start()

            val outFrames = targetFrames.toInt().coerceAtLeast(1)
            val outPcm = ShortArray(outFrames * TARGET_CHANNELS)
            var writtenFrames = 0

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var srcPosAccum = 0.0
            var prevL = 0f
            var prevR = 0f
            var hasPrev = false

            while (!outputDone && writtenFrames < outFrames) {
                if (!inputDone) {
                    val inIdx = dec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = dec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val ptsUs = extractor.sampleTime
                                dec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                if (ptsUs > endUs + 500_000L) {
                                    inputDone = true
                                }
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = dec.dequeueOutputBuffer(bufferInfo, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {}
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val ofmt = dec.outputFormat
                        if (ofmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = ofmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                        }
                        if (ofmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = ofmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = dec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val chunkFrames = totalShorts / srcChannels

                            val chunkStartUs = bufferInfo.presentationTimeUs
                            val usPerFrame = 1_000_000.0 / srcSampleRate.toDouble()
                            val step = srcSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()

                            // Skip pre-trim frames cleanly when MediaExtractor sought earlier
                            val skipFrames = if (chunkStartUs < startUs) {
                                ((startUs - chunkStartUs) / usPerFrame).toInt().coerceIn(0, chunkFrames)
                            } else 0

                            if (skipFrames < chunkFrames) {
                                val usable = chunkFrames - skipFrames
                                val srcL = FloatArray(usable)
                                val srcR = FloatArray(usable)
                                var baseShort = skipFrames * srcChannels
                                for (i in 0 until usable) {
                                    val l = shortBuf.get(baseShort) / 32768f
                                    val r = if (srcChannels >= 2) shortBuf.get(baseShort + 1) / 32768f else l
                                    srcL[i] = l
                                    srcR[i] = r
                                    baseShort += srcChannels
                                }

                                // Linear resample into target 44.1 kHz stereo buffer
                                var pos = if (hasPrev) srcPosAccum else 0.0
                                while (pos < usable - 1e-6 && writtenFrames < outFrames) {
                                    val lVal: Float
                                    val rVal: Float
                                    if (pos < 0.0 && hasPrev) {
                                        val frac = (pos + 1.0).toFloat().coerceIn(0f, 1f)
                                        lVal = prevL + (srcL[0] - prevL) * frac
                                        rVal = prevR + (srcR[0] - prevR) * frac
                                    } else {
                                        val idx0 = pos.toInt().coerceIn(0, usable - 1)
                                        val idx1 = min(idx0 + 1, usable - 1)
                                        val frac = (pos - idx0).toFloat().coerceIn(0f, 1f)
                                        lVal = srcL[idx0] + (srcL[idx1] - srcL[idx0]) * frac
                                        rVal = srcR[idx0] + (srcR[idx1] - srcR[idx0]) * frac
                                    }
                                    outPcm[writtenFrames * 2] = (lVal * 32767f).toInt().coerceIn(-32767, 32767).toShort()
                                    outPcm[writtenFrames * 2 + 1] = (rVal * 32767f).toInt().coerceIn(-32767, 32767).toShort()
                                    writtenFrames++
                                    pos += step
                                }
                                prevL = srcL[usable - 1]
                                prevR = srcR[usable - 1]
                                hasPrev = true
                                srcPosAccum = pos - usable.toDouble()
                            }
                        }
                        dec.releaseOutputBuffer(outIdx, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (writtenFrames == 0) return null

            // Apply smooth fade-in (0.45 s), fade-out (1.30 s), volume, and gentle limiting
            val fadeInFrames = (TARGET_SAMPLE_RATE * 0.45).toInt()
            val fadeOutFrames = (TARGET_SAMPLE_RATE * 1.30).toInt()
            val effectiveEnd = writtenFrames
            val gain = volume.toDouble()
            for (f in 0 until effectiveEnd) {
                var env = 1.0
                if (f < fadeInFrames) {
                    env *= f.toDouble() / fadeInFrames.toDouble()
                }
                val rem = effectiveEnd - f
                if (rem < fadeOutFrames) {
                    env *= (rem.coerceAtLeast(0).toDouble() / fadeOutFrames.toDouble())
                }
                val l = tanh((outPcm[f * 2] / 32768.0) * gain * env)
                val r = tanh((outPcm[f * 2 + 1] / 32768.0) * gain * env)
                outPcm[f * 2] = (l * 31_000.0).toInt().coerceIn(-32767, 32767).toShort()
                outPcm[f * 2 + 1] = (r * 31_000.0).toInt().coerceIn(-32767, 32767).toShort()
            }
            return outPcm
        } catch (_: Exception) {
            return null
        } finally {
            try {
                decoder?.stop()
            } catch (_: Exception) {
            }
            try {
                decoder?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun encodeStereoPcmToAac(stereoPcm: ShortArray, totalFrames: Int): EncodedAudioTrack? {
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            TARGET_SAMPLE_RATE,
            TARGET_CHANNELS
        ).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, CUSTOM_AAC_BITRATE)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32_768)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }

        val chunks = mutableListOf<EncodedAudioChunk>()
        val bufferInfo = MediaCodec.BufferInfo()
        var actualOutputFormat: MediaFormat? = null
        var currentFrame = 0
        var inputDone = false
        var outputDone = false
        var presentationUs = 0L

        try {
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(2_000L)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)
                        if (buf != null) {
                            buf.clear()
                            val remaining = totalFrames - currentFrame
                            val toWriteFrames = min(remaining, 1024)
                            if (toWriteFrames > 0) {
                                val startShort = currentFrame * TARGET_CHANNELS
                                val countShorts = toWriteFrames * TARGET_CHANNELS
                                for (i in 0 until countShorts) {
                                    buf.putShort(stereoPcm[startShort + i])
                                }
                                codec.queueInputBuffer(inIdx, 0, countShorts * 2, presentationUs, 0)
                                currentFrame += toWriteFrames
                                presentationUs += (toWriteFrames.toLong() * 1_000_000L) / TARGET_SAMPLE_RATE.toLong()
                            } else {
                                codec.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    presentationUs,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 2_000L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {}
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        actualOutputFormat = codec.outputFormat
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0 &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        ) {
                            val data = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.get(data)
                            chunks.add(EncodedAudioChunk(data, bufferInfo.presentationTimeUs, bufferInfo.flags))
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

        val resolvedFormat = actualOutputFormat
        return EncodedAudioTrack(resolvedFormat, chunks)
    }

    fun formatTimeMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return "%d:%02d".format(m, s)
    }
}

/**
 * Live preview player for user-imported audio files, synced to the selected trim offset
 * and looping over the video duration.
 */
class CustomAudioPreviewPlayer {
    private var mediaPlayer: MediaPlayer? = null
    private var loopJob: Job? = null

    private var currentStartMs: Long = 0L

    fun start(
        scope: CoroutineScope,
        context: Context,
        uriString: String,
        startMs: Long,
        clipDurationMs: Long,
        volume: Float,
        initialVideoOffsetMs: Long = 0L,
        onStarted: (() -> Unit)? = null
    ) {
        stop()
        if (uriString.isBlank() || volume <= 0.001f) {
            onStarted?.invoke()
            return
        }
        val uri = try {
            Uri.parse(uriString)
        } catch (_: Exception) {
            onStarted?.invoke()
            return
        }
        currentStartMs = startMs.coerceAtLeast(0L)

        loopJob = scope.launch(Dispatchers.Main) {
            val mp = try {
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    setDataSource(context, uri)
                    prepare()
                    val safeMax = (duration.toLong() - 200L).coerceAtLeast(0L)
                    val safeBase = startMs.coerceIn(0L, safeMax)
                    val safeSeek = (safeBase + initialVideoOffsetMs.coerceAtLeast(0L)).coerceIn(0L, safeMax)
                    seekTo(safeSeek.toInt())
                    val v = volume.coerceIn(0f, 1f)
                    setVolume(v, v)
                    start()
                }
            } catch (_: Exception) {
                onStarted?.invoke()
                return@launch
            }
            mediaPlayer = mp
            onStarted?.invoke()

            val safeStart = startMs.coerceAtLeast(0L)
            val endMs = safeStart + clipDurationMs.coerceAtLeast(1_000L)
            try {
                while (isActive) {
                    delay(180L)
                    val cur = try {
                        mp.currentPosition.toLong()
                    } catch (_: Exception) {
                        break
                    }
                    if (!mp.isPlaying || cur >= endMs) {
                        try {
                            mp.seekTo(safeStart.coerceAtMost(mp.duration.toLong()).toInt())
                            if (!mp.isPlaying) mp.start()
                        } catch (_: Exception) {
                            break
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun seekToVideoStart() {
        val mp = mediaPlayer ?: return
        try {
            val target = currentStartMs.coerceAtMost(mp.duration.toLong().coerceAtLeast(0L)).toInt()
            mp.seekTo(target)
            if (!mp.isPlaying) mp.start()
        } catch (_: Exception) {
        }
    }

    fun updateVolume(vol: Float) {
        val v = vol.coerceIn(0f, 1f)
        try {
            mediaPlayer?.setVolume(v, v)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
    }
}
