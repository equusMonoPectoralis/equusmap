package io.github.equusmap.data

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.github.equusmap.R
import io.github.equusmap.offline.plain

/**
 * Kinds of places: to look for around or along a route, and to show on the map or not.
 * [id] is the name for the server, which can look for it when [searchable]. [classes] and
 * [subclasses] are those of the OpenMapTiles map. [words] are what people type, in
 * lower case and without accents.
 */
enum class PlaceKind(
    val id: String, @DrawableRes val icon: Int, @StringRes val label: Int, val color: Long,
    val classes: List<String>, val subclasses: List<String> = emptyList(), val words: List<String> = emptyList(),
    val searchable: Boolean = true,
) {
    FUEL("fuel", R.drawable.ic_fuel, R.string.kind_fuel, 0xFFB86E00, listOf("fuel"), words = listOf("station service", "station essence", "essence", "carburant", "gasoil", "pompe a essence", "fuel", "gas station", "petrol station", "petrol", "gas")),
    CHARGING("charging", R.drawable.ic_charging, R.string.kind_charging, 0xFF2B8A4B, emptyList(), listOf("charging_station"), listOf("borne de recharge", "borne electrique", "recharge", "recharge electrique", "borne", "charge", "charging station", "ev charging", "charger")),
    /** Not in the map: the server finds them along the route. */
    REST("rest", R.drawable.ic_rest, R.string.kind_rest, 0xFF3E7D32, emptyList(), words = listOf("aire de repos", "aire de service", "aire d autoroute", "aire", "rest area", "rest stop", "service area", "motorway services")),
    RESTAURANT("restaurant", R.drawable.ic_restaurant, R.string.kind_restaurant, 0xFFB5521B, listOf("restaurant", "fast_food"), words = listOf("restaurant", "resto", "manger", "fast food", "restauration rapide", "food")),
    CAFE("cafe", R.drawable.ic_cafe, R.string.kind_cafe, 0xFF8A5A3C, listOf("cafe", "bar", "beer", "ice_cream"), words = listOf("cafe", "bar", "salon de the", "coffee", "coffee shop", "pub")),
    BAKERY("bakery", R.drawable.ic_bakery, R.string.kind_bakery, 0xFF9A6A00, listOf("bakery"), words = listOf("boulangerie", "patisserie", "pain", "bakery")),
    SUPERMARKET("supermarket", R.drawable.ic_supermarket, R.string.kind_supermarket, 0xFF2F6FDE, listOf("grocery"), listOf("convenience"), listOf("supermarche", "hypermarche", "epicerie", "courses", "supermarket", "groceries", "grocery store")),
    HOTEL("hotel", R.drawable.ic_hotel, R.string.kind_hotel, 0xFF7A52C7, listOf("lodging"), words = listOf("hotel", "auberge", "hebergement", "motel", "hostel", "ou dormir")),
    ATM("atm", R.drawable.ic_atm, R.string.kind_atm, 0xFF0E7C86, listOf("atm"), listOf("atm"), listOf("distributeur", "distributeur de billet", "distributeur automatique", "retrait", "dab", "atm", "cash machine", "cash")),
    BANK("bank", R.drawable.ic_bank, R.string.kind_bank, 0xFF0E7C86, listOf("bank"), words = listOf("banque", "bank")),
    PHARMACY("pharmacy", R.drawable.ic_pharmacy, R.string.kind_pharmacy, 0xFF2B8A4B, listOf("pharmacy"), words = listOf("pharmacie", "pharmacy", "drugstore")),
    HOSPITAL("hospital", R.drawable.ic_hospital, R.string.kind_hospital, 0xFFC5392F, listOf("hospital", "clinic", "doctors", "dentist"), words = listOf("hopital", "urgence", "clinique", "hospital", "clinic", "emergency")),
    PARKING("parking", R.drawable.ic_parking, R.string.kind_parking, 0xFF2F6FDE, listOf("parking", "bicycle_parking", "motorcycle_parking"), words = listOf("parking", "stationnement", "se garer", "car park", "parking lot")),
    TOILETS("toilets", R.drawable.ic_toilets, R.string.kind_toilets, 0xFF6B7470, listOf("toilets"), words = listOf("toilette", "wc", "toilettes publiques", "toilet", "restroom", "public toilet")),
    SHOP(
        "shop", R.drawable.ic_shop, R.string.kind_shop, 0xFF2F6FDE,
        listOf("shop", "clothing_store", "butcher", "hairdresser", "laundry", "alcohol_shop", "car", "bicycle", "music", "post"), searchable = false,
    ),
    TRANSPORT("transport", R.drawable.ic_bus, R.string.kind_transport, 0xFF47606E, listOf("bus", "railway", "entrance", "aerialway", "ferry_terminal", "harbor", "bicycle_rental"), searchable = false),
    CULTURE(
        "culture", R.drawable.ic_culture, R.string.kind_culture, 0xFF7A52C7,
        listOf(
            "museum", "art_gallery", "attraction", "castle", "theatre", "cinema", "library", "stadium", "sports_centre", "park", "zoo", "campsite", "monument",
            "swimming", "swimming_pool", "pitch", "playground", "garden", "golf", "aquarium", "picnic_site", "climbing", "ice_rink",
        ),
        searchable = false,
    ),
    OTHER("other", R.drawable.ic_place, R.string.kind_other, 0xFF6B7470, emptyList(), searchable = false);

    /** Name of its drawing on the map. */
    val image get() = "kind-$name"

    companion object {
        val searchable = entries.filter { it.searchable }

        /** Worth stopping for during a trip. */
        val onTheWay = listOf(FUEL, CHARGING, REST, RESTAURANT, CAFE, BAKERY, SUPERMARKET, HOTEL, TOILETS, ATM, PHARMACY, PARKING)
        val onMap = entries - REST
        private val around = Regex(" (a proximite|a cote|a cote de moi|pres de moi|pres d ici|proche|la plus proche|le plus proche|les plus proches|autour de moi|near me|nearby|around me)$")

        /** The kind meant by [text], when it is nothing but that: "Hotels near me", not "Hôtel de ville". [label] gives the name in the language of the app. */
        fun of(text: String, label: (PlaceKind) -> String = { "" }): PlaceKind? {
            val typed = plain(text).replace(around, "")
            if (typed.isEmpty()) return null
            val one = single(typed)
            return searchable.find { k -> k.words.any { single(it) == one } || single(plain(label(k))) == one }
        }

        /** Without the plurals: "stations services" is "station service". */
        private fun single(text: String) = text.split(' ').joinToString(" ") { if (it.length > 3) it.removeSuffix("s") else it }
    }
}
