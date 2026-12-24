package io.github.equusmap.data

import io.github.equusmap.map.placeFilter
import io.github.equusmap.net.AppJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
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

    @Test fun `only the chosen kinds are in the filter of the map`() {
        val filter = placeFilter(setOf(PlaceKind.FUEL, PlaceKind.HOTEL))
        assertTrue(Json.parseToJsonElement(filter) is JsonArray)
        assertTrue("""["literal",["FUEL","HOTEL"]]""" in filter)
        assertTrue(Json.parseToJsonElement(placeFilter(emptySet())) is JsonArray)
    }

    @Test fun `nothing on the map and the needs of a driver, until the server or the user says otherwise`() {
        val data = AppData()
        assertTrue(data.kinds(driving = false).isEmpty())
        assertEquals(setOf(PlaceKind.FUEL, PlaceKind.CHARGING, PlaceKind.REST, PlaceKind.PARKING), data.kinds(driving = true))
        val server = data.copy(serverKinds = ShownKinds(listOf("bank", "rest", "unknown"), emptyList()))
        assertEquals(setOf(PlaceKind.BANK), server.kinds(driving = false))
        assertTrue(server.kinds(driving = true).isEmpty())
        assertTrue(server.copy(mapKinds = emptySet()).kinds(driving = false).isEmpty())
        assertEquals(setOf(PlaceKind.ATM), server.copy(driveKinds = setOf("atm")).kinds(driving = true))
    }

    @Test fun `what an older version saved is still read`() =
        assertTrue(AppJson.decodeFromString<AppData>("""{"mapOptions":{"places":true,"buildings3d":true,"hidden":["HOTEL"]}}""").run { mapOptions.buildings3d && kinds(driving = false).isEmpty() })
}
