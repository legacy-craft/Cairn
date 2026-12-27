package com.example.nav

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

sealed class ParsedGeoTarget {
    data class Coordinates(
        val lat: Double,
        val lon: Double,
        val label: String = ""
    ) : ParsedGeoTarget()

    data class SearchQuery(
        val query: String
    ) : ParsedGeoTarget()
}

/**
 * Pure Kotlin parser for Android map/directions links ("Come raggiungerci"):
 * - geo: URIs (coords, optional zoom, q=lat,lon(Label) or q=address)
 * - google.navigation: URIs (q=lat,lon or q=address)
 * - Google Maps web links (!3d/!4d pins, /@lat,lon, ?q=, ?query=, ?destination=, ?ll=, ?daddr=, /place/NAME/)
 * - OpenStreetMap web links (?mlat=&mlon=, #map=z/lat/lon, /directions)
 * - Short Google Maps links (maps.app.goo.gl, goo.gl/maps) detected for safe redirect resolution.
 */
object GeoLinkParser {

    private const val MAX_LABEL_LENGTH = 80
    private const val MAX_QUERY_LENGTH = 160

    private val COORD_PAIR_REGEX = Regex(
        """^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)(?:\s*\((.*)\))?\s*$"""
    )
    private val MAPS_3D4D_REGEX = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")
    private val MAPS_AT_REGEX = Regex("""/@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)(?:[,/?#]|$)""")
    private val MAPS_PLACE_NAME_REGEX = Regex("""/place/([^/]+)""")
    private val OSM_HASH_MAP_REGEX = Regex("""#map=\d+(?:\.\d+)?/(-?\d+(?:\.\d+)?)/(-?\d+(?:\.\d+)?)""")
    private val OSM_DIR_DEST_REGEX = Regex(""";\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*$""")

    private val GOOGLE_MAPS_DEDICATED_HOSTS = setOf(
        "maps.google.com",
        "maps.google.it",
        "maps.google.fr",
        "maps.google.de",
        "maps.google.es",
        "maps.google.co.uk",
        "maps.google.ch"
    )

    private val GOOGLE_MAPS_PREFIX_HOSTS = setOf(
        "google.com",
        "www.google.com",
        "google.it",
        "www.google.it",
        "google.fr",
        "www.google.fr",
        "google.de",
        "www.google.de",
        "google.es",
        "www.google.es",
        "google.co.uk",
        "www.google.co.uk",
        "google.ch",
        "www.google.ch"
    )

    private val OSM_HOSTS = setOf(
        "openstreetmap.org",
        "www.openstreetmap.org",
        "osm.org",
        "www.osm.org"
    )

    fun isGeoOrMapLink(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("geo:") || lower.startsWith("google.navigation:")) return true
        val uri = safeParseUri(trimmed) ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        val path = uri.rawPath?.lowercase(Locale.ROOT).orEmpty()

        return when {
            host in GOOGLE_MAPS_DEDICATED_HOSTS -> true
            host == "maps.app.goo.gl" -> true
            host == "goo.gl" && path.startsWith("/maps") -> true
            host in GOOGLE_MAPS_PREFIX_HOSTS && path.startsWith("/maps") -> true
            host in OSM_HOSTS -> true
            else -> false
        }
    }

    fun isShortMapLink(rawUrl: String): Boolean {
        val uri = safeParseUri(rawUrl.trim()) ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        val path = uri.rawPath?.lowercase(Locale.ROOT).orEmpty()
        return host == "maps.app.goo.gl" || (host == "goo.gl" && path.startsWith("/maps"))
    }

    fun parse(rawUrl: String): ParsedGeoTarget? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("geo:") -> parseGeoScheme(trimmed.substring(4))
            lower.startsWith("google.navigation:") -> parseGoogleNavigation(trimmed.substring(18))
            else -> parseHttpMapUrl(trimmed)
        }
    }

    private fun parseGeoScheme(ssp: String): ParsedGeoTarget? {
        val qIdx = ssp.indexOf('?')
        val coordsPart = if (qIdx >= 0) ssp.substring(0, qIdx) else ssp
        val queryPart = if (qIdx >= 0) ssp.substring(qIdx + 1) else ""
        val params = parseQueryParams(queryPart)

        val baseCoords = parseLatLon(coordsPart.substringBefore(';'))
        val qRaw = params["q"]?.trim().orEmpty()

        if (qRaw.isNotEmpty()) {
            // Check q=lat,lon or q=lat,lon(Label)
            val qCoords = parseCoordOrLabeled(qRaw)
            if (qCoords != null) return qCoords

            // geo:lat,lon?q=Place+Label -> prefer explicit non-zero base coords with label
            if (baseCoords != null && !(baseCoords.first == 0.0 && baseCoords.second == 0.0)) {
                return ParsedGeoTarget.Coordinates(
                    lat = baseCoords.first,
                    lon = baseCoords.second,
                    label = sanitizeLabel(qRaw)
                )
            }

            // geo:0,0?q=Via+Roma+1,+Firenze -> address search (reject invalid numeric coords)
            if (looksLikeNumericCoordPair(qRaw)) return null
            val cleanQuery = sanitizeQuery(qRaw)
            return if (cleanQuery.isNotEmpty()) ParsedGeoTarget.SearchQuery(cleanQuery) else null
        }

        if (baseCoords != null && !(baseCoords.first == 0.0 && baseCoords.second == 0.0)) {
            return ParsedGeoTarget.Coordinates(baseCoords.first, baseCoords.second)
        }
        return null
    }

    private fun parseGoogleNavigation(ssp: String): ParsedGeoTarget? {
        val queryPart = ssp.removePrefix("?")
        val params = parseQueryParams(queryPart)
        val qRaw = (params["q"] ?: params["daddr"] ?: params["destination"])?.trim().orEmpty()
        if (qRaw.isEmpty()) return null
        val coords = parseCoordOrLabeled(qRaw)
        if (coords != null) return coords
        if (looksLikeNumericCoordPair(qRaw)) return null
        val cleanQuery = sanitizeQuery(qRaw)
        return if (cleanQuery.isNotEmpty()) ParsedGeoTarget.SearchQuery(cleanQuery) else null
    }

    private fun parseHttpMapUrl(rawUrl: String): ParsedGeoTarget? {
        val uri = safeParseUri(rawUrl) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery.orEmpty()
        val fragment = uri.rawFragment.orEmpty()
        val params = parseQueryParams(query)

        if (host in OSM_HOSTS) {
            return parseOpenStreetMap(path, params, fragment)
        }

        if (host in GOOGLE_MAPS_DEDICATED_HOSTS || host in GOOGLE_MAPS_PREFIX_HOSTS) {
            return parseGoogleMaps(rawUrl, path, params)
        }

        return null
    }

    private fun parseOpenStreetMap(
        path: String,
        params: Map<String, String>,
        fragment: String
    ): ParsedGeoTarget? {
        val mlat = params["mlat"]?.toDoubleOrNull()
        val mlon = params["mlon"]?.toDoubleOrNull()
        if (mlat != null && mlon != null && isValidCoord(mlat, mlon)) {
            return ParsedGeoTarget.Coordinates(mlat, mlon)
        }

        val route = params["route"]
        if (!route.isNullOrBlank()) {
            val dirMatch = OSM_DIR_DEST_REGEX.find(route)
            if (dirMatch != null) {
                val lat = dirMatch.groupValues[1].toDoubleOrNull()
                val lon = dirMatch.groupValues[2].toDoubleOrNull()
                if (lat != null && lon != null && isValidCoord(lat, lon)) {
                    return ParsedGeoTarget.Coordinates(lat, lon)
                }
            }
        }

        if (fragment.isNotEmpty()) {
            val hashMatch = OSM_HASH_MAP_REGEX.find("#$fragment")
            if (hashMatch != null) {
                val lat = hashMatch.groupValues[1].toDoubleOrNull()
                val lon = hashMatch.groupValues[2].toDoubleOrNull()
                if (lat != null && lon != null && isValidCoord(lat, lon)) {
                    return ParsedGeoTarget.Coordinates(lat, lon)
                }
            }
        }

        val q = params["query"]?.trim().orEmpty()
        if (q.isNotEmpty()) {
            val coords = parseCoordOrLabeled(q)
            if (coords != null) return coords
            if (looksLikeNumericCoordPair(q)) return null
            val clean = sanitizeQuery(q)
            if (clean.isNotEmpty()) return ParsedGeoTarget.SearchQuery(clean)
        }

        if (path.startsWith("/search")) {
            val clean = sanitizeQuery(params["q"].orEmpty())
            if (clean.isNotEmpty()) return ParsedGeoTarget.SearchQuery(clean)
        }

        return null
    }

    private fun parseGoogleMaps(
        rawUrl: String,
        path: String,
        params: Map<String, String>
    ): ParsedGeoTarget? {
        val placeLabel = MAPS_PLACE_NAME_REGEX.find(path)?.groupValues?.get(1)
            ?.let { decodeComponent(it) }
            ?.let { sanitizeLabel(it) }
            .orEmpty()

        // 1. Prefer exact destination pin (!3dLAT!4dLON) over viewport center (@LAT,LON)
        val exactMatch = MAPS_3D4D_REGEX.findAll(rawUrl).lastOrNull()
        if (exactMatch != null) {
            val lat = exactMatch.groupValues[1].toDoubleOrNull()
            val lon = exactMatch.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return ParsedGeoTarget.Coordinates(lat, lon, placeLabel)
            }
        }

        // 2. Explicit coordinate or text query params (destination, daddr, query, q, ll)
        val candidateKeys = listOf("destination", "daddr", "query", "q", "ll")
        for (key in candidateKeys) {
            val value = params[key]?.trim().orEmpty()
            if (value.isEmpty()) continue
            val coords = parseCoordOrLabeled(value)
            if (coords != null) {
                return if (coords.label.isEmpty() && placeLabel.isNotEmpty()) {
                    coords.copy(label = placeLabel)
                } else {
                    coords
                }
            }
        }

        // 3. Viewport coordinates (/@lat,lon)
        val atMatch = MAPS_AT_REGEX.find(rawUrl)
        if (atMatch != null) {
            val lat = atMatch.groupValues[1].toDoubleOrNull()
            val lon = atMatch.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return ParsedGeoTarget.Coordinates(lat, lon, placeLabel)
            }
        }

        // 4. Fallback to text search query from params or /place/NAME/
        for (key in listOf("destination", "daddr", "query", "q")) {
            val value = params[key]?.trim().orEmpty()
            if (value.isNotEmpty() && !looksLikeNumericCoordPair(value)) {
                val clean = sanitizeQuery(value)
                if (clean.isNotEmpty()) return ParsedGeoTarget.SearchQuery(clean)
            }
        }

        if (placeLabel.isNotEmpty()) {
            return ParsedGeoTarget.SearchQuery(placeLabel)
        }

        return null
    }

    private fun parseCoordOrLabeled(raw: String): ParsedGeoTarget.Coordinates? {
        val normalized = raw.trim().let {
            if (it.startsWith("loc:", ignoreCase = true)) it.substring(4).trim() else it
        }
        val m = COORD_PAIR_REGEX.matchEntire(normalized) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        if (!isValidCoord(lat, lon)) return null
        val label = sanitizeLabel(m.groupValues[3])
        return ParsedGeoTarget.Coordinates(lat, lon, label)
    }

    private fun looksLikeNumericCoordPair(raw: String): Boolean {
        val normalized = raw.trim().let {
            if (it.startsWith("loc:", ignoreCase = true)) it.substring(4).trim() else it
        }
        return COORD_PAIR_REGEX.matches(normalized)
    }

    private fun parseLatLon(raw: String): Pair<Double, Double>? {
        val parts = raw.trim().split(',')
        if (parts.size != 2) return null
        val lat = parts[0].trim().toDoubleOrNull() ?: return null
        val lon = parts[1].trim().toDoubleOrNull() ?: return null
        return if (isValidCoord(lat, lon)) lat to lon else null
    }

    private fun isValidCoord(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            val key = if (eqIdx >= 0) decodeComponent(pair.substring(0, eqIdx)) else decodeComponent(pair)
            val value = if (eqIdx >= 0) decodeComponent(pair.substring(eqIdx + 1)) else ""
            val lowerKey = key.lowercase(Locale.ROOT)
            if (lowerKey.isNotEmpty() && !out.containsKey(lowerKey)) {
                out[lowerKey] = value
            }
        }
        return out
    }

    private fun decodeComponent(value: String): String = try {
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    } catch (_: IllegalArgumentException) {
        value
    }

    internal fun sanitizeLabel(raw: String): String {
        val cleaned = raw
            .replace('+', ' ')
            .replace('_', ' ')
            .filter { !it.isISOControl() }
            .replace(Regex("""\s+"""), " ")
            .trim()
        return if (cleaned.length > MAX_LABEL_LENGTH) cleaned.take(MAX_LABEL_LENGTH).trim() else cleaned
    }

    private fun sanitizeQuery(raw: String): String {
        val cleaned = raw
            .replace('+', ' ')
            .filter { !it.isISOControl() }
            .replace(Regex("""\s+"""), " ")
            .trim()
        return if (cleaned.length > MAX_QUERY_LENGTH) cleaned.take(MAX_QUERY_LENGTH).trim() else cleaned
    }

    /**
     * Unwraps Google's consent redirect URLs (e.g. consent.google.com/m?continue=...) if encountered
     * while resolving short Google Maps links.
     */
    fun unwrapGoogleConsentUrl(rawUrl: String): String? {
        val uri = safeParseUri(rawUrl) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!host.startsWith("consent.google.")) return null
        val cont = parseQueryParams(uri.rawQuery.orEmpty())["continue"]?.trim().orEmpty()
        return if (cont.isNotEmpty() && isGeoOrMapLink(cont)) cont else null
    }

    private fun safeParseUri(rawUrl: String): URI? = try {
        URI(rawUrl)
    } catch (_: Exception) {
        try {
            URI(rawUrl.replace(" ", "%20"))
        } catch (_: Exception) {
            null
        }
    }
}
