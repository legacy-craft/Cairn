package com.example.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.GeoUtils
import com.example.data.MapSourceEntity
import com.example.data.PhotoPinItem
import com.example.data.TileMode
import com.example.data.TrackPointEntity
import com.example.data.VideoExportConfig
import com.example.maps.LocalTileEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class ExportProgress(
    val isExporting: Boolean = false,
    val phaseLabel: String = "",
    val fraction: Float = 0f,
    val outputFilePath: String? = null,
    val outputGalleryUri: String? = null,
    val errorMessage: String? = null
)

object ReliveVideoExporter {

    /**
     * Deterministically renders and encodes an H.264 MP4 video (1080x1920 9:16 or 1080x1080 1:1)
     * at 30 fps / 8-10 Mbps using native Android MediaCodec + MediaMuxer.
     * STRICT PRIVACY: No GPS location metadata is written to the MP4 container.
     */
    suspend fun exportMp4(
        context: Context,
        tileEngine: LocalTileEngine,
        baseSource: MapSourceEntity,
        overlaySource: MapSourceEntity?,
        tileMode: TileMode,
        title: String,
        activityProfile: String,
        rawPoints: List<TrackPointEntity>,
        photoPins: List<PhotoPinItem>,
        config: VideoExportConfig,
        onProgress: (ExportProgress) -> Unit
    ): Result<ExportProgress> = withContext(Dispatchers.IO) {
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            val trimmedPoints = GeoUtils.slicePrivacyTrim(rawPoints, config.trimMeters)
            if (trimmedPoints.size < 2) error("Traccia troppo corta per l'esportazione video")

            val bbox = GeoUtils.computeBoundingBox(trimmedPoints) ?: error("Bounding box non valido")
            val stats = GeoUtils.computeStats(trimmedPoints)
            val cumDist = GeoUtils.cumulativeDistances(trimmedPoints)
            val width = config.format.width
            val height = config.format.height
            val tileZoom = ReliveFrameRenderer.chooseBestZoom(bbox, width, height)
            val allowNet = tileMode == TileMode.AUTO

            // Step 1: Pre-load bounding box tiles before encoding starts
            onProgress(ExportProgress(true, "Pre-caricamento mappe base…", 0.05f))
            val baseTiles = tileEngine.preloadTrackTiles(baseSource, bbox, tileZoom, allowNet) { d, t ->
                val f = if (t > 0) d.toFloat() / t else 1f
                onProgress(ExportProgress(true, "Pre-caricamento mappe base ($d/$t)…", 0.05f + f * 0.14f))
            }

            val needOverlay = overlaySource != null && overlaySource.id != baseSource.id &&
                (if (config.animateOverlayOpacity) maxOf(config.overlayOpacityStart, config.overlayOpacityEnd) > 0.02f else config.staticOverlayOpacity > 0.02f)

            val overlayTiles = if (needOverlay && overlaySource != null) {
                onProgress(ExportProgress(true, "Pre-caricamento livello sovrapposto…", 0.20f))
                tileEngine.preloadTrackTiles(overlaySource, bbox, tileZoom, allowNet) { d, t ->
                    val f = if (t > 0) d.toFloat() / t else 1f
                    onProgress(ExportProgress(true, "Pre-caricamento overlay ($d/$t)…", 0.20f + f * 0.12f))
                }
            } else emptyMap()

            // Step 2: Decode picked photos safely downscaled
            val photoBitmaps = mutableMapOf<String, Bitmap>()
            for (pin in photoPins) {
                decodeSampledBitmap(context, Uri.parse(pin.uriString), 760)?.let {
                    photoBitmaps[pin.id] = it
                }
            }

            // Step 3: Prepare output file (private app videos dir first)
            val videoDir = File(context.filesDir, "videos").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val outFile = File(videoDir, "cairn_$stamp.mp4")

            val fps = config.fps.coerceIn(24, 30)
            val totalFrames = (config.durationSeconds.coerceIn(20, 45) * fps)
            val bitrateBps = config.bitrateMbps.coerceIn(6, 12) * 1_000_000

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }

            val activeCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec = activeCodec
            activeCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = activeCodec.createInputSurface()
            activeCodec.start()

            // NOTE: Strictly no setLocation() call on MediaMuxer -> zero GPS metadata in exported MP4
            val activeMuxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = activeMuxer
            var trackIndex = -1
            val bufferInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) activeCodec.signalEndOfInputStream()
                while (true) {
                    val outIdx = activeCodec.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) break
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = activeMuxer.addTrack(activeCodec.outputFormat)
                            activeMuxer.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val data = activeCodec.getOutputBuffer(outIdx)
                            if (data != null && bufferInfo.size > 0 && muxerStarted) {
                                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                    data.position(bufferInfo.offset)
                                    data.limit(bufferInfo.offset + bufferInfo.size)
                                    activeMuxer.writeSampleData(trackIndex, data, bufferInfo)
                                }
                            }
                            activeCodec.releaseOutputBuffer(outIdx, false)
                            if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }
            }

            // Step 4: Deterministic frame-by-frame compositing loop
            for (frameIdx in 0 until totalFrames) {
                coroutineContext.ensureActive()
                val rawT = frameIdx.toFloat() / (totalFrames - 1).coerceAtLeast(1).toFloat()

                val canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    inputSurface.lockHardwareCanvas()
                } else {
                    inputSurface.lockCanvas(null)
                }
                try {
                    ReliveFrameRenderer.renderFrame(
                        canvas = canvas,
                        width = width,
                        height = height,
                        rawT = rawT,
                        title = title,
                        activityProfile = activityProfile,
                        points = trimmedPoints,
                        stats = stats,
                        cumDistances = cumDist,
                        bbox = bbox,
                        tileZoom = tileZoom,
                        baseTiles = baseTiles,
                        overlayTiles = overlayTiles,
                        photoPins = photoPins,
                        photoBitmaps = photoBitmaps,
                        config = config
                    )
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }

                // Wait slightly for encoder buffer processing & drain output
                drainEncoder(endOfStream = false)

                if (frameIdx % 6 == 0 || frameIdx == totalFrames - 1) {
                    val encFrac = frameIdx.toFloat() / totalFrames.toFloat()
                    onProgress(
                        ExportProgress(
                            isExporting = true,
                            phaseLabel = "Codifica frame ${frameIdx + 1} / $totalFrames…",
                            fraction = 0.32f + encFrac * 0.62f
                        )
                    )
                }
            }

            onProgress(ExportProgress(true, "Finalizzazione MP4…", 0.96f))
            drainEncoder(endOfStream = true)

            activeCodec.stop()
            activeCodec.release()
            codec = null
            if (muxerStarted) {
                activeMuxer.stop()
            }
            activeMuxer.release()
            muxer = null

            // Recycle decoded photo bitmaps
            photoBitmaps.values.forEach { if (!it.isRecycled) it.recycle() }

            // Step 5: Publish cleanly to MediaStore Movies/Sentiero on API 29+ (zero broad storage perms)
            val galleryUri = saveToGalleryIfSupported(context, outFile)

            val done = ExportProgress(
                isExporting = false,
                phaseLabel = "Video MP4 pronto!",
                fraction = 1f,
                outputFilePath = outFile.absolutePath,
                outputGalleryUri = galleryUri
            )
            onProgress(done)
            Result.success(done)
        } catch (e: Exception) {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            val err = ExportProgress(
                isExporting = false,
                phaseLabel = "Errore esportazione",
                errorMessage = e.localizedMessage ?: "Impossibile codificare il video MP4"
            )
            onProgress(err)
            Result.failure(e)
        }
    }

    private fun saveToGalleryIfSupported(context: Context, sourceFile: File): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, sourceFile.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Cairn")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { inp -> inp.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri.toString()
        }.getOrNull()
    }

    fun decodeSampledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }.getOrNull()
    }
}
