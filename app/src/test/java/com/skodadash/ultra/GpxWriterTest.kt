package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class GpxWriterTest {
    private fun parse(xml: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream()).documentElement

    private fun Element.children() = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    @Test
    fun `Punkte, Zeit und Geschwindigkeit stehen drin`() {
        val gpx = parse(GpxWriter.write(trip(points = points(3, startTime = 1_700_000_000_000L))))
        val trackPoints = gpx.getElementsByTagName("trkpt")
        assertEquals(3, trackPoints.length)
        val first = trackPoints.item(0) as Element
        assertEquals("50.0000000", first.getAttribute("lat"))
        assertEquals("2023-11-14T22:13:20Z", first.getElementsByTagName("time").item(0).textContent)
        assertEquals("100.0", first.getElementsByTagName("ele").item(0).textContent)
        assertEquals("11.11", first.getElementsByTagName("gpxtpx:speed").item(0).textContent)
    }

    @Test
    fun `Wegpunkte stehen vor dem Track, wie es das Schema verlangt`() {
        val gpx = parse(GpxWriter.write(trip(points = points(2), events = listOf(event("BRAKE")))))
        assertEquals(listOf("metadata", "wpt", "trk"), gpx.children().map { it.tagName })
        assertEquals(listOf("time", "name", "desc"), gpx.children()[1].children().map { it.tagName })
    }

    @Test
    fun `kleine Koordinaten ohne Exponent, auch mit deutscher Spracheinstellung`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val xml = GpxWriter.write(trip(points = listOf(TripPoint(0.00001, -0.00002, 36.0, 0L)), events = listOf(event("ACCEL", 2.5))))
            assertTrue(xml, "lat=\"0.0000100\" lon=\"-0.0000200\"" in xml)
            assertTrue(xml, "<name>ACCEL 2.5</name>" in xml)
            assertFalse("unbekannte Höhe nicht als 0 ausgeben", "<ele>" in xml)
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `Sonderzeichen im Namen zerstören die Datei nicht`() {
        val gpx = parse(GpxWriter.write(trip(customName = "Müller & Söhne <Hof> \"A\"\u0001")))
        val track = gpx.getElementsByTagName("trk").item(0) as Element
        assertEquals("Müller & Söhne <Hof> \"A\"", track.getElementsByTagName("name").item(0).textContent)
    }
}
