package io.github.equusmap.offline

import io.github.equusmap.net.AreaFile
import io.github.equusmap.net.AreaJob
import io.github.equusmap.net.Point
import io.github.equusmap.net.Region
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineTest {
    private val rivoli = PlaceLine.parse("s\tRue de Rivoli\t75004 Paris\t\t5\t4885700\t235000\t4:0,200;12:0,100;12 bis:0,120")

    @Test fun `house numbers get their own position`() {
        val houses = rivoli.houses().toMap()
        assertEquals(setOf("4", "12", "12 bis"), houses.keys)
        assertEquals(Point(48.857, 2.3512), houses["12 bis"])
        assertEquals("12 bis Rue de Rivoli", rivoli.house("12 bis", houses.getValue("12 bis")).name)
        assertEquals(emptyList<Any>(), rivoli.copy(numbers = "").houses().toList())
        assertEquals(1, rivoli.copy(numbers = "broken;3:1,2;4:x,y").houses().count())
    }

    @Test fun `a broken list is refused`() {
        assertThrows(IOException::class.java) { PlaceLine.parse("s\tRue") }
        assertThrows(IOException::class.java) { PlaceLine.parse("s\ta\tb\tc\tx\t1\t2\t") }
    }

    @Test fun `accents, case and punctuation do not matter`() {
        assertEquals("rue de l eglise", plain("Rue de l'Église"))
        assertEquals("coeur", plain("Cœur"))
    }

    @Test fun `the house number is found, not the postcode`() {
        assertEquals(Query(listOf("12", "bis", "rue", "de", "rivoli"), "12 bis", listOf("rue", "de", "rivoli")), Query.of("12 bis, rue de Rivoli"))
        assertEquals("7", Query.of("Hauptstrasse 7").number)
        assertEquals(null, Query.of("rue de Rivoli 75004").number)
        assertEquals(null, Query.of("12").number)
    }

    @Test fun `the right name wins, then the closest`() {
        val near = Point(48.86, 2.35)
        val words = listOf("rue", "de", "rivoli")
        val longer = rivoli.copy(name = "Rue de Rivoli Prolongée")
        val far = rivoli.copy(lat = 4920000)
        assertTrue(score(rivoli, words, near) > score(longer, words, near))
        assertTrue(score(rivoli, words, near) > score(far, words, near))
        val tower = PlaceLine.parse("p\tTour Eiffel\t75007 Paris\tEiffel Tower\t40\t4885820\t229450\t")
        assertTrue(score(tower, listOf("eiffel", "tower"), near) > score(tower.copy(also = ""), listOf("eiffel", "tower"), near))
    }

    @Test fun `the style only uses files`() {
        val style = """{"glyphs":"http://offline.invalid/map/fonts/{fontstack}/{range}.pbf","url":"pmtiles://http://offline.invalid/map/region.pmtiles"}"""
        val local = localStyle(style, "/a/map.pmtiles", "/look/fonts")
        assertEquals("""{"glyphs":"file:///look/fonts/{fontstack}/{range}.pbf","url":"pmtiles://file:///a/map.pmtiles"}""", local)
    }

    @Test fun `the engine uses the roads of the phone and keeps quiet`() {
        val out = phoneConfig("""{"mjolnir":{"tile_extract":"/x","traffic_extract":"/y","hierarchy":true},"logging":{"type":"std_out"},"loki":{"a":1}}""", "/area/roads.tar")
        assertTrue("\"tile_extract\":\"/area/roads.tar\"" in out && "\"hierarchy\":true" in out && "\"loki\":{\"a\":1}" in out)
        assertFalse("traffic" in out || "std_out" in out)
    }

    @Test fun `size and limits of an area`() {
        val r = Region(2.0, 48.0, 3.0, 49.0)
        assertTrue(Point(48.5, 2.5) in r)
        assertFalse(Point(48.5, 3.1) in r)
        val (across, along) = r.kilometers()
        assertEquals(73.8, across, 0.5)
        assertEquals(111.3, along, 0.1)
    }

    @Test fun `a server cannot choose where its files go`() {
        val files = listOf("map.pmtiles", "roads.tar.gz", "places.tsv.gz").map { AreaFile(it, 1, "") }
        assertTrue(AreaJob("ABC123", "ready", "", files).safe)
        assertTrue(AreaJob("ABC123", "preparing", "").safe)
        assertFalse(AreaJob("ABC123", "ready", "", files.drop(1)).safe)
        assertFalse(AreaJob("../../files", "ready", "", files).safe)
        assertFalse(AreaJob("ABC123", "ready", "", files.drop(1) + AreaFile("../data.json", 1, "")).safe)
    }
}
