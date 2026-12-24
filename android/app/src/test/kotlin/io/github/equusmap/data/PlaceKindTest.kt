package io.github.equusmap.data

import io.github.equusmap.map.placeFilter
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceKindTest {
    @Test fun `what people type gives a kind`() {
        for ((text, kind) in mapOf(
            "Station service" to PlaceKind.FUEL, "stations-services" to PlaceKind.FUEL, "gas station near me" to PlaceKind.FUEL, "distributeur de billets" to PlaceKind.ATM,
            "Distributeur" to PlaceKind.ATM, "Hôtels à proximité" to PlaceKind.HOTEL, "WC" to PlaceKind.TOILETS, "borne de recharge" to PlaceKind.CHARGING, "Boulangerie la plus proche" to PlaceKind.BAKERY,
        )) assertEquals(text, kind, PlaceKind.of(text))
    }

    @Test fun `a name that holds the word is still a name`() {
        for (text in listOf("Hôtel de ville", "Rue du Parking", "Café de Flore", "hot", "", "Bar-le-Duc")) assertNull(text, PlaceKind.of(text))
    }

    @Test fun `the name in the language of the app counts too`() =
        assertEquals(PlaceKind.HOTEL, PlaceKind.of("asensu") { if (it == PlaceKind.HOTEL) "Asensu" else "?" })

    @Test fun `each class of the map belongs to one kind`() {
        val all = PlaceKind.entries.flatMap { it.classes }
        assertEquals(all.size, all.toSet().size)
    }

    @Test fun `hidden kinds leave the filter of the map`() {
        val filter = placeFilter(setOf("HOTEL"))
        Json.parseToJsonElement(filter)
        assertTrue("""["literal",["FUEL"""" in filter)
        assertFalse(""""RESTAURANT","CAFE","BAKERY","SUPERMARKET","HOTEL"""" in filter)
    }
}
