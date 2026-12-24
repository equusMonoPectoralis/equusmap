package io.github.equusmap.net

import io.github.equusmap.data.TravelMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import uniffi.ferrostar.ParsingException
import uniffi.ferrostar.Route
import uniffi.ferrostar.createOsrmResponseParser

data class Point(val lat: Double, val lon: Double)

/** [heading] keeps a moving car from being sent back the way it came. */
fun routeRequest(from: Point, to: Point, mode: TravelMode, language: String, alternatives: Int, heading: Double? = null): JsonObject = buildJsonObject {
    putJsonArray("locations") {
        addJsonObject {
            put("lat", from.lat); put("lon", from.lon)
            heading?.let { put("heading", it.toInt().mod(360)); put("heading_tolerance", 60) }
        }
        addJsonObject { put("lat", to.lat); put("lon", to.lon) }
    }
    put("costing", mode.costing)
    put("format", "osrm")
    put("alternates", alternatives)
    put("banner_instructions", true)
    put("voice_instructions", true)
    put("language", language)
    put("units", "kilometers")
    putJsonObject("filters") {
        put("action", "include")
        putJsonArray("attributes") {
            for (a in listOf("shape_attributes.speed", "shape_attributes.speed_limit", "shape_attributes.time", "shape_attributes.length")) add(kotlinx.serialization.json.JsonPrimitive(a))
        }
    }
}

suspend fun ServerClient.routes(from: Point, to: Point, mode: TravelMode, language: String, alternatives: Int = 2, heading: Double? = null): List<Route> {
    val answer = route(routeRequest(from, to, mode, language, alternatives, heading))
    return withContext(Dispatchers.Default) { parseRoutes(answer) }
}

/** Reads the answer of the routing engine, on the server or on the phone. */
fun parseRoutes(answer: String): List<Route> = try {
    createOsrmResponseParser(6u).parseResponse(answer.encodeToByteArray())
} catch (e: ParsingException) {
    throw ServerException(Problem.SERVER, e)
}.ifEmpty { throw ServerException(Problem.NO_ROUTE) }

val Route.durationSeconds: Double get() = steps.sumOf { it.duration }
