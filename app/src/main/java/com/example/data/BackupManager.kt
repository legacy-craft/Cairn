package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class BackupRestoreSummary(
    val restoredTracks: Int = 0,
    val restoredViewpoints: Int = 0,
    val restoredMapSources: Int = 0,
    val restoredSettings: Boolean = false
)

object BackupManager {
    const val BACKUP_FILENAME = "cairn_backup.json"
    private const val PUBLIC_BACKUP_FILENAME = "cairn_auto_backup.json"
    private const val FORMAT_VERSION = 1

    /**
     * Zero-permission MediaStore mirror into shared Documents/Cairn/Tracks on Android 10+.
     * Survives app uninstall even when an unsigned APK cannot update-in-place.
     */
    suspend fun mirrorTrackGpxToDocuments(
        context: Context,
        title: String,
        startedAtMs: Long,
        gpxXml: String
    ) = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext
        runCatching {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startedAtMs))
            val safeTitle = title.replace(Regex("[^a-zA-Z0-9_-]"), "_").trim('_').take(40).ifBlank { "track" }
            val fileName = "cairn_${safeTitle}_$stamp.gpx"
            val relPath = "${Environment.DIRECTORY_DOCUMENTS}/Cairn/Tracks"
            upsertMediaStoreFile(
                context = context,
                relativePath = relPath,
                displayName = fileName,
                mimeType = "application/gpx+xml",
                bytes = gpxXml.toByteArray(Charsets.UTF_8)
            )
        }
    }

    /**
     * Mirrors full JSON backup (tracks, points, notes, viewpoints, custom map sources, settings)
     * into public Documents/Cairn (Android 10+) and any linked SAF backup folder.
     */
    suspend fun autoMirrorSnapshot(
        context: Context,
        db: SentieroDatabase,
        prefsStore: PreferencesStore
    ): Long? = withContext(Dispatchers.IO) {
        runCatching {
            val prefs = prefsStore.prefsFlow.first()
            val json = buildFullBackupJson(db, prefs)
            val bytes = json.toByteArray(Charsets.UTF_8)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                upsertMediaStoreFile(
                    context = context,
                    relativePath = "${Environment.DIRECTORY_DOCUMENTS}/Cairn",
                    displayName = PUBLIC_BACKUP_FILENAME,
                    mimeType = "application/json",
                    bytes = bytes
                )
            }

            prefs.backupTreeUri?.let { uriStr ->
                runCatching {
                    val treeUri = Uri.parse(uriStr)
                    writeFileToTree(context, treeUri, BACKUP_FILENAME, "application/json", bytes)
                    syncAllGpxToTree(context, db, treeUri)
                }
            }

            val now = System.currentTimeMillis()
            prefsStore.setLastBackupMs(now)
            now
        }.getOrNull()
    }

    suspend fun exportToUri(
        context: Context,
        db: SentieroDatabase,
        prefsStore: PreferencesStore,
        targetUri: Uri
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val prefs = prefsStore.prefsFlow.first()
            val tracksCount = db.trackDao().getCompletedTracks().size
            val json = buildFullBackupJson(db, prefs)
            context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Impossibile scrivere il file")
            prefsStore.setLastBackupMs(System.currentTimeMillis())
            tracksCount
        }
    }

    suspend fun syncToTreeUri(
        context: Context,
        db: SentieroDatabase,
        prefsStore: PreferencesStore,
        treeUri: Uri
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val prefs = prefsStore.prefsFlow.first()
            val tracksCount = db.trackDao().getCompletedTracks().size
            val json = buildFullBackupJson(db, prefs)
            val ok = writeFileToTree(
                context = context,
                treeUri = treeUri,
                fileName = BACKUP_FILENAME,
                mimeType = "application/json",
                bytes = json.toByteArray(Charsets.UTF_8)
            )
            if (!ok) error("Permesso cartella non valido")
            syncAllGpxToTree(context, db, treeUri)
            prefsStore.setLastBackupMs(System.currentTimeMillis())
            tracksCount
        }
    }

    suspend fun restoreFromFileUri(
        context: Context,
        db: SentieroDatabase,
        prefsStore: PreferencesStore,
        sourceUri: Uri,
        restoreSettings: Boolean = true
    ): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = context.contentResolver.openInputStream(sourceUri)?.use { it.readBytes() }
                ?: error("Impossibile leggere il file selezionato")
            restoreFromBytes(context, db, prefsStore, raw, restoreSettings)
        }
    }

    suspend fun restoreFromTreeUri(
        context: Context,
        db: SentieroDatabase,
        prefsStore: PreferencesStore,
        treeUri: Uri,
        restoreSettings: Boolean
    ): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val children = listTreeChildren(context, treeUri)
            val backupEntry = children.firstOrNull { it.name == BACKUP_FILENAME }
                ?: children.firstOrNull { it.name == PUBLIC_BACKUP_FILENAME }
                ?: children.firstOrNull { it.name.startsWith("cairn") && it.name.endsWith(".json", ignoreCase = true) }

            var summary = if (backupEntry != null) {
                val bytes = context.contentResolver.openInputStream(backupEntry.uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    restoreFromBytes(context, db, prefsStore, bytes, restoreSettings)
                } else {
                    BackupRestoreSummary()
                }
            } else {
                BackupRestoreSummary()
            }

            // Also import any standalone .gpx files present in root or Tracks/ subfolder
            val gpxFiles = mutableListOf<TreeChild>()
            gpxFiles.addAll(children.filter { !it.isDir && it.name.endsWith(".gpx", ignoreCase = true) })
            val tracksSubdir = children.firstOrNull { it.isDir && it.name.equals("Tracks", ignoreCase = true) }
            if (tracksSubdir != null) {
                gpxFiles.addAll(
                    listTreeChildren(context, treeUri, tracksSubdir.docId)
                        .filter { !it.isDir && it.name.endsWith(".gpx", ignoreCase = true) }
                )
            }
            var extraGpx = 0
            for (gpx in gpxFiles) {
                val bytes = context.contentResolver.openInputStream(gpx.uri)?.use { it.readBytes() } ?: continue
                val imported = runCatching {
                    importSingleGpxBytes(context, db, bytes, gpx.name.removeSuffix(".gpx"))
                }.getOrDefault(false)
                if (imported) extraGpx++
            }
            summary.copy(restoredTracks = summary.restoredTracks + extraGpx)
        }
    }

    private suspend fun restoreFromBytes(
        context: Context,
        db: SentieroDatabase,
        prefsStore: PreferencesStore,
        raw: ByteArray,
        restoreSettings: Boolean
    ): BackupRestoreSummary {
        val text = raw.toString(Charsets.UTF_8).trimStart()
        if (text.startsWith("{")) {
            val root = JSONObject(text)
            return restoreFromJsonObject(context, db, prefsStore, root, restoreSettings)
        }
        // Fallback: single .gpx file selected in restore dialog
        val imported = importSingleGpxBytes(context, db, raw, "Traccia ripristinata")
        return BackupRestoreSummary(restoredTracks = if (imported) 1 else 0)
    }

    private suspend fun restoreFromJsonObject(
        context: Context,
        db: SentieroDatabase,
        prefsStore: PreferencesStore,
        root: JSONObject,
        restoreSettings: Boolean
    ): BackupRestoreSummary {
        var restoredSettingsFlag = false
        if (restoreSettings && root.has("preferences")) {
            val pObj = root.getJSONObject("preferences")
            val current = prefsStore.prefsFlow.first()
            val restoredPrefs = UserMapPreferences(
                baseSourceId = pObj.optString("baseSourceId", current.baseSourceId),
                overlaySourceId = pObj.optString("overlaySourceId", current.overlaySourceId),
                overlayOpacity = pObj.optDouble("overlayOpacity", current.overlayOpacity.toDouble()).toFloat().coerceIn(0f, 1f),
                tileMode = runCatching { TileMode.valueOf(pObj.optString("tileMode", current.tileMode.name)) }.getOrDefault(current.tileMode),
                autoCacheLimitMb = pObj.optInt("autoCacheLimitMb", current.autoCacheLimitMb).coerceIn(100, 1000),
                activityProfile = ActivityProfile.fromStored(pObj.optString("activityProfile", current.activityProfile.name)),
                customIntervalSec = pObj.optInt("customIntervalSec", current.customIntervalSec).coerceIn(1, 30),
                customMinDistanceM = pObj.optInt("customMinDistanceM", current.customMinDistanceM).coerceIn(1, 50),
                hasSavedCamera = pObj.optBoolean("hasSavedCamera", current.hasSavedCamera),
                lastMapLat = pObj.optDouble("lastMapLat", current.lastMapLat),
                lastMapLon = pObj.optDouble("lastMapLon", current.lastMapLon),
                lastMapZoom = pObj.optDouble("lastMapZoom", current.lastMapZoom.toDouble()).toFloat().coerceIn(2f, 18f),
                recordCameraMode = runCatching {
                    CameraOrientationMode.valueOf(pObj.optString("recordCameraMode", current.recordCameraMode.name))
                }.getOrDefault(current.recordCameraMode),
                showGhostTracks = pObj.optBoolean("showGhostTracks", current.showGhostTracks),
                routeColorMode = runCatching {
                    RouteColorMode.valueOf(pObj.optString("routeColorMode", current.routeColorMode.name))
                }.getOrDefault(current.routeColorMode),
                warmGpsStandby = pObj.optBoolean("warmGpsStandby", current.warmGpsStandby),
                backupTreeUri = current.backupTreeUri,
                lastBackupMs = current.lastBackupMs
            )
            prefsStore.restorePreferences(restoredPrefs)
            restoredSettingsFlag = true
        }

        // Custom map sources
        var restoredSources = 0
        val existingSourceIds = db.mapSourceDao().getAll().map { it.id }.toMutableSet()
        val srcArr = root.optJSONArray("customMapSources") ?: JSONArray()
        for (i in 0 until srcArr.length()) {
            val s = srcArr.getJSONObject(i)
            val id = s.optString("id")
            if (id.isBlank()) continue
            val entity = MapSourceEntity(
                id = id,
                name = s.optString("name", id),
                type = s.optString("type", SourceType.XYZ.name),
                urlTemplate = s.optString("urlTemplate", ""),
                attribution = s.optString("attribution", ""),
                subdomains = s.optString("subdomains", ""),
                minZoom = s.optInt("minZoom", 1),
                maxZoom = s.optInt("maxZoom", 18),
                isPreset = false,
                wmsVersion = s.optString("wmsVersion", "1.3.0"),
                wmsCrs = s.optString("wmsCrs", "EPSG:3857"),
                wmsLayers = s.optString("wmsLayers", ""),
                wmsFormat = s.optString("wmsFormat", "image/png"),
                wmsTransparent = s.optBoolean("wmsTransparent", true)
            )
            if (!existingSourceIds.contains(id)) {
                restoredSources++
                existingSourceIds.add(id)
            }
            db.mapSourceDao().upsert(entity)
        }

        // Viewpoints (deduplicate by name + close coordinates)
        var restoredVps = 0
        val existingVps = db.viewpointDao().getAll().toMutableList()
        val vpArr = root.optJSONArray("viewpoints") ?: JSONArray()
        for (i in 0 until vpArr.length()) {
            val v = vpArr.getJSONObject(i)
            val name = v.optString("name", "")
            val lat = v.optDouble("lat", Double.NaN)
            val lon = v.optDouble("lon", Double.NaN)
            if (name.isBlank() || lat.isNaN() || lon.isNaN()) continue
            val dup = existingVps.any {
                it.name == name && abs(it.lat - lat) < 1e-5 && abs(it.lon - lon) < 1e-5
            }
            if (!dup) {
                val entity = ViewpointEntity(
                    name = name,
                    note = v.optString("note", ""),
                    category = v.optString("category", ViewpointCategory.PANORAMA.name),
                    lat = lat,
                    lon = lon,
                    ele = v.optDouble("ele", 0.0),
                    createdAtMs = v.optLong("createdAtMs", System.currentTimeMillis())
                )
                db.viewpointDao().insert(entity)
                existingVps.add(entity)
                restoredVps++
            }
        }

        // Tracks + points + notes
        var restoredTracks = 0
        val existingTracks = db.trackDao().getCompletedTracks().toMutableList()
        val gpxDir = File(context.filesDir, "gpx").apply { mkdirs() }
        val trArr = root.optJSONArray("tracks") ?: JSONArray()
        for (i in 0 until trArr.length()) {
            val tObj = trArr.getJSONObject(i)
            val title = tObj.optString("title", "Traccia ripristinata")
            val startedAtMs = tObj.optLong("startedAtMs", 0L)
            val ptsArr = tObj.optJSONArray("points") ?: JSONArray()
            if (ptsArr.length() < 2) continue

            val dup = existingTracks.any {
                abs(it.startedAtMs - startedAtMs) <= 2000L && it.title == title
            }
            if (dup) continue

            val pts = ArrayList<TrackPointEntity>(ptsArr.length())
            for (pIdx in 0 until ptsArr.length()) {
                val pa = ptsArr.getJSONArray(pIdx)
                pts.add(
                    TrackPointEntity(
                        trackId = 0L,
                        segmentIndex = pa.optInt(0, 0),
                        lat = pa.optDouble(1, 0.0),
                        lon = pa.optDouble(2, 0.0),
                        ele = pa.optDouble(3, 0.0),
                        timeMs = pa.optLong(4, startedAtMs),
                        speedMs = pa.optDouble(5, 0.0).toFloat(),
                        accuracyM = pa.optDouble(6, 5.0).toFloat()
                    )
                )
            }

            val profile = tObj.optString("activityProfile", ActivityProfile.HIKE.displayName)
            val gpxFile = File(gpxDir, "restored_${startedAtMs}_${i}.gpx")
            val xml = GpxCodec.buildGpxXml(title, profile, pts)
            gpxFile.writeText(xml, Charsets.UTF_8)

            val trackEntity = TrackEntity(
                title = title,
                activityProfile = profile,
                startedAtMs = startedAtMs,
                endedAtMs = tObj.optLong("endedAtMs", pts.last().timeMs),
                durationMs = tObj.optLong("durationMs", 0L),
                distanceMeters = tObj.optDouble("distanceMeters", 0.0),
                elevationGainM = tObj.optDouble("elevationGainM", 0.0),
                elevationLossM = tObj.optDouble("elevationLossM", 0.0),
                maxAltitudeM = tObj.optDouble("maxAltitudeM", 0.0),
                maxSpeedKmh = tObj.optDouble("maxSpeedKmh", 0.0),
                pointCount = pts.size,
                segmentCount = pts.map { it.segmentIndex }.distinct().size,
                gpxFilePath = gpxFile.absolutePath,
                isRecording = false,
                isDemo = tObj.optBoolean("isDemo", false)
            )
            val newId = db.trackDao().insertTrack(trackEntity)
            db.trackDao().insertPoints(pts.map { it.copy(trackId = newId) })

            val notesArr = tObj.optJSONArray("notes") ?: JSONArray()
            for (nIdx in 0 until notesArr.length()) {
                val nObj = notesArr.getJSONObject(nIdx)
                val photoStr = nObj.optString("photoUriString", "").takeIf { uri ->
                    uri.isNotBlank() && (!uri.startsWith("file://") || File(Uri.parse(uri).path.orEmpty()).exists())
                }
                db.trackNoteDao().insertNote(
                    TrackNoteEntity(
                        trackId = newId,
                        lat = nObj.optDouble("lat", 0.0),
                        lon = nObj.optDouble("lon", 0.0),
                        ele = nObj.optDouble("ele", 0.0),
                        timeMs = nObj.optLong("timeMs", startedAtMs),
                        noteText = nObj.optString("noteText", ""),
                        photoUriString = photoStr
                    )
                )
            }

            existingTracks.add(trackEntity.copy(id = newId))
            restoredTracks++
        }

        return BackupRestoreSummary(
            restoredTracks = restoredTracks,
            restoredViewpoints = restoredVps,
            restoredMapSources = restoredSources,
            restoredSettings = restoredSettingsFlag
        )
    }

    private suspend fun importSingleGpxBytes(
        context: Context,
        db: SentieroDatabase,
        bytes: ByteArray,
        fallbackName: String
    ): Boolean {
        val (title, pts) = ByteArrayInputStream(bytes).use { GpxCodec.parseGpx(it, fallbackName) }
        if (pts.size < 2) return false
        val startedAt = pts.first().timeMs
        val existing = db.trackDao().getCompletedTracks()
        if (existing.any { abs(it.startedAtMs - startedAt) <= 2000L && it.title == title }) {
            return false
        }
        val stats = GeoUtils.computeStats(pts)
        val gpxDir = File(context.filesDir, "gpx").apply { mkdirs() }
        val gpxFile = File(gpxDir, "restored_${startedAt}.gpx")
        gpxFile.writeText(GpxCodec.buildGpxXml(title, "Importata GPX", pts), Charsets.UTF_8)

        val trackId = db.trackDao().insertTrack(
            TrackEntity(
                title = title,
                activityProfile = "Importata GPX",
                startedAtMs = startedAt,
                endedAtMs = pts.last().timeMs,
                durationMs = stats.durationMs,
                distanceMeters = stats.distanceMeters,
                elevationGainM = stats.elevationGainM,
                elevationLossM = stats.elevationLossM,
                maxAltitudeM = stats.maxAltitudeM,
                maxSpeedKmh = stats.maxSpeedKmh,
                pointCount = pts.size,
                segmentCount = pts.map { it.segmentIndex }.distinct().size,
                gpxFilePath = gpxFile.absolutePath
            )
        )
        db.trackDao().insertPoints(pts.map { it.copy(trackId = trackId) })
        return true
    }

    private suspend fun buildFullBackupJson(db: SentieroDatabase, prefs: UserMapPreferences): String {
        val root = JSONObject()
        root.put("app", "Cairn")
        root.put("formatVersion", FORMAT_VERSION)
        root.put("exportedAtMs", System.currentTimeMillis())

        val prefObj = JSONObject().apply {
            put("baseSourceId", prefs.baseSourceId)
            put("overlaySourceId", prefs.overlaySourceId)
            put("overlayOpacity", prefs.overlayOpacity.toDouble())
            put("tileMode", prefs.tileMode.name)
            put("autoCacheLimitMb", prefs.autoCacheLimitMb)
            put("activityProfile", prefs.activityProfile.name)
            put("customIntervalSec", prefs.customIntervalSec)
            put("customMinDistanceM", prefs.customMinDistanceM)
            put("hasSavedCamera", prefs.hasSavedCamera)
            put("lastMapLat", prefs.lastMapLat)
            put("lastMapLon", prefs.lastMapLon)
            put("lastMapZoom", prefs.lastMapZoom.toDouble())
            put("recordCameraMode", prefs.recordCameraMode.name)
            put("showGhostTracks", prefs.showGhostTracks)
            put("routeColorMode", prefs.routeColorMode.name)
            put("warmGpsStandby", prefs.warmGpsStandby)
        }
        root.put("preferences", prefObj)

        val srcArr = JSONArray()
        db.mapSourceDao().getAll().filter { !it.isPreset }.forEach { s ->
            srcArr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("type", s.type)
                    put("urlTemplate", s.urlTemplate)
                    put("attribution", s.attribution)
                    put("subdomains", s.subdomains)
                    put("minZoom", s.minZoom)
                    put("maxZoom", s.maxZoom)
                    put("wmsVersion", s.wmsVersion)
                    put("wmsCrs", s.wmsCrs)
                    put("wmsLayers", s.wmsLayers)
                    put("wmsFormat", s.wmsFormat)
                    put("wmsTransparent", s.wmsTransparent)
                }
            )
        }
        root.put("customMapSources", srcArr)

        val vpArr = JSONArray()
        db.viewpointDao().getAll().forEach { v ->
            vpArr.put(
                JSONObject().apply {
                    put("name", v.name)
                    put("note", v.note)
                    put("category", v.category)
                    put("lat", v.lat)
                    put("lon", v.lon)
                    put("ele", v.ele)
                    put("createdAtMs", v.createdAtMs)
                }
            )
        }
        root.put("viewpoints", vpArr)

        val tracksArr = JSONArray()
        db.trackDao().getCompletedTracks().forEach { tr ->
            val pts = db.trackDao().getPointsForTrack(tr.id)
            val notes = db.trackNoteDao().getNotesForTrack(tr.id)
            val ptsArr = JSONArray()
            for (p in pts) {
                ptsArr.put(
                    JSONArray().apply {
                        put(p.segmentIndex)
                        put(p.lat)
                        put(p.lon)
                        put(p.ele)
                        put(p.timeMs)
                        put(p.speedMs.toDouble())
                        put(p.accuracyM.toDouble())
                    }
                )
            }
            val notesArr = JSONArray()
            for (n in notes) {
                notesArr.put(
                    JSONObject().apply {
                        put("lat", n.lat)
                        put("lon", n.lon)
                        put("ele", n.ele)
                        put("timeMs", n.timeMs)
                        put("noteText", n.noteText)
                        put("photoUriString", n.photoUriString ?: "")
                    }
                )
            }
            tracksArr.put(
                JSONObject().apply {
                    put("title", tr.title)
                    put("activityProfile", tr.activityProfile)
                    put("startedAtMs", tr.startedAtMs)
                    put("endedAtMs", tr.endedAtMs)
                    put("durationMs", tr.durationMs)
                    put("distanceMeters", tr.distanceMeters)
                    put("elevationGainM", tr.elevationGainM)
                    put("elevationLossM", tr.elevationLossM)
                    put("maxAltitudeM", tr.maxAltitudeM)
                    put("maxSpeedKmh", tr.maxSpeedKmh)
                    put("isDemo", tr.isDemo)
                    put("points", ptsArr)
                    put("notes", notesArr)
                }
            )
        }
        root.put("tracks", tracksArr)

        return root.toString()
    }

    private fun upsertMediaStoreFile(
        context: Context,
        relativePath: String,
        displayName: String,
        mimeType: String,
        bytes: ByteArray
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val cr = context.contentResolver
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val sel = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(displayName, "$relativePath%")
        val existingUri: Uri? = cr.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            sel,
            args,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(0)
                ContentUris.withAppendedId(collection, id)
            } else null
        }

        if (existingUri != null) {
            val overwrote = runCatching {
                cr.openOutputStream(existingUri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } != null
            }.getOrDefault(false)
            if (overwrote) return
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$relativePath/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(collection, values) ?: return
        runCatching {
            cr.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            cr.update(uri, done, null, null)
        }.onFailure {
            runCatching { cr.delete(uri, null, null) }
        }
    }

    private data class TreeChild(
        val docId: String,
        val uri: Uri,
        val name: String,
        val isDir: Boolean
    )

    private fun listTreeChildren(
        context: Context,
        treeUri: Uri,
        parentDocId: String = DocumentsContract.getTreeDocumentId(treeUri)
    ): List<TreeChild> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val out = mutableListOf<TreeChild>()
        runCatching {
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null,
                null,
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    out.add(
                        TreeChild(
                            docId = docId,
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                            name = name,
                            isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                        )
                    )
                }
            }
        }
        return out
    }

    private fun ensureSubfolder(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        folderName: String
    ): String? {
        val existing = listTreeChildren(context, treeUri, parentDocId)
            .firstOrNull { it.isDir && it.name.equals(folderName, ignoreCase = true) }
        if (existing != null) return existing.docId
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val createdUri = runCatching {
            DocumentsContract.createDocument(
                context.contentResolver,
                parentUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                folderName
            )
        }.getOrNull() ?: return null
        return runCatching { DocumentsContract.getDocumentId(createdUri) }.getOrNull()
    }

    private fun writeFileToTree(
        context: Context,
        treeUri: Uri,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        parentDocId: String = DocumentsContract.getTreeDocumentId(treeUri)
    ): Boolean {
        val cr = context.contentResolver
        val existing = listTreeChildren(context, treeUri, parentDocId)
            .firstOrNull { !it.isDir && it.name == fileName }
        if (existing != null) {
            val wrote = runCatching {
                cr.openOutputStream(existing.uri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } != null
            }.getOrDefault(false)
            if (wrote) return true
            runCatching { DocumentsContract.deleteDocument(cr, existing.uri) }
        }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val newUri = runCatching {
            DocumentsContract.createDocument(cr, parentUri, mimeType, fileName)
        }.getOrNull() ?: return false
        return runCatching {
            cr.openOutputStream(newUri, "wt")?.use { out ->
                out.write(bytes)
                out.flush()
            } != null
        }.getOrDefault(false)
    }

    private suspend fun syncAllGpxToTree(context: Context, db: SentieroDatabase, treeUri: Uri) {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val tracksDocId = ensureSubfolder(context, treeUri, rootDocId, "Tracks") ?: rootDocId
        val existingNames = listTreeChildren(context, treeUri, tracksDocId)
            .filter { !it.isDir }
            .map { it.name }
            .toSet()

        val tracks = db.trackDao().getCompletedTracks()
        for (tr in tracks) {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(tr.startedAtMs))
            val safeTitle = tr.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").trim('_').take(40).ifBlank { "track" }
            val fileName = "cairn_${safeTitle}_$stamp.gpx"
            if (existingNames.contains(fileName)) continue
            val xml = if (tr.gpxFilePath.isNotBlank() && File(tr.gpxFilePath).exists()) {
                File(tr.gpxFilePath).readText(Charsets.UTF_8)
            } else {
                val pts = db.trackDao().getPointsForTrack(tr.id)
                GpxCodec.buildGpxXml(tr.title, tr.activityProfile, pts)
            }
            writeFileToTree(
                context = context,
                treeUri = treeUri,
                fileName = fileName,
                mimeType = "application/gpx+xml",
                bytes = xml.toByteArray(Charsets.UTF_8),
                parentDocId = tracksDocId
            )
        }
    }
}
