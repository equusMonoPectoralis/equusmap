package io.github.equusmap.net

import org.junit.Assert.assertEquals
import org.junit.Test

class SetupTest {
    private fun square(id: String, size: Double, storage: Long) =
        MapRegion(id, id, shape = listOf(listOf(listOf(0.0, 0.0), listOf(size, 0.0), listOf(size, size), listOf(0.0, size), listOf(0.0, 0.0))), download = 1, storage = storage)

    @Test fun `the lightest map around the position comes first`() {
        val list = listOf(square("country", 10.0, 100), square("region", 2.0, 5), square("other", 1.0, 1))
        assertEquals(listOf("region", "country"), list.around(Point(1.5, 1.5)).map { it.id })
        assertEquals(emptyList<String>(), list.around(Point(-1.0, 1.0)).map { it.id })
    }

    @Test fun `progress is only given when the total is known`() {
        assertEquals(null, Setup("preparing").progress)
        assertEquals(0.5f, Setup("preparing", done = 5, total = 10).progress)
    }
}
