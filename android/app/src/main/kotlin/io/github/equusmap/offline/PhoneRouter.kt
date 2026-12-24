package io.github.equusmap.offline

import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.ValhallaException
import io.github.equusmap.net.AppJson
import io.github.equusmap.net.Problem
import io.github.equusmap.net.ServerException
import java.io.Closeable
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** The same routing engine as the server, on the roads stored on this phone. */
class PhoneRouter(folder: File) : Closeable {
    private val engine: Valhalla

    init {
        val defaults = checkNotNull(Valhalla::class.java.getResourceAsStream("/com/valhalla/valhalla/default.json")).use { it.readBytes().decodeToString() }
        val config = File(folder, "valhalla.json")
        config.writeText(phoneConfig(defaults, File(folder, Areas.ROADS).path))
        engine = Valhalla(config.path)
    }

    /** One route at a time: the engine is not made for several threads. */
    @Synchronized
    fun route(request: JsonObject): String = try {
        engine.routeRaw(request.toString())
    } catch (e: ValhallaException) {
        // The roads are local: what remains is a point too far from a road, no way between them, or too long a way.
        throw ServerException(if ("max distance" in e.message.orEmpty()) Problem.TOO_FAR else Problem.NO_ROUTE, e)
    }

    @Synchronized
    override fun close() = engine.close()
}

/** Points the default settings to [roads] and keeps the memory use of a phone. */
fun phoneConfig(defaults: String, roads: String): String {
    val all = AppJson.parseToJsonElement(defaults).jsonObject
    val tiles = all.getValue("mjolnir").jsonObject - PATHS + mapOf(
        "tile_extract" to JsonPrimitive(roads),
        "tile_dir" to JsonPrimitive(""),
        "max_cache_size" to JsonPrimitive(64_000_000),
    )
    // An empty type silences the engine: its log would hold positions.
    val log = JsonObject(mapOf("type" to JsonPrimitive("")))
    return JsonObject(all + mapOf("mjolnir" to JsonObject(tiles), "logging" to log)).toString()
}

private val PATHS = setOf("traffic_extract", "admin", "landmarks", "timezone", "transit_dir", "transit_feeds_dir")
