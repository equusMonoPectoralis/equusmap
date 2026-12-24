package io.github.equusmap.car

import androidx.car.app.model.Distance
import org.junit.Assert.assertEquals
import org.junit.Test

class CarDistanceTest {
    @Test fun `distances are rounded for the car`() {
        assertEquals(Distance.create(250.0, Distance.UNIT_METERS), distance(236.0))
        assertEquals(Distance.UNIT_KILOMETERS_P1, distance(1_240.0).displayUnit)
        assertEquals(Distance.UNIT_KILOMETERS, distance(12_400.0).displayUnit)
    }
}
