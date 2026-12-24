package io.github.equusmap.net

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class TransitTest {
    @Test fun `an answer of the server is read`() {
        val text = """{"journeys":[{"startTime":"2026-12-24T12:06:00Z","endTime":"2026-12-24T12:34:00Z","transfers":0,"legs":[
            {"mode":"WALK","from":{"name":"START"},"to":{"name":"A"},"startTime":"2026-12-24T12:06:00Z","endTime":"2026-12-24T12:06:00Z","legGeometry":{"points":"","precision":6}},
            {"mode":"SUBWAY","from":{"name":"A"},"to":{"name":"B"},"startTime":"2026-12-24T12:09:00Z","endTime":"2026-12-24T12:29:00Z","displayName":"1","routeColor":"ffbe00","legGeometry":{"points":"_p~iF~ps|U_ulLnnqC","precision":5},"unknown":1}
            ]}],"sources":[{"name":"City"}]}"""
        val answer = AppJson.decodeFromString<Journeys>(text)
        val journey = answer.journeys.single()
        assertEquals(28 * 60.0, journey.seconds, 0.0)
        val ride = journey.shownLegs.single()
        assertEquals("#ffbe00", ride.paint)
        assertEquals(listOf(Point(38.5, -120.2), Point(40.7, -120.95)), ride.points)
    }

    @Test fun `a damaged line or colour is not drawn`() {
        assertEquals(emptyList<Point>(), decodeLine("_p~iF", 5))
        val at = Instant.EPOCH
        assertEquals(null, Leg("BUS", Stop(), Stop(), at, at, color = "red").paint)
    }

    @Test fun `arriving needs a time`() {
        val a = Point(1.0, 2.0)
        assertEquals("false", transitRequest(a, a, TravelTime(arrive = true), "fr")["arrive"].toString())
        assertEquals("\"1970-01-01T00:00:00Z\"", transitRequest(a, a, TravelTime(Instant.EPOCH, true), "fr")["time"].toString())
    }
}
