package com.example.maps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.LruCache
import com.example.data.BoundingBox
import com.example.data.CacheTier
import com.example.data.DownloadAreaProgress
import com.example.data.GeoUtils
import com.example.data.MapSourceEntity
import com.example.data.SourceType
import com.example.data.TileCacheDao
import com.example.data.TileCacheEntryEntity
import com.example.data.TileMode
import com.example.data.TrackPointEntity
import com.example.data.WmsCapabilitiesResult
import com.example.data.WmsLayerInfo
import com.example.data.WmsVersion
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

data class TileKey(val sourceId: String, val z: Int, val x: Int, val y: Int) {
    override fun toString(): String = "$sourceId/$z/$x/$y"
}

class LocalTileEngine(
    private val context: Context,
    private val tileCacheDao: TileCacheDao
) {
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadSemaphore = Semaphore(4) // Max 4 concurrent requests
    private val osmHostSemaphore = Semaphore(2) // Polite concurrency for OSM / CyclOSM tile servers
    private val inFlightKeys = mutableSetOf<String>()
    private val failedCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val tileRevisionCounter = AtomicLong(0L)

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // In-memory Bitmap LRU cache (~24-64 MB) so base + overlay + ancestor zoom tiles don't thrash
    private val maxMemBytes = (Runtime.getRuntime().maxMemory() / 6L)
        .coerceIn(24L * 1024L * 1024L, 64L * 1024L * 1024L).toInt()
    private val memoryCache = object : LruCache<String, Bitmap>(maxMemBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val manualRootDir = File(context.filesDir, "tiles/manual").apply { mkdirs() }
    private val autoRootDir = File(context.filesDir, "tiles/auto").apply { mkdirs() }

    // Bumps whenever a new tile becomes available so Canvas redraws smoothly
    private val _tileRevision = MutableStateFlow(0L)
    val tileRevision: StateFlow<Long> = _tileRevision.asStateFlow()

    @Volatile
    var autoCacheLimitMb: Int = 400

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun getMemoryTile(sourceId: String, z: Int, x: Int, y: Int): Bitmap? {
        return memoryCache.get("$sourceId/$z/$x/$y")
    }

    /**
     * Checks memory -> manual disk cache -> auto disk cache without hitting network.
     * Used synchronously during overzoom fallback lookups on background decode or preloads.
     */
    fun findCachedAncestor(
        sourceId: String,
        z: Int,
        x: Int,
        y: Int,
        maxLevelsUp: Int = 4
    ): Pair<Bitmap, Int>? {
        var curZ = z - 1
        var curX = x / 2
        var curY = y / 2
        var levels = 1
        while (curZ >= 1 && levels <= maxLevelsUp) {
            val mem = memoryCache.get("$sourceId/$curZ/$curX/$curY")
            if (mem != null && !mem.isRecycled) {
                return mem to levels
            }
            curZ -= 1
            curX /= 2
            curY /= 2
            levels += 1
        }
        return null
    }

    /**
     * Hybrid localtile:// loader:
     * 1. Check memory cache
     * 2. Check manual offline area disk cache
     * 3. Check auto LRU disk cache
     * 4. If missing & mode == AUTO & online -> bounded OkHttp download (max 4 concurrent, 5s timeout)
     * 5. If offline/timeout -> fail silently so Map canvas relies on overzoom
     */
    fun requestTileAsync(
        source: MapSourceEntity,
        z: Int,
        x: Int,
        y: Int,
        mode: TileMode
    ) {
        val n = 1 shl z
        if (z < 0 || x < 0 || y < 0 || x >= n || y >= n) return
        val keyStr = "${source.id}/$z/$x/$y"
        if (memoryCache.get(keyStr) != null) return
        val now = System.currentTimeMillis()
        if (now < (failedCooldownUntilMs[keyStr] ?: 0L)) return

        synchronized(inFlightKeys) {
            if (!inFlightKeys.add(keyStr)) return
        }

        engineScope.launch {
            try {
                // 1. Check manual offline tile storage
                val manualFile = tileFile(CacheTier.MANUAL, source.id, z, x, y)
                if (manualFile.exists() && manualFile.length() > 0L) {
                    decodeAndPut(keyStr, manualFile.readBytes())?.let {
                        notifyTileUpdated()
                        return@launch
                    }
                }

                // 2. Check auto on-the-fly disk cache
                val autoFile = tileFile(CacheTier.AUTO, source.id, z, x, y)
                if (autoFile.exists() && autoFile.length() > 0L) {
                    val bytes = autoFile.readBytes()
                    decodeAndPut(keyStr, bytes)?.let {
                        notifyTileUpdated()
                        tileCacheDao.touch(cacheKey(CacheTier.AUTO, source.id, z, x, y), System.currentTimeMillis())
                        return@launch
                    }
                }

                // 2b. If zoomed/panned cold, warm immediate parent tile from disk so overzoom fills in cleanly
                if (z - 1 >= source.minZoom && findCachedAncestor(source.id, z, x, y, maxLevelsUp = 2) == null) {
                    val pz = z - 1
                    val px = x / 2
                    val py = y / 2
                    val pKey = "${source.id}/$pz/$px/$py"
                    val pFile = tileFile(CacheTier.MANUAL, source.id, pz, px, py).takeIf { it.exists() && it.length() > 0L }
                        ?: tileFile(CacheTier.AUTO, source.id, pz, px, py).takeIf { it.exists() && it.length() > 0L }
                    if (pFile != null && memoryCache.get(pKey) == null) {
                        decodeAndPut(pKey, pFile.readBytes())?.let { notifyTileUpdated() }
                    }
                }

                // 3. Download on-the-fly only if AUTO mode and network is available
                if (mode != TileMode.AUTO || !isNetworkAvailable()) return@launch
                if (z > source.maxZoom || z < source.minZoom) return@launch

                val useOsmLimit = source.urlTemplate.contains("openstreetmap.org", ignoreCase = true) ||
                    source.urlTemplate.contains("openstreetmap.fr", ignoreCase = true)
                val sem = if (useOsmLimit) osmHostSemaphore else downloadSemaphore
                sem.withPermit {
                    val bytes = fetchTileBytes(source, z, x, y)
                    if (bytes == null) {
                        failedCooldownUntilMs[keyStr] = System.currentTimeMillis() + 45_000L
                        return@withPermit
                    }
                    failedCooldownUntilMs.remove(keyStr)
                    val bmp = decodeAndPut(keyStr, bytes) ?: return@withPermit
                    saveBytesToTier(CacheTier.AUTO, source.id, z, x, y, bytes)
                    notifyTileUpdated()
                    if (!bmp.isRecycled) {
                        evictAutoCacheIfNeeded()
                    }
                }
            } catch (_: Exception) {
                failedCooldownUntilMs[keyStr] = System.currentTimeMillis() + 20_000L
            } finally {
                synchronized(inFlightKeys) {
                    inFlightKeys.remove(keyStr)
                }
            }
        }
    }

    /** Blocking/suspend fetch used by Video Exporter tile pre-loader */
    suspend fun getOrFetchTileBitmap(
        source: MapSourceEntity,
        z: Int,
        x: Int,
        y: Int,
        allowNetwork: Boolean
    ): Bitmap? = withContext(Dispatchers.IO) {
        val n = 1 shl z
        if (z < 0 || x < 0 || y < 0 || x >= n || y >= n) return@withContext null
        val keyStr = "${source.id}/$z/$x/$y"
        memoryCache.get(keyStr)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        val manualFile = tileFile(CacheTier.MANUAL, source.id, z, x, y)
        if (manualFile.exists() && manualFile.length() > 0L) {
            decodeAndPut(keyStr, manualFile.readBytes())?.let { return@withContext it }
        }

        val autoFile = tileFile(CacheTier.AUTO, source.id, z, x, y)
        if (autoFile.exists() && autoFile.length() > 0L) {
            decodeAndPut(keyStr, autoFile.readBytes())?.let {
                tileCacheDao.touch(cacheKey(CacheTier.AUTO, source.id, z, x, y), System.currentTimeMillis())
                return@withContext it
            }
        }

        if (!allowNetwork || !isNetworkAvailable()) return@withContext null
        return@withContext downloadSemaphore.withPermit {
            val bytes = fetchTileBytes(source, z, x, y) ?: return@withPermit null
            val bmp = decodeAndPut(keyStr, bytes) ?: return@withPermit null
            saveBytesToTier(CacheTier.AUTO, source.id, z, x, y, bytes)
            bmp
        }
    }

    /** Downloads a user-selected map area into the MANUAL offline tier with progress & cancel */
    suspend fun downloadAreaToManual(
        source: MapSourceEntity,
        bbox: BoundingBox,
        minZoom: Int,
        maxZoom: Int,
        onProgress: (DownloadAreaProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        val clampedMin = minZoom.coerceIn(source.minZoom, source.maxZoom)
        val clampedMax = maxZoom.coerceIn(clampedMin, source.maxZoom)

        val coords = mutableListOf<Triple<Int, Int, Int>>()
        for (z in clampedMin..clampedMax) {
            val (x1, y1) = GeoUtils.latLonToTileXY(bbox.maxLat, bbox.minLon, z)
            val (x2, y2) = GeoUtils.latLonToTileXY(bbox.minLat, bbox.maxLon, z)
            for (x in min(x1, x2)..max(x1, x2)) {
                for (y in min(y1, y2)..max(y1, y2)) {
                    coords.add(Triple(z, x, y))
                }
            }
        }
        downloadCoordsToManual(source, coords, onProgress)
    }

    /** Downloads a buffered corridor along a route or track into the protected MANUAL offline tier */
    suspend fun downloadCorridorToManual(
        source: MapSourceEntity,
        points: List<Pair<Double, Double>>,
        bufferMeters: Double,
        minZoom: Int,
        maxZoom: Int,
        onProgress: (DownloadAreaProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        val clampedMin = minZoom.coerceIn(source.minZoom, source.maxZoom)
        val clampedMax = maxZoom.coerceIn(clampedMin, source.maxZoom)
        val (coords, _) = GeoUtils.computeCorridorTiles(points, bufferMeters, clampedMin, clampedMax)
        downloadCoordsToManual(source, coords, onProgress)
    }

    private suspend fun downloadCoordsToManual(
        source: MapSourceEntity,
        coords: List<Triple<Int, Int, Int>>,
        onProgress: (DownloadAreaProgress) -> Unit
    ) {
        val total = coords.size
        val done = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val totalBytes = AtomicLong(0L)

        onProgress(
            DownloadAreaProgress(
                isRunning = true,
                doneTiles = 0,
                totalTiles = total,
                downloadedBytes = 0L,
                sourceName = source.name
            )
        )

        try {
            coroutineScope {
                coords.chunked(8).forEach { chunk ->
                    chunk.map { (z, x, y) ->
                        async {
                            val file = tileFile(CacheTier.MANUAL, source.id, z, x, y)
                            if (file.exists() && file.length() > 0L) {
                                totalBytes.addAndGet(file.length())
                                done.incrementAndGet()
                                return@async
                            }
                            downloadSemaphore.withPermit {
                                val bytes = fetchTileBytes(source, z, x, y)
                                if (bytes != null) {
                                    saveBytesToTier(CacheTier.MANUAL, source.id, z, x, y, bytes)
                                    totalBytes.addAndGet(bytes.size.toLong())
                                } else {
                                    failed.incrementAndGet()
                                }
                                val d = done.incrementAndGet()
                                if (d % 3 == 0 || d == total) {
                                    onProgress(
                                        DownloadAreaProgress(
                                            isRunning = true,
                                            doneTiles = d,
                                            totalTiles = total,
                                            downloadedBytes = totalBytes.get(),
                                            failedTiles = failed.get(),
                                            sourceName = source.name
                                        )
                                    )
                                }
                            }
                        }
                    }.awaitAll()
                }
            }
            notifyTileUpdated()
            onProgress(
                DownloadAreaProgress(
                    isRunning = false,
                    doneTiles = total,
                    totalTiles = total,
                    downloadedBytes = totalBytes.get(),
                    failedTiles = failed.get(),
                    sourceName = source.name,
                    completed = true
                )
            )
        } catch (ce: CancellationException) {
            onProgress(
                DownloadAreaProgress(
                    isRunning = false,
                    doneTiles = done.get(),
                    totalTiles = total,
                    downloadedBytes = totalBytes.get(),
                    failedTiles = failed.get(),
                    sourceName = source.name,
                    cancelled = true
                )
            )
            throw ce
        }
    }

    /**
     * Pre-loads a padded bounding box PLUS coarse parent zooms (z-1, z-2) for deterministic
     * video frame rendering so panning/POV rotation never flashes missing black tiles.
     */
    suspend fun preloadTrackTiles(
        source: MapSourceEntity,
        bbox: BoundingBox,
        zoom: Int,
        allowNetwork: Boolean,
        trackPoints: List<TrackPointEntity> = emptyList(),
        overviewZoom: Float? = null,
        viewportAspect: Float = 9f / 16f,
        onProgress: (Int, Int) -> Unit
    ): Map<String, Bitmap> = withContext(Dispatchers.IO) {
        // Expand bbox by 35% margin so diagonal POV rotation and overview frames stay covered
        val latPad = ((bbox.maxLat - bbox.minLat) * 0.35).coerceAtLeast(0.008)
        val lonPad = ((bbox.maxLon - bbox.minLon) * 0.35).coerceAtLeast(0.010)
        val padded = BoundingBox(
            minLat = (bbox.minLat - latPad).coerceAtLeast(-85.0),
            minLon = (bbox.minLon - lonPad).coerceAtLeast(-180.0),
            maxLat = (bbox.maxLat + latPad).coerceAtMost(85.0),
            maxLon = (bbox.maxLon + lonPad).coerceAtMost(180.0)
        )

        val centerLat = (bbox.minLat + bbox.maxLat) / 2.0
        val centerLon = (bbox.minLon + bbox.maxLon) / 2.0
        val coords = mutableListOf<Triple<Int, Int, Int>>()

        // 0. Compute full aspect-aware viewport coverage bbox for closing overview + 3D tilt/orbit
        //    so the entire frame (16:9, 1:1, or 9:16) is filled edge-to-edge with zero empty grid voids.
        val ovZ = (overviewZoom ?: zoom.toFloat()).coerceIn(3.5f, 16.5f)
        val safeAspect = viewportAspect.coerceIn(0.45f, 2.2f).toDouble()
        val refW = if (safeAspect >= 1.0) 1080.0 * safeAspect else 1080.0
        val refH = if (safeAspect >= 1.0) 1080.0 else 1080.0 / safeAspect
        val ovWorldPx = 256.0 * Math.pow(2.0, ovZ.toDouble())
        val (cWx, cWy) = GeoUtils.latLonToWorldNormalized(centerLat, centerLon)
        val halfSpanX = (refW / ovWorldPx) * 0.82
        val halfSpanY = (refH / ovWorldPx) * 0.82
        val (nwLat, nwLon) = GeoUtils.worldNormalizedToLatLon(
            (cWx - halfSpanX).coerceIn(0.0001, 0.9999),
            (cWy - halfSpanY).coerceIn(0.0001, 0.9999)
        )
        val (seLat, seLon) = GeoUtils.worldNormalizedToLatLon(
            (cWx + halfSpanX).coerceIn(0.0001, 0.9999),
            (cWy + halfSpanY).coerceIn(0.0001, 0.9999)
        )
        val overviewViewportBbox = BoundingBox(
            minLat = min(nwLat, seLat).coerceAtLeast(-85.0),
            minLon = min(nwLon, seLon).coerceAtLeast(-180.0),
            maxLat = max(nwLat, seLat).coerceAtMost(85.0),
            maxLon = max(nwLon, seLon).coerceAtMost(180.0)
        )

        var ovCoverZ = kotlin.math.floor(ovZ).toInt().coerceIn(maxOf(4, source.minZoom), source.maxZoom)
        while (ovCoverZ > maxOf(4, source.minZoom) && GeoUtils.estimateTileCount(overviewViewportBbox, ovCoverZ, ovCoverZ) > 40L) {
            ovCoverZ -= 1
        }
        val ovFallbackMinZ = (ovCoverZ - 1).coerceAtLeast(maxOf(4, source.minZoom))
        for (fz in ovFallbackMinZ..ovCoverZ) {
            val (fx1, fy1) = GeoUtils.latLonToTileXY(overviewViewportBbox.maxLat, overviewViewportBbox.minLon, fz)
            val (fx2, fy2) = GeoUtils.latLonToTileXY(overviewViewportBbox.minLat, overviewViewportBbox.maxLon, fz)
            for (x in min(fx1, fx2)..max(fx1, fx2)) {
                for (y in min(fy1, fy2)..max(fy1, fy2)) {
                    coords.add(Triple(fz, x, y))
                }
            }
        }

        // Pick the highest zoom <= requested zoom whose padded bbox fits cleanly within 49 tiles (no truncation!)
        var targetZ = zoom.coerceIn(source.minZoom, source.maxZoom)
        while (targetZ > source.minZoom && GeoUtils.estimateTileCount(padded, targetZ, targetZ) > 49L) {
            targetZ -= 1
        }

        // 1. Preload coarse fallback ancestor zooms (z-3..z-1) around the padded track bbox
        val minFallbackZ = (targetZ - 3).coerceAtLeast(maxOf(4, source.minZoom))
        val fallbackLevels = (minFallbackZ until targetZ).toList()
        for (fz in fallbackLevels) {
            val (fx1, fy1) = GeoUtils.latLonToTileXY(padded.maxLat, padded.minLon, fz)
            val (fx2, fy2) = GeoUtils.latLonToTileXY(padded.minLat, padded.maxLon, fz)
            for (x in min(fx1, fx2)..max(fx1, fx2)) {
                for (y in min(fy1, fy2)..max(fy1, fy2)) {
                    coords.add(Triple(fz, x, y))
                }
            }
        }

        // 2. Preload full target zoom sorted from route center outward
        val (x1, y1) = GeoUtils.latLonToTileXY(padded.maxLat, padded.minLon, targetZ)
        val (x2, y2) = GeoUtils.latLonToTileXY(padded.minLat, padded.maxLon, targetZ)
        val (cxTile, cyTile) = GeoUtils.latLonToTileXY(centerLat, centerLon, targetZ)
        val targetCoords = mutableListOf<Triple<Int, Int, Int>>()
        for (x in min(x1, x2)..max(x1, x2)) {
            for (y in min(y1, y2)..max(y1, y2)) {
                targetCoords.add(Triple(targetZ, x, y))
            }
        }
        targetCoords.sortBy { (_, tx, ty) ->
            val dx = tx - cxTile
            val dy = ty - cyTile
            dx * dx + dy * dy
        }
        coords.addAll(targetCoords)

        // 3. Preload crisp higher-zoom corridor tiles right along the route for sharp follow-camera rendering
        val maxCorridorZ = min(16, source.maxZoom)
        if (trackPoints.size >= 2 && targetZ < maxCorridorZ) {
            val desiredFollowZ = maxOf(targetZ + 2, zoom).coerceIn(targetZ + 1, maxCorridorZ)
            for (fz in desiredFollowZ downTo (targetZ + 1)) {
                val nTiles = 1 shl fz
                val corridorSet = LinkedHashSet<Triple<Int, Int, Int>>()
                val stride = (trackPoints.size / 140).coerceAtLeast(1)
                var idx = 0
                while (idx < trackPoints.size) {
                    val pt = trackPoints[idx]
                    val (tx, ty) = GeoUtils.latLonToTileXY(pt.lat, pt.lon, fz)
                    for (dx in -1..1) {
                        for (dy in -1..1) {
                            val nx = (tx + dx).coerceIn(0, nTiles - 1)
                            val ny = (ty + dy).coerceIn(0, nTiles - 1)
                            corridorSet.add(Triple(fz, nx, ny))
                        }
                    }
                    if (corridorSet.size > 112) break
                    if (idx == trackPoints.lastIndex) break
                    idx = (idx + stride).coerceAtMost(trackPoints.lastIndex)
                }
                if (corridorSet.size <= 112) {
                    coords.addAll(corridorSet)
                    break
                }
            }
        }

        val uniqueCoords = coords.distinct()
        val result = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
        val done = AtomicInteger(0)
        onProgress(0, uniqueCoords.size)

        coroutineScope {
            uniqueCoords.map { (z, x, y) ->
                async {
                    val bmp = getOrFetchTileBitmap(source, z, x, y, allowNetwork)
                    if (bmp != null && !bmp.isRecycled) {
                        result["$z/$x/$y"] = bmp
                    }
                    onProgress(done.incrementAndGet(), uniqueCoords.size)
                }
            }.awaitAll()
        }
        result
    }

    /** Builds either an XYZ tile URL or a standard WMS GetMap URL with correct axis ordering */
    fun sanitizeWmsBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val qIdx = trimmed.indexOf('?')
        if (qIdx < 0) return trimmed.trimEnd('&', '?')
        val hostAndPath = trimmed.substring(0, qIdx)
        val queryStr = trimmed.substring(qIdx + 1).trimEnd('&', '?')
        val preservedParams = queryStr.split("&").filter { param ->
            val key = param.substringBefore("=").trim().uppercase(java.util.Locale.US)
            key !in setOf("SERVICE", "REQUEST", "VERSION", "LAYERS", "STYLES", "FORMAT", "BBOX", "WIDTH", "HEIGHT", "CRS", "SRS", "TRANSPARENT") && key.isNotEmpty()
        }
        return if (preservedParams.isEmpty()) hostAndPath else "$hostAndPath?${preservedParams.joinToString("&")}"
    }

    companion object {
        fun hasThunderforestApiKey(): Boolean = false
    }

    /** Builds either an XYZ tile URL or a standard WMS GetMap URL with correct axis ordering */
    fun buildTileUrl(source: MapSourceEntity, z: Int, x: Int, y: Int): String {
        return when (source.sourceType) {
            SourceType.XYZ -> {
                val subs = source.subdomains.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val sub = if (subs.isNotEmpty()) subs[(x + y) % subs.size] else ""
                source.urlTemplate
                    .replace("{s}", sub)
                    .replace("{z}", z.toString())
                    .replace("{x}", x.toString())
                    .replace("{y}", y.toString())
            }
            SourceType.WMS -> {
                val base = sanitizeWmsBaseUrl(source.urlTemplate)
                val sep = if (base.contains("?")) "&" else "?"
                val ver = source.parsedWmsVersion
                val crs = source.parsedWmsCrs
                val crsParamKey = if (ver == WmsVersion.V1_3_0) "CRS" else "SRS"
                val bbox = GeoUtils.formatWmsBbox(z, x, y, ver, crs)
                val transparent = if (source.wmsTransparent && source.wmsFormat.contains("png", true)) "TRUE" else "FALSE"
                val fmt = if (source.wmsFormat.isBlank()) "image/png" else source.wmsFormat.trim()
                val layers = source.wmsLayers.trim()
                "$base${sep}SERVICE=WMS&REQUEST=GetMap&VERSION=${ver.paramValue}" +
                    "&LAYERS=$layers" +
                    "&STYLES=" +
                    "&FORMAT=$fmt" +
                    "&TRANSPARENT=$transparent" +
                    "&WIDTH=256&HEIGHT=256" +
                    "&$crsParamKey=${crs.code}" +
                    "&BBOX=$bbox"
            }
        }
    }

    /** Fetches and parses WMS GetCapabilities XML to let users pick available layers and auto-discover endpoints */
    suspend fun fetchWmsCapabilities(
        endpointUrl: String,
        version: WmsVersion
    ): Result<WmsCapabilitiesResult> = withContext(Dispatchers.IO) {
        runCatching {
            val base = sanitizeWmsBaseUrl(endpointUrl)
            val sep = if (base.contains("?")) "&" else "?"
            val url = "$base${sep}SERVICE=WMS&REQUEST=GetCapabilities&VERSION=${version.paramValue}"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "CairnAndroid/1.0 (local-gps-app)")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val xmlBytes = resp.body?.bytes() ?: error("Risposta vuota")
                parseWmsCapabilities(xmlBytes)
            }
        }
    }

    private fun parseWmsCapabilities(xmlBytes: ByteArray): WmsCapabilitiesResult {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            isExpandEntityReferences = false
            try {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            } catch (_: Exception) {
            }
            try {
                setFeature("http://xml.org/sax/features/external-general-entities", false)
            } catch (_: Exception) {
            }
            try {
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            } catch (_: Exception) {
            }
            try {
                setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            } catch (_: Exception) {
            }
        }
        val builder = factory.newDocumentBuilder()
        val doc = builder.parse(ByteArrayInputStream(xmlBytes))

        // 1. Service Title
        var serviceTitle = ""
        val serviceNodes = doc.getElementsByTagName("Service")
        if (serviceNodes.length > 0) {
            val sEl = serviceNodes.item(0) as? Element
            val titleNode = sEl?.getElementsByTagName("Title")?.item(0)
            serviceTitle = titleNode?.textContent?.trim().orEmpty()
        }

        // 2. GetMap OnlineResource URL
        var suggestedGetMapUrl: String? = null
        val getMapNodes = doc.getElementsByTagName("GetMap")
        if (getMapNodes.length > 0) {
            val gmEl = getMapNodes.item(0) as? Element
            val resNodes = gmEl?.getElementsByTagName("OnlineResource")
            if (resNodes != null && resNodes.length > 0) {
                val resEl = resNodes.item(0) as? Element
                val href = resEl?.getAttribute("xlink:href")?.ifBlank { null }
                    ?: resEl?.getAttribute("href")?.ifBlank { null }
                if (!href.isNullOrBlank()) {
                    suggestedGetMapUrl = href.trim()
                }
            }
        }

        // 3. Supported Formats
        val formats = mutableListOf<String>()
        if (getMapNodes.length > 0) {
            val gmEl = getMapNodes.item(0) as? Element
            val fmtNodes = gmEl?.getElementsByTagName("Format")
            if (fmtNodes != null) {
                for (i in 0 until fmtNodes.length) {
                    val fmt = fmtNodes.item(i)?.textContent?.trim().orEmpty()
                    if (fmt.startsWith("image/", ignoreCase = true)) {
                        formats.add(fmt)
                    }
                }
            }
        }

        // 4. Layers (find all Layer tags, extract immediate Name, Title, Abstract)
        val layers = mutableListOf<WmsLayerInfo>()
        val layerNodes = doc.getElementsByTagName("Layer")
        for (i in 0 until layerNodes.length) {
            val node = layerNodes.item(i) as? Element ?: continue
            var name = ""
            var title = ""
            var abstractText = ""
            val children = node.childNodes
            for (j in 0 until children.length) {
                val child = children.item(j)
                if (child.nodeType == Node.ELEMENT_NODE) {
                    val el = child as Element
                    val tagName = el.localName ?: el.tagName
                    when {
                        tagName.equals("Name", ignoreCase = true) -> name = el.textContent.trim()
                        tagName.equals("Title", ignoreCase = true) -> title = el.textContent.trim()
                        tagName.equals("Abstract", ignoreCase = true) -> abstractText = el.textContent.trim()
                    }
                }
            }
            if (name.isNotBlank()) {
                layers.add(
                    WmsLayerInfo(
                        name = name,
                        title = title.ifBlank { name },
                        abstractText = abstractText
                    )
                )
            }
        }

        return WmsCapabilitiesResult(
            layers = layers.distinctBy { it.name },
            suggestedGetMapUrl = suggestedGetMapUrl,
            serviceTitle = serviceTitle,
            supportedFormats = formats.distinct()
        )
    }

    private fun fetchTileBytes(source: MapSourceEntity, z: Int, x: Int, y: Int): ByteArray? {
        val url = buildTileUrl(source, z, x, y)
        if (url.contains("thunderforest.com", ignoreCase = true) &&
            !url.contains("apikey=", ignoreCase = true)
        ) {
            return null
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "CairnAndroid/1.0 (local-gps-app)")
            .header("Accept", "image/*,*/*;q=0.8")
            .build()
        repeat(2) { attempt ->
            try {
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val ct = resp.header("Content-Type").orEmpty()
                        if (ct.isNotEmpty() && !ct.contains("image", ignoreCase = true)) return null
                        val bytes = resp.body?.bytes() ?: return null
                        return if (bytes.size < 32) null else bytes
                    }
                    if (resp.code in 400..499 && resp.code != 429) return null
                }
            } catch (_: Exception) {
                if (attempt == 1) return null
            }
        }
        return null
    }

    private fun decodeAndPut(key: String, bytes: ByteArray): Bitmap? {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        memoryCache.put(key, bmp)
        return bmp
    }

    private suspend fun saveBytesToTier(
        tier: CacheTier,
        sourceId: String,
        z: Int,
        x: Int,
        y: Int,
        bytes: ByteArray
    ) {
        val file = tileFile(tier, sourceId, z, x, y)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        tileCacheDao.upsert(
            TileCacheEntryEntity(
                cacheKey = cacheKey(tier, sourceId, z, x, y),
                sourceId = sourceId,
                tier = tier.name,
                z = z,
                x = x,
                y = y,
                filePath = file.absolutePath,
                sizeBytes = bytes.size.toLong(),
                lastAccessMs = System.currentTimeMillis()
            )
        )
    }

    private suspend fun evictAutoCacheIfNeeded() {
        val limitBytes = autoCacheLimitMb.toLong() * 1024L * 1024L
        var total = tileCacheDao.getAutoTotalBytes()
        if (total <= limitBytes) return
        val targetBytes = (limitBytes * 0.85).toLong()
        while (total > targetBytes) {
            val oldest = tileCacheDao.getOldestAutoEntries(100)
            if (oldest.isEmpty()) break
            val keys = mutableListOf<String>()
            for (e in oldest) {
                File(e.filePath).delete()
                keys.add(e.cacheKey)
                total -= e.sizeBytes
                if (total <= targetBytes) break
            }
            tileCacheDao.deleteByKeys(keys)
        }
    }

    suspend fun clearSourceCache(sourceId: String, tier: CacheTier? = null) = withContext(Dispatchers.IO) {
        val paths = when (tier) {
            null -> tileCacheDao.getAllPathsForSource(sourceId)
            else -> tileCacheDao.getPathsForSourceAndTier(sourceId, tier.name)
        }
        paths.forEach { File(it).delete() }
        val safeSource = sourceId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        when (tier) {
            CacheTier.AUTO -> File(autoRootDir, safeSource).deleteRecursively()
            CacheTier.MANUAL -> File(manualRootDir, safeSource).deleteRecursively()
            null -> {
                File(autoRootDir, safeSource).deleteRecursively()
                File(manualRootDir, safeSource).deleteRecursively()
            }
        }
        if (tier == null) {
            tileCacheDao.deleteAllForSource(sourceId)
        } else {
            tileCacheDao.deleteForSourceAndTier(sourceId, tier.name)
        }
        // Drop matching in-memory tiles
        memoryCache.snapshot().keys.filter { it.startsWith("$sourceId/") }.forEach {
            memoryCache.remove(it)
        }
        notifyTileUpdated()
    }

    suspend fun clearAllAutoCache() = withContext(Dispatchers.IO) {
        val paths = tileCacheDao.getAllAutoPaths()
        paths.forEach { File(it).delete() }
        purgeDirContents(autoRootDir)
        tileCacheDao.clearAuto()
        memoryCache.evictAll()
        notifyTileUpdated()
    }

    suspend fun clearAllMapCache() = withContext(Dispatchers.IO) {
        val paths = tileCacheDao.getAllPaths()
        paths.forEach { File(it).delete() }
        purgeDirContents(autoRootDir)
        purgeDirContents(manualRootDir)
        tileCacheDao.clearAll()
        memoryCache.evictAll()
        notifyTileUpdated()
    }

    private fun purgeDirContents(dir: File) {
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) child.deleteRecursively() else child.delete()
        }
    }

    private fun tileFile(tier: CacheTier, sourceId: String, z: Int, x: Int, y: Int): File {
        val root = if (tier == CacheTier.MANUAL) manualRootDir else autoRootDir
        val safeSource = sourceId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(root, "$safeSource/$z/$x/$y.bin")
    }

    private fun cacheKey(tier: CacheTier, sourceId: String, z: Int, x: Int, y: Int): String =
        "${tier.name}/$sourceId/$z/$x/$y"

    private fun notifyTileUpdated() {
        _tileRevision.value = tileRevisionCounter.incrementAndGet()
    }
}
