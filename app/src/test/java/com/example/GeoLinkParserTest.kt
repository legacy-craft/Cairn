package com.example

import com.example.nav.GeoLinkParser
import com.example.nav.ParsedGeoTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoLinkParserTest {

    @Test
    fun `isGeoOrMapLink recognizes supported schemes and hosts`() {
        assertTrue(GeoLinkParser.isGeoOrMapLink("geo:46.5405,12.1357"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("geo:0,0?q=Via Roma 1, Firenze"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("google.navigation:q=46.5405,12.1357"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("https://maps.google.com/?q=46.5405,12.1357"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("https://maps.google.it/maps?daddr=43.7696,11.2558"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("https://www.google.com/maps/dir/?api=1&destination=43.7696,11.2558"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("https://www.google.it/maps/place/Rifugio+Lagazuoi/@46.527,12.008,16z"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("https://maps.app.goo.gl/abc123XYZ"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("https://goo.gl/maps/abc123XYZ"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("https://www.openstreetmap.org/?mlat=46.54&mlon=12.13#map=15/46.54/12.13"))
        assertTrue(GeoLinkParser.isGeoOrMapLink("https://osm.org/go/0IrY8"))
    }

    @Test
    fun `isGeoOrMapLink rejects ordinary websites and non-map google pages`() {
        assertFalse(GeoLinkParser.isGeoOrMapLink("https://example.com/contact"))
        assertFalse(GeoLinkParser.isGeoOrMapLink("https://www.google.com/search?q=rifugio"))
        assertFalse(GeoLinkParser.isGeoOrMapLink("https://example.com/route.gpx"))
        assertFalse(GeoLinkParser.isGeoOrMapLink("ftp://maps.google.com/?q=46.5,12.1"))
    }

    @Test
    fun `isShortMapLink identifies short google maps links only`() {
        assertTrue(GeoLinkParser.isShortMapLink("https://maps.app.goo.gl/xyz789"))
        assertTrue(GeoLinkParser.isShortMapLink("https://goo.gl/maps/xyz789"))
        assertFalse(GeoLinkParser.isShortMapLink("https://www.google.com/maps/@46.5,12.1,14z"))
    }

    @Test
    fun `parses geo uri variants accurately`() {
        val plain = GeoLinkParser.parse("geo:46.5405,12.1357?z=15") as ParsedGeoTarget.Coordinates
        assertEquals(46.5405, plain.lat, 1e-6)
        assertEquals(12.1357, plain.lon, 1e-6)
        assertEquals("", plain.label)

        val labeledQuery = GeoLinkParser.parse("geo:46.5405,12.1357?q=Cortina+d%27Ampezzo") as ParsedGeoTarget.Coordinates
        assertEquals(46.5405, labeledQuery.lat, 1e-6)
        assertEquals(12.1357, labeledQuery.lon, 1e-6)
        assertEquals("Cortina d'Ampezzo", labeledQuery.label)

        val zeroWithCoords = GeoLinkParser.parse("geo:0,0?q=46.5271,12.0082(Rifugio+Lagazuoi)") as ParsedGeoTarget.Coordinates
        assertEquals(46.5271, zeroWithCoords.lat, 1e-6)
        assertEquals(12.0082, zeroWithCoords.lon, 1e-6)
        assertEquals("Rifugio Lagazuoi", zeroWithCoords.label)

        val locPrefix = GeoLinkParser.parse("geo:0,0?q=loc:43.7696,11.2558(Firenze)") as ParsedGeoTarget.Coordinates
        assertEquals(43.7696, locPrefix.lat, 1e-6)
        assertEquals(11.2558, locPrefix.lon, 1e-6)
        assertEquals("Firenze", locPrefix.label)

        val address = GeoLinkParser.parse("geo:0,0?q=Via Roma 1, Firenze") as ParsedGeoTarget.SearchQuery
        assertEquals("Via Roma 1, Firenze", address.query)
    }

    @Test
    fun `parses google navigation uris`() {
        val coords = GeoLinkParser.parse("google.navigation:q=43.7966,10.8054&mode=w") as ParsedGeoTarget.Coordinates
        assertEquals(43.7966, coords.lat, 1e-6)
        assertEquals(10.8054, coords.lon, 1e-6)

        val addr = GeoLinkParser.parse("google.navigation:q=Piazza+del+Duomo,+Firenze") as ParsedGeoTarget.SearchQuery
        assertEquals("Piazza del Duomo, Firenze", addr.query)
    }

    @Test
    fun `parses google maps urls preferring exact 3d4d pin over viewport`() {
        val url = "https://www.google.com/maps/place/Rifugio+Nuvolau/@46.5010,12.0400,15z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d46.4955!4d12.0456"
        val parsed = GeoLinkParser.parse(url) as ParsedGeoTarget.Coordinates
        assertEquals(46.4955, parsed.lat, 1e-6)
        assertEquals(12.0456, parsed.lon, 1e-6)
        assertEquals("Rifugio Nuvolau", parsed.label)

        val dirCoords = GeoLinkParser.parse("https://www.google.com/maps/dir/?api=1&destination=43.7696%2C11.2558") as ParsedGeoTarget.Coordinates
        assertEquals(43.7696, dirCoords.lat, 1e-6)
        assertEquals(11.2558, dirCoords.lon, 1e-6)

        val dirQuery = GeoLinkParser.parse("https://www.google.com/maps/search/?api=1&query=Passo+Giau") as ParsedGeoTarget.SearchQuery
        assertEquals("Passo Giau", dirQuery.query)

        val viewportOnly = GeoLinkParser.parse("https://www.google.it/maps/@45.4642,9.1900,14z") as ParsedGeoTarget.Coordinates
        assertEquals(45.4642, viewportOnly.lat, 1e-6)
        assertEquals(9.1900, viewportOnly.lon, 1e-6)
    }

    @Test
    fun `parses openstreetmap urls`() {
        val marker = GeoLinkParser.parse("https://www.openstreetmap.org/?mlat=46.5405&mlon=12.1357#map=16/46.5000/12.1000") as ParsedGeoTarget.Coordinates
        assertEquals(46.5405, marker.lat, 1e-6)
        assertEquals(12.1357, marker.lon, 1e-6)

        val hashOnly = GeoLinkParser.parse("https://www.openstreetmap.org/#map=14/43.7696/11.2558") as ParsedGeoTarget.Coordinates
        assertEquals(43.7696, hashOnly.lat, 1e-6)
        assertEquals(11.2558, hashOnly.lon, 1e-6)

        val dirs = GeoLinkParser.parse("https://www.openstreetmap.org/directions?engine=fossgis_osrm_car&route=%3B43.7696%2C11.2558") as ParsedGeoTarget.Coordinates
        assertEquals(43.7696, dirs.lat, 1e-6)
        assertEquals(11.2558, dirs.lon, 1e-6)
    }

    @Test
    fun `rejects invalid coordinates and sanitizes labels`() {
        assertNull(GeoLinkParser.parse("geo:999,12.1357"))
        assertNull(GeoLinkParser.parse("geo:46.5,250"))
        assertNull(GeoLinkParser.parse("geo:0,0"))
        assertNull(GeoLinkParser.parse("https://maps.google.com/?q=91.0,10.0"))

        val dirty = "Rifugio\u0000\n" + "A".repeat(120)
        val clean = GeoLinkParser.sanitizeLabel(dirty)
        assertFalse(clean.contains('\u0000'))
        assertFalse(clean.contains('\n'))
        assertTrue(clean.length <= 80)
    }

    @Test
    fun `unwraps google consent continue redirect url`() {
        val consent = "https://consent.google.com/m?continue=https%3A%2F%2Fwww.google.com%2Fmaps%2Fplace%2FRifugio%2F%4046.5%2C12.1%2C14z&gl=IT"
        assertEquals(
            "https://www.google.com/maps/place/Rifugio/@46.5,12.1,14z",
            GeoLinkParser.unwrapGoogleConsentUrl(consent)
        )
        assertNull(GeoLinkParser.unwrapGoogleConsentUrl("https://consent.google.com/m?continue=https%3A%2F%2Fexample.com"))
    }
}
