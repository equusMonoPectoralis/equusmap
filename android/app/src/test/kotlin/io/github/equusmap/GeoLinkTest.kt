package io.github.equusmap

import io.github.equusmap.net.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeoLinkTest {
    @Test fun `every usual form`() {
        assertEquals(GeoLink.Spot(Point(48.85, 2.35), null), parseGeo("geo:48.85,2.35?z=12"))
        assertEquals(GeoLink.Spot(Point(48.85, 2.35), null), parseGeo("geo:48.85,2.35,10;u=5"))
        assertEquals(GeoLink.Spot(Point(48.85, 2.35), "Chez Léa"), parseGeo("geo:0,0?q=48.85,2.35(Chez+L%C3%A9a)"))
        assertEquals(GeoLink.Search("12, rue de Rivoli"), parseGeo("geo:0,0?q=12%2C+rue%20de%20Rivoli"))
    }

    @Test fun `nonsense is ignored`() {
        for (bad in listOf("geo:", "geo:95,2", "geo:a,b", "https://x", "geo:1")) assertNull(bad, parseGeo(bad))
    }
}
