package com.example.data

import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Safely fetches GPX files opened from web links (`http://` / `https://`).
 * Validates scheme, blocks loopback/private/link-local addresses (including across DNS resolution
 * and redirects), caps download size, and verifies the payload looks like GPX XML.
 */
object RemoteGpxFetcher {
    const val MAX_GPX_BYTES = 15 * 1024 * 1024 // 15 MB
    private const val MAX_REDIRECTS = 5

    private val publicOnlyDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val resolved = Dns.SYSTEM.lookup(hostname)
            val safe = resolved.filter { isAllowedPublicAddress(it) }
            if (safe.isEmpty()) {
                throw SecurityException("Blocked non-public host")
            }
            return safe
        }
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(publicOnlyDns)
        .build()

    fun isRemoteScheme(scheme: String?): Boolean {
        val lower = scheme?.lowercase(Locale.ROOT) ?: return false
        return lower == "http" || lower == "https"
    }

    fun validateRemoteUrl(rawUrl: String): HttpUrl {
        val trimmed = rawUrl.trim()
        val parsed = trimmed.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("URL non valido")
        val scheme = parsed.scheme.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            throw SecurityException("Schema URL non supportato")
        }
        val host = parsed.host.lowercase(Locale.ROOT)
        if (host.isBlank() || host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            throw SecurityException("Host locale non consentito")
        }
        // If host is a literal IP address, validate it immediately without DNS lookup
        val literal = parseLiteralIp(host)
        if (literal != null && !isAllowedPublicAddress(literal)) {
            throw SecurityException("Indirizzo privato o locale non consentito")
        }
        return parsed
    }

    fun isAllowedPublicAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return false
        }
        return when (addr) {
            is Inet4Address -> {
                val b = addr.address
                val o1 = b[0].toInt() and 0xFF
                val o2 = b[1].toInt() and 0xFF
                // Block 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 192.0.0.0/24, 198.18.0.0/15
                if (o1 == 0) return false
                if (o1 == 100 && o2 in 64..127) return false
                if (o1 == 192 && o2 == 0) return false
                if (o1 == 198 && (o2 == 18 || o2 == 19)) return false
                true
            }
            is Inet6Address -> {
                val b = addr.address
                val first = b[0].toInt() and 0xFF
                // Block unique local fc00::/7
                if (first == 0xFC || first == 0xFD) return false
                // Block IPv4-mapped IPv6 addresses pointing to private/loopback IPv4
                if (b.sliceArray(0 until 10).all { it == 0.toByte() } &&
                    (b[10].toInt() and 0xFF) == 0xFF &&
                    (b[11].toInt() and 0xFF) == 0xFF
                ) {
                    val v4 = InetAddress.getByAddress(b.sliceArray(12 until 16))
                    return isAllowedPublicAddress(v4)
                }
                true
            }
            else -> false
        }
    }

    fun looksLikeGpxPayload(bytes: ByteArray, contentType: String?): Boolean {
        if (bytes.isEmpty()) return false
        val ct = contentType?.lowercase(Locale.ROOT).orEmpty()
        if (ct.contains("text/html")) return false
        val previewLen = minOf(bytes.size, 4096)
        val preview = String(bytes, 0, previewLen, Charsets.UTF_8).lowercase(Locale.ROOT)
        if (preview.contains("<!doctype html") || preview.contains("<html")) return false
        return preview.contains("<gpx") ||
            preview.contains("<trk") ||
            preview.contains("<rte") ||
            preview.contains("<wpt")
    }

    fun extractFallbackTitleFromUrl(rawUrl: String, defaultTitle: String): String {
        val parsed = rawUrl.toHttpUrlOrNull() ?: return defaultTitle
        val rawSegment = parsed.pathSegments.lastOrNull { it.isNotBlank() } ?: return defaultTitle
        val decoded = runCatching { URLDecoder.decode(rawSegment, "UTF-8") }.getOrDefault(rawSegment)
        val stripped = decoded
            .replace(Regex("\\.[gG][pP][xX]$"), "")
            .replace(Regex("[_\\-]+"), " ")
            .replace(Regex("[\\p{Cntrl}]"), "")
            .trim()
            .take(80)
        return stripped.ifBlank { defaultTitle }
    }

    /** Downloads and validates a remote GPX file, returning (rawBytes, fallbackTitle). */
    fun fetchGpxBytes(rawUrl: String, defaultTitle: String): Pair<ByteArray, String> {
        var current = validateRemoteUrl(rawUrl)
        val fallbackTitle = extractFallbackTitleFromUrl(rawUrl, defaultTitle)

        for (hop in 0..MAX_REDIRECTS) {
            val request = Request.Builder()
                .url(current)
                .header("Accept", "application/gpx+xml, application/xml, text/xml, application/octet-stream, */*")
                .header("User-Agent", "CairnAndroid/0.8")
                .build()

            client.newCall(request).execute().use { response ->
                if (response.code in listOf(301, 302, 303, 307, 308)) {
                    val loc = response.header("Location")
                        ?: error("Redirect senza destinazione")
                    val next = current.resolve(loc)
                        ?: error("URL di redirect non valido")
                    current = validateRemoteUrl(next.toString())
                    return@use
                }
                if (!response.isSuccessful) {
                    error("HTTP ${response.code}")
                }
                val body = response.body ?: error("Risposta vuota")
                val declaredLength = body.contentLength()
                if (declaredLength > MAX_GPX_BYTES) {
                    error("File GPX troppo grande (max 15 MB)")
                }
                val contentType = response.header("Content-Type")
                val bytes = readBounded(body.byteStream(), MAX_GPX_BYTES)
                if (!looksLikeGpxPayload(bytes, contentType)) {
                    error("Il link non restituisce un file GPX valido")
                }
                return bytes to fallbackTitle
            }
        }
        error("Troppi redirect")
    }

    /**
     * Resolves redirects for short public map links (e.g. maps.app.goo.gl, goo.gl/maps)
     * reusing the same public-only DNS and URL validation rules. Does not download response bodies.
     */
    fun resolvePublicRedirectUrl(rawUrl: String, maxHops: Int = 4): String {
        var current = validateRemoteUrl(rawUrl)
        for (hop in 0 until maxHops) {
            val request = Request.Builder()
                .url(current)
                .get()
                .header("User-Agent", "CairnAndroid/0.8")
                .build()

            var nextUrl: HttpUrl? = null
            client.newCall(request).execute().use { response ->
                if (response.code in listOf(301, 302, 303, 307, 308)) {
                    val loc = response.header("Location") ?: return current.toString()
                    val resolved = current.resolve(loc) ?: return current.toString()
                    val resolvedStr = resolved.toString()
                    val unwrapped = com.example.nav.GeoLinkParser.unwrapGoogleConsentUrl(resolvedStr)
                    if (unwrapped != null) {
                        return validateRemoteUrl(unwrapped).toString()
                    }
                    val target = validateRemoteUrl(resolvedStr)
                    // Stop right away once redirected to a full (non-short) map URL
                    if (com.example.nav.GeoLinkParser.isGeoOrMapLink(target.toString()) &&
                        !com.example.nav.GeoLinkParser.isShortMapLink(target.toString())
                    ) {
                        return target.toString()
                    }
                    nextUrl = target
                } else {
                    return current.toString()
                }
            }
            current = nextUrl ?: return current.toString()
        }
        return current.toString()
    }

    private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    error("File GPX troppo grande (max 15 MB)")
                }
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }
    }

    private fun parseLiteralIp(host: String): InetAddress? {
        val cleaned = host.removePrefix("[").removeSuffix("]")
        val isV4Literal = cleaned.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))
        val isV6Literal = cleaned.contains(":")
        if (!isV4Literal && !isV6Literal) return null
        return runCatching { InetAddress.getByName(cleaned) }.getOrNull()
    }
}
