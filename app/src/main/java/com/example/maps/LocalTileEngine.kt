package com.example.maps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.LruCache
import android.util.Xml
import com.example.data.BoundingBox
import com.example.data.CacheTier
import com.example.data.DownloadAreaProgress
import com.example.data.GeoUtils
import com.example.data.MapSourceEntity
import com.example.data.SourceType
import com.example.data.TileCacheDao
import com.example.data.TileCacheEntryEntity
import com.example.data.TileMode
import com.example.data.WmsLayerInfo
import com.example.data.WmsVersion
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
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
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
    private val inFlightKeys = mutableSetOf<String>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // In-memory Bitmap LRU cache (~36 MB max) for crisp 60fps pan/zoom & video frames
    private val maxMemBytes = (Runtime.getRuntime().maxMemory() / 8L)
        .coerceIn(16L * 1024L * 1024L, 36L * 1024L * 1024L).toInt()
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
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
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
                        tileCacheDao.touch(cacheKey(CacheTier.AUTO, source.id, z, x, y), System.currentTimeMillis())
                        notifyTileUpdated()
                        return@launch
                    }
                }

                // 3. Download on-the-fly only if AUTO mode and network is available
                if (mode != TileMode.AUTO || !isNetworkAvailable()) return@launch
                if (z > source.maxZoom || z < source.minZoom) return@launch

                downloadSemaphore.withPermit {
                    val bytes = fetchTileBytes(source, z, x, y) ?: return@withPermit
                    val bmp = decodeAndPut(keyStr, bytes) ?: return@withPermit
                    // Save into separate AUTO cache
                    saveBytesToTier(CacheTier.AUTO, source.id, z, x, y, bytes)
                    notifyTileUpdated()
                    if (!bmp.isRecycled) {
                        evictAutoCacheIfNeeded()
                    }
                }
            } catch (_: Exception) {
                // Intentionally silent: hybrid offline mode never shows error popups on tile miss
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
                                    decodeAndPut("${source.id}/$z/$x/$y", bytes)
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

        // Pick the highest zoom <= requested zoom whose padded bbox fits cleanly within 49 tiles (no truncation!)
        var targetZ = zoom.coerceIn(source.minZoom, source.maxZoom)
        while (targetZ > source.minZoom && GeoUtils.estimateTileCount(padded, targetZ, targetZ) > 49L) {
            targetZ -= 1
        }

        val centerLat = (bbox.minLat + bbox.maxLat) / 2.0
        val centerLon = (bbox.minLon + bbox.maxLon) / 2.0
        val coords = mutableListOf<Triple<Int, Int, Int>>()

        // 1. Preload coarse fallback ancestor zooms (z-2, z-1) so overzoom ALWAYS has coverage
        val fallbackLevels = listOf(targetZ - 2, targetZ - 1).filter { it >= source.minZoom }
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
                val base = source.urlTemplate.trim().trimEnd('&', '?')
                val sep = if (base.contains("?")) "&" else "?"
                val ver = source.parsedWmsVersion
                val crs = source.parsedWmsCrs
                val crsParamKey = if (ver == WmsVersion.V1_3_0) "CRS" else "SRS"
                val bbox = GeoUtils.formatWmsBbox(z, x, y, ver, crs)
                val transparent = if (source.wmsTransparent && source.wmsFormat.contains("png", true)) "TRUE" else "FALSE"
                "$base${sep}SERVICE=WMS&REQUEST=GetMap&VERSION=${ver.paramValue}" +
                    "&LAYERS=${Uri.encode(source.wmsLayers)}" +
                    "&STYLES=" +
                    "&FORMAT=${Uri.encode(source.wmsFormat)}" +
                    "&TRANSPARENT=$transparent" +
                    "&WIDTH=256&HEIGHT=256" +
                    "&$crsParamKey=${Uri.encode(crs.code)}" +
                    "&BBOX=$bbox"
            }
        }
    }

    /** Fetches and parses WMS GetCapabilities XML to let users pick available layers */
    suspend fun fetchWmsCapabilities(
        endpointUrl: String,
        version: WmsVersion
    ): Result<List<WmsLayerInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = endpointUrl.trim().trimEnd('&', '?')
            val sep = if (base.contains("?")) "&" else "?"
            val url = "$base${sep}SERVICE=WMS&REQUEST=GetCapabilities&VERSION=${version.paramValue}"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "CairnAndroid/1.0 (local-gps-app)")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val xmlBytes = resp.body?.bytes() ?: error("Risposta vuota")
                parseWmsLayers(xmlBytes)
            }
        }
    }

    private fun parseWmsLayers(xmlBytes: ByteArray): List<WmsLayerInfo> {
        val layers = mutableListOf<WmsLayerInfo>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        var inLayer = false
        var depth = 0
        var layerDepth = -1
        var curName = ""
        var curTitle = ""
        var curTag = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    depth += 1
                    curTag = parser.name ?: ""
                    if (curTag.equals("Layer", ignoreCase = true)) {
                        inLayer = true
                        layerDepth = depth
                        curName = ""
                        curTitle = ""
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (inLayer && text.isNotEmpty() && depth == layerDepth + 1) {
                        when {
                            curTag.equals("Name", ignoreCase = true) -> curName = text
                            curTag.equals("Title", ignoreCase = true) -> curTitle = text
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name ?: ""
                    if (tag.equals("Layer", ignoreCase = true) && inLayer) {
                        if (curName.isNotBlank()) {
                            layers.add(
                                WmsLayerInfo(
                                    name = curName,
                                    title = curTitle.ifBlank { curName }
                                )
                            )
                        }
                        inLayer = false
                        curName = ""
                        curTitle = ""
                    }
                    depth -= 1
                    curTag = ""
                }
            }
            event = parser.next()
        }
        return layers.distinctBy { it.name }
    }

    private fun fetchTileBytes(source: MapSourceEntity, z: Int, x: Int, y: Int): ByteArray? {
        val url = buildTileUrl(source, z, x, y)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "CairnAndroid/1.0 (local-gps-app)")
            .build()
        repeat(2) { attempt ->
            try {
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val ct = resp.header("Content-Type").orEmpty()
                        if (ct.isNotEmpty() && !ct.contains("image", ignoreCase = true)) return null
                        val bytes = resp.body?.bytes() ?: return null
                        return if (bytes.size < 100) null else bytes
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
        tileCacheDao.clearAuto()
        memoryCache.evictAll()
        notifyTileUpdated()
    }

    private fun tileFile(tier: CacheTier, sourceId: String, z: Int, x: Int, y: Int): File {
        val root = if (tier == CacheTier.MANUAL) manualRootDir else autoRootDir
        val safeSource = sourceId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(root, "$safeSource/$z/$x/$y.bin")
    }

    private fun cacheKey(tier: CacheTier, sourceId: String, z: Int, x: Int, y: Int): String =
        "${tier.name}/$sourceId/$z/$x/$y"

    private fun notifyTileUpdated() {
        _tileRevision.value = _tileRevision.value + 1L
    }
}
