package io.github.equusmap.net

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** When to travel; [at] is null for now. */
data class TravelTime(val at: Instant? = null, val arrive: Boolean = false)

object InstantText : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("Instant", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): Instant = Instant.parse(decoder.decodeString())
}

@Serializable
data class Journeys(val journeys: List<Journey> = emptyList(), val sources: List<TimetableSource> = emptyList())

@Serializable
data class TimetableSource(val name: String, val license: String = "")

@Serializable
data class Journey(
    @SerialName("startTime") @Serializable(InstantText::class) val start: Instant,
    @SerialName("endTime") @Serializable(InstantText::class) val end: Instant,
    val transfers: Int = 0,
    val legs: List<Leg> = emptyList(),
) {
    val seconds: Double get() = Duration.between(start, end).seconds.toDouble()

    /** Without the walks of no length, which only link two names of a same place. */
    val shownLegs: List<Leg> get() = legs.filter { !it.onFoot || it.seconds >= 60 }
}

@Serializable
data class Stop(val name: String = "", val lat: Double = 0.0, val lon: Double = 0.0, val track: String = "")

@Serializable
data class Shape(val points: String = "", val precision: Int = 6)

@Serializable
data class Leg(
    val mode: String,
    val from: Stop,
    val to: Stop,
    @SerialName("startTime") @Serializable(InstantText::class) val start: Instant,
    @SerialName("endTime") @Serializable(InstantText::class) val end: Instant,
    val distance: Double = 0.0,
    @SerialName("displayName") val line: String = "",
    @SerialName("routeColor") val color: String = "",
    val headsign: String = "",
    @SerialName("agencyName") val agency: String = "",
    @SerialName("legGeometry") val shape: Shape = Shape(),
    @SerialName("intermediateStops") val stops: List<Stop> = emptyList(),
) {
    val onFoot: Boolean get() = mode == "WALK"
    val seconds: Double get() = Duration.between(start, end).seconds.toDouble()

    /** Colour given by the network, as #RRGGBB. */
    val paint: String? get() = color.takeIf { COLOR.matches(it) }?.let { "#$it" }
    val points: List<Point> get() = decodeLine(shape.points, shape.precision)
}

private val COLOR = Regex("[0-9a-fA-F]{6}")

fun transitRequest(from: Point, to: Point, time: TravelTime, language: String): JsonObject = buildJsonObject {
    putJsonObject("from") { put("lat", from.lat); put("lon", from.lon) }
    putJsonObject("to") { put("lat", to.lat); put("lon", to.lon) }
    time.at?.let { put("time", it.toString()) }
    put("arrive", time.arrive && time.at != null)
    put("language", language)
}

/** Reads an encoded polyline; stops at the first damaged value. */
fun decodeLine(text: String, precision: Int): List<Point> {
    var unit = 1.0
    repeat(precision.coerceIn(0, 9)) { unit *= 10 }
    val out = ArrayList<Point>()
    var i = 0
    fun next(): Int? {
        var value = 0
        var shift = 0
        while (i < text.length && shift < 32) {
            val b = text[i++].code - 63
            value = value or ((b and 31) shl shift)
            if (b < 32) return if (value and 1 == 1) (value shr 1).inv() else value shr 1
            shift += 5
        }
        return null
    }
    var lat = 0
    var lon = 0
    while (i < text.length) {
        lat += next() ?: break
        lon += next() ?: break
        out += Point(lat / unit, lon / unit)
    }
    return out
}
