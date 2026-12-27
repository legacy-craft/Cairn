package com.example

import com.example.data.RemoteGpxFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class RemoteGpxFetcherTest {

    @Test
    fun acceptsPublicHttpAndHttpsUrls() {
        val u1 = RemoteGpxFetcher.validateRemoteUrl("https://example.org/trails/passo-giau.gpx?dl=1")
        assertEquals("https", u1.scheme)
        val u2 = RemoteGpxFetcher.validateRemoteUrl("http://example.com/routes/loop.GPX")
        assertEquals("http", u2.scheme)
    }

    @Test(expected = SecurityException::class)
    fun blocksLocalhost() {
        RemoteGpxFetcher.validateRemoteUrl("http://localhost:8080/test.gpx")
    }

    @Test(expected = SecurityException::class)
    fun blocksLoopbackIp() {
        RemoteGpxFetcher.validateRemoteUrl("http://127.0.0.1/test.gpx")
    }

    @Test(expected = SecurityException::class)
    fun blocksPrivateLanIp() {
        RemoteGpxFetcher.validateRemoteUrl("http://192.168.1.10/test.gpx")
    }

    @Test(expected = SecurityException::class)
    fun blocksMetadataIp() {
        RemoteGpxFetcher.validateRemoteUrl("http://169.254.169.254/latest/meta-data/")
    }

    @Test(expected = IllegalArgumentException::class)
    fun blocksNonHttpScheme() {
        RemoteGpxFetcher.validateRemoteUrl("file:///etc/passwd")
    }

    @Test
    fun blocksPrivateAndLoopbackInetAddresses() {
        assertFalse(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("127.0.0.1")))
        assertFalse(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("10.0.0.5")))
        assertFalse(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("172.16.4.2")))
        assertFalse(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("192.168.0.1")))
        assertFalse(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("169.254.169.254")))
        assertFalse(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("100.64.0.1")))
        assertFalse(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("::1")))
        assertFalse(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("fc00::1")))
        assertFalse(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("::ffff:127.0.0.1")))
        assertTrue(RemoteGpxFetcher.isAllowedPublicAddress(InetAddress.getByName("93.184.216.34")))
    }

    @Test
    fun extractsCleanFallbackTitleFromUrl() {
        assertEquals(
            "Anello Passo Giau",
            RemoteGpxFetcher.extractFallbackTitleFromUrl(
                "https://example.org/tracks/Anello_Passo%20Giau.gpx?download=1",
                "Default"
            )
        )
        assertEquals(
            "Default",
            RemoteGpxFetcher.extractFallbackTitleFromUrl("not-a-url", "Default")
        )
    }

    @Test
    fun detectsValidGpxPayloadAndRejectsHtml() {
        val valid = """<?xml version="1.0"?><gpx version="1.1"><trk><trkseg><trkpt lat="46.5" lon="12.1"/></trkseg></trk></gpx>"""
            .toByteArray(Charsets.UTF_8)
        assertTrue(RemoteGpxFetcher.looksLikeGpxPayload(valid, "application/gpx+xml"))
        assertTrue(RemoteGpxFetcher.looksLikeGpxPayload(valid, "application/octet-stream"))

        val html = "<!DOCTYPE html><html><body>Login required</body></html>".toByteArray(Charsets.UTF_8)
        assertFalse(RemoteGpxFetcher.looksLikeGpxPayload(html, "text/html"))
        assertFalse(RemoteGpxFetcher.looksLikeGpxPayload(html, "application/octet-stream"))
        assertFalse(RemoteGpxFetcher.looksLikeGpxPayload(ByteArray(0), "application/gpx+xml"))
    }
}
