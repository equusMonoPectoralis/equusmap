package io.github.equusmap.net

import io.github.equusmap.data.Place
import io.github.equusmap.data.ShownKinds
import io.github.equusmap.data.TravelMode
import io.github.equusmap.data.Trip
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** What went wrong, in terms the user can act on. */
enum class Problem {
    UNREACHABLE, CERTIFICATE, NOT_EQUUSMAP, TOO_OLD, WRONG_CODE, TOO_MANY_ATTEMPTS, SIGNED_OUT, PREPARING, NO_ROUTE, TOO_FAR, HISTORY_OFF, SERVER, SERVICE_DOWN, SERVICE_OFF,
    EMPTY_AREA, AREA_GONE, NO_SPACE, INTERRUPTED,
}

class ServerException(val problem: Problem, cause: Throwable? = null) : IOException(problem.name, cause)

@Serializable
data class Health(
    val name: String,
    val status: String,
    val version: String,
    @SerialName("api_version") val apiVersion: Int,
    /** ok, preparing, down, off or none, for map, search, routing and transit. */
    val services: Map<String, String> = emptyMap(),
    val features: Map<String, Boolean> = emptyMap(),
    @SerialName("map_version") val mapVersion: String = "",
    val places: ShownKinds = ShownKinds(),
)

@Serializable
data class Region(val west: Double, val south: Double, val east: Double, val north: Double, val data: String = "")

/** Files being prepared by the server for one area. */
@Serializable
data class AreaJob(val id: String, val status: String, val data: String, val files: List<AreaFile> = emptyList()) {
    /** These names become files of the phone: a server must not be able to choose where they go. */
    val safe get() = ID.matches(id) && files.all { it.name in NAMES } && (status != "ready" || files.size == NAMES.size)

    companion object {
        const val MAP = "map.pmtiles"
        const val ROADS = "roads.tar.gz"
        const val PLACES = "places.tsv.gz"
        private val NAMES = setOf(MAP, ROADS, PLACES)
        private val ID = Regex("[A-Za-z0-9]{1,64}")
    }
}

@Serializable
data class AreaFile(val name: String, val bytes: Long, val sha256: String)

@Serializable
data class AreaSize(val download: Long, val storage: Long)

@Serializable
private data class PairAnswer(val token: String)

/** A phone that has access to the server. */
@Serializable
data class Device(val id: String, val name: String = "", @SerialName("created_at") val createdAt: Long = 0, val current: Boolean = false)

@Serializable
private data class Devices(val devices: List<Device>)

val AppJson = Json { ignoreUnknownKeys = true }

/**
 * The only way out of the phone. Requests to any address other than the
 * configured server fail before a connection is opened, including those of the
 * map renderer, which uses [http] too.
 */
class ServerClient(val base: HttpUrl, private val token: String?, seconds: Long = 0) {
    /** Called when a request got no answer, including those of the map. */
    @Volatile var onFailure: () -> Unit = {}

    /** Gives up early: for when the phone can answer by itself. */
    val quick: ServerClient by lazy { ServerClient(base, token, 5) }

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(seconds, TimeUnit.SECONDS)
        .followRedirects(false)
        .addInterceptor(Interceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (url.host != base.host || url.port != base.port || url.scheme != base.scheme) {
                throw IOException("Blocked a request to another host")
            }
            val signed = request.newBuilder().header("User-Agent", "equusMap")
            token?.let { signed.header("Authorization", "Bearer $it") }
            try {
                chain.proceed(signed.build())
            } catch (e: IOException) {
                if (!chain.call().isCanceled()) onFailure()
                throw e
            }
        })
        .build()

    fun url(path: String): HttpUrl = base.newBuilder().addPathSegments(path).build()

    /** Set by the backend; a new map gives the style a new address. */
    @Volatile var mapVersion = ""

    fun styleUrl(dark: Boolean): String = styleUrl(dark, base.toString().trimEnd('/')).newBuilder().addQueryParameter("map", mapVersion).build().toString()

    /** [address] is written in the style, in front of each file it uses. */
    fun styleUrl(dark: Boolean, address: String): HttpUrl = url("map/styles/${if (dark) "dark" else "light"}.json")
        .newBuilder().addQueryParameter("base", address).build()

    suspend fun health(): Health {
        val text = try {
            call(Request.Builder().url(url("api/v1/health")).build())
        } catch (e: ServerException) {
            throw if (e.problem == Problem.SERVER || e.problem == Problem.TOO_OLD) ServerException(Problem.NOT_EQUUSMAP, e) else e
        }
        val health = try {
            AppJson.decodeFromString<Health>(text)
        } catch (e: SerializationException) {
            throw ServerException(Problem.NOT_EQUUSMAP, e)
        }
        if (health.name != "equusmap") throw ServerException(Problem.NOT_EQUUSMAP)
        if (health.apiVersion < API_VERSION) throw ServerException(Problem.TOO_OLD)
        return health
    }

    suspend fun pair(code: String, deviceName: String): String {
        val body = buildJsonObject { put("code", code); put("device_name", deviceName) }
        return decode<PairAnswer>(post("api/v1/pair", body.toString())).token
    }

    suspend fun setup(): Setup = decode(get(url("api/v1/setup")))

    suspend fun regions(): List<MapRegion> = decode<MapRegions>(get(url("api/v1/regions"))).regions

    suspend fun chooseRegion(id: String) {
        call(Request.Builder().url(url("api/v1/setup")).put(buildJsonObject { put("region", id) }.toString().toRequestBody(JSON)).build())
    }

    suspend fun region(): Region = decode(get(url("api/v1/region")))

    suspend fun search(query: String, near: Pair<Double, Double>?, language: String): List<Place> {
        val url = url("api/v1/search").newBuilder().addQueryParameter("q", query).addQueryParameter("lang", language)
        near?.let { (lat, lon) -> url.addQueryParameter("lat", "$lat").addQueryParameter("lon", "$lon") }
        return parsePlaces(get(url.build()))
    }

    suspend fun reverse(lat: Double, lon: Double, language: String): Place? = parsePlaces(
        get(
            url("api/v1/reverse").newBuilder().addQueryParameter("lat", "$lat").addQueryParameter("lon", "$lon")
                .addQueryParameter("limit", "1").addQueryParameter("lang", language).build(),
        ),
    ).firstOrNull()

    /** Places of one kind, the nearest first. */
    suspend fun nearby(kind: String, at: Point, language: String): List<Place> = parsePlaces(
        get(
            url("api/v1/nearby").newBuilder().addQueryParameter("kind", kind).addQueryParameter("lat", "${at.lat}").addQueryParameter("lon", "${at.lon}")
                .addQueryParameter("limit", "20").addQueryParameter("lang", language).build(),
        ),
    )

    /** Places of one kind close to a route, in the order they are met. */
    suspend fun along(kind: String, line: List<Point>, mode: TravelMode, language: String, limit: Int): List<AlongPlace> = parseAlong(
        post(
            "api/v1/along",
            buildJsonObject {
                put("kind", kind); put("costing", mode.costing); put("lang", language); put("limit", limit)
                putJsonArray("points") { for (p in line) addJsonArray { add(p.lat); add(p.lon) } }
            }.toString(),
        ),
    )

    /** Raw OSRM answer of the routing engine. */
    suspend fun route(body: JsonObject): String = post("api/v1/route", body.toString())

    /** Polygons, each made of rings: the first is the outside, the others are holes. */
    suspend fun reach(from: Point, mode: TravelMode, minutes: Int): List<List<List<Point>>> =
        parsePolygons(post("api/v1/reach", buildJsonObject { put("lat", from.lat); put("lon", from.lon); put("costing", mode.costing); put("minutes", minutes) }.toString()))

    suspend fun journeys(body: JsonObject): Journeys = decode(post("api/v1/transit", body.toString()))

    private fun bounds(path: String, b: Region) = url(path).newBuilder()
        .addQueryParameter("west", "${b.west}").addQueryParameter("south", "${b.south}")
        .addQueryParameter("east", "${b.east}").addQueryParameter("north", "${b.north}").build()

    suspend fun areaSize(b: Region): AreaSize = decode(get(bounds("api/v1/offline", b)))

    suspend fun requestArea(b: Region): AreaJob =
        decode(post("api/v1/offline", buildJsonObject { put("west", b.west); put("south", b.south); put("east", b.east); put("north", b.north) }.toString()))

    suspend fun areaJob(id: String): AreaJob = decode(get(url("api/v1/offline/$id")))

    suspend fun dropArea(id: String) { delete("api/v1/offline/$id") }

    /** Saves a small file whole or not at all. */
    suspend fun save(from: HttpUrl, dest: File) = receive(Request.Builder().url(from).build()) { response ->
        val part = File(dest.path + ".part")
        part.outputStream().use { response.body.byteStream().copyTo(it) }
        if (!part.renameTo(dest)) throw StorageException(null)
    }

    /** Downloads a large file, going on where a previous attempt stopped, and checks it. */
    suspend fun download(path: String, dest: File, sha256: String, onProgress: (Long) -> Unit) {
        if (!dest.exists()) {
            // The name holds the content: a part of another version is never continued.
            val part = File(dest.path + "." + sha256.take(16))
            var tries = 0
            while (true) {
                val before = part.length()
                try {
                    fetch(path, part, sha256, onProgress)
                    break
                } catch (e: ServerException) {
                    // A phone changes network often: go on as long as something arrives.
                    tries = if (part.length() > before) 0 else tries + 1
                    if (e.problem != Problem.UNREACHABLE || tries >= DOWNLOAD_TRIES) throw e
                    delay(tries * 2_000L)
                }
            }
            if (withContext(Dispatchers.IO) { digest(part) } != sha256) {
                part.delete()
                throw ServerException(Problem.INTERRUPTED)
            }
            if (!part.renameTo(dest)) throw IOException("The file could not be stored")
        }
        onProgress(dest.length())
    }

    private suspend fun fetch(path: String, part: File, sha256: String, onProgress: (Long) -> Unit) {
        val request = Request.Builder().url(url(path)).header("If-Range", "\"$sha256\"")
        if (part.length() > 0) request.header("Range", "bytes=${part.length()}-")
        receive(request.build(), accept = 416) { response ->
            if (response.code == 416) return@receive // already complete
            FileOutputStream(part, response.code == 206).use { out ->
                val buffer = ByteArray(128 * 1024)
                val input = response.body.byteStream()
                var done = if (response.code == 206) part.length() else 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    try { out.write(buffer, 0, n) } catch (e: IOException) { throw StorageException(e) }
                    done += n
                    onProgress(done)
                }
            }
        }
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun revokeThisDevice() {
        revoke(devices().find { it.current } ?: return)
    }

    suspend fun devices(): List<Device> = decode<Devices>(get(url("api/v1/devices"))).devices

    suspend fun revoke(device: Device) = delete("api/v1/devices/${device.id}")

    suspend fun sendTrip(trip: Trip) {
        val body = buildJsonObject {
            put("started_at", trip.startedAt)
            putJsonObject("data") {
                put("ended_at", trip.endedAt)
                put("meters", trip.meters)
                put("destination", AppJson.encodeToJsonElement(trip.destination))
            }
        }
        call(Request.Builder().url(url("api/v1/trips/${trip.id}")).put(body.toString().toRequestBody(JSON)).build())
    }

    suspend fun deleteTrips() { delete("api/v1/trips") }

    /** Erases this user on the server: favorites, trips and every connected phone. */
    suspend fun deleteEverything() { delete("api/v1/data") }

    suspend fun get(url: HttpUrl): String = call(Request.Builder().url(url).build())

    suspend fun post(path: String, json: String): String =
        call(Request.Builder().url(url(path)).post(json.toRequestBody(JSON)).build())

    suspend fun delete(path: String): String = call(Request.Builder().url(url(path)).delete().build())

    private inline fun <reified T> decode(text: String): T = try {
        AppJson.decodeFromString<T>(text)
    } catch (e: SerializationException) {
        throw ServerException(Problem.SERVER, e)
    }

    private suspend fun call(request: Request): String = receive(request) { it.body.string() }

    /** Stops the transfer when the coroutine is cancelled. */
    private suspend fun <T> receive(request: Request, accept: Int = 200, read: (Response) -> T): T = coroutineScope {
        val call = http.newCall(request)
        val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
        try {
            withContext(Dispatchers.IO) { answer(call, accept, read) }
        } finally { watcher.cancel() }
    }

    private fun <T> answer(call: Call, accept: Int, read: (Response) -> T): T {
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful && response.code != accept) throw ServerException(problemOf(response.code, response.body.string()))
                read(response)
            }
        } catch (e: StorageException) {
            throw ServerException(Problem.NO_SPACE, e)
        } catch (e: ServerException) {
            throw e
        } catch (e: SSLException) {
            throw ServerException(Problem.CERTIFICATE, e)
        } catch (e: IOException) {
            throw ServerException(Problem.UNREACHABLE, e)
        }
    }

    private fun problemOf(status: Int, body: String): Problem = when {
        status == 401 -> Problem.SIGNED_OUT
        status == 404 && "empty_area" in body -> Problem.EMPTY_AREA
        status == 404 && "unknown_area" in body -> Problem.AREA_GONE
        // A reverse proxy answers for a server that is stopped.
        status == 502 || status == 504 -> Problem.UNREACHABLE
        status == 404 -> Problem.TOO_OLD // every address this app calls exists on a current server
        status == 403 && "invalid_code" in body -> Problem.WRONG_CODE
        status == 403 && "history_disabled" in body -> Problem.HISTORY_OFF
        status == 429 -> Problem.TOO_MANY_ATTEMPTS
        "service_off" in body -> Problem.SERVICE_OFF
        "service_down" in body -> Problem.SERVICE_DOWN
        status == 503 -> Problem.PREPARING
        status == 400 && ("DistanceExceeded" in body || "max distance" in body) -> Problem.TOO_FAR
        status == 400 && ("NoRoute" in body || "NoSegment" in body) -> Problem.NO_ROUTE
        else -> Problem.SERVER
    }

    companion object {
        /** Oldest server API this app can use. */
        const val API_VERSION = 1
        private const val DOWNLOAD_TRIES = 5
        private val JSON = "application/json".toMediaType()
    }
}

private class StorageException(cause: IOException?) : IOException(cause)

/** Reads the GeoJSON answer of Photon. */
fun parsePlaces(text: String): List<Place> = parseFeatures(text).map { it.first }.distinctBy { it.name to it.detail }

fun parsePolygons(text: String): List<List<List<Point>>> = try {
    fun polygon(rings: JsonArray) = rings.map { ring -> ring.jsonArray.map { p -> Point(p.jsonArray[1].jsonPrimitive.double, p.jsonArray[0].jsonPrimitive.double) } }
    AppJson.parseToJsonElement(text).jsonObject.getValue("features").jsonArray.flatMap { feature ->
        val geometry = feature.jsonObject.getValue("geometry").jsonObject
        val coordinates = geometry.getValue("coordinates").jsonArray
        when (geometry["type"]?.jsonPrimitive?.content) {
            "Polygon" -> listOf(polygon(coordinates))
            "MultiPolygon" -> coordinates.map { polygon(it.jsonArray) }
            else -> emptyList()
        }
    }
} catch (e: IllegalArgumentException) {
    throw ServerException(Problem.SERVER, e)
} catch (e: NoSuchElementException) {
    throw ServerException(Problem.SERVER, e)
} catch (e: IndexOutOfBoundsException) {
    throw ServerException(Problem.SERVER, e)
}

/** A place close to a route: where it is met, and the time it adds. */
data class AlongPlace(val place: Place, val meters: Double, val detourSeconds: Double)

fun parseAlong(text: String): List<AlongPlace> = parseFeatures(text).map { (place, properties) ->
    fun number(key: String) = properties[key]?.jsonPrimitive?.doubleOrNull ?: 0.0
    AlongPlace(place, number("along_meters"), number("detour_seconds"))
}

private fun parseFeatures(text: String): List<Pair<Place, JsonObject>> {
    val features = try {
        AppJson.parseToJsonElement(text).jsonObject["features"]?.jsonArray ?: JsonArray(emptyList())
    } catch (e: IllegalArgumentException) {
        throw ServerException(Problem.SERVER, e)
    }
    return features.mapNotNull { feature ->
        val properties = feature.jsonObject["properties"]?.jsonObject ?: return@mapNotNull null
        val point = feature.jsonObject["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return@mapNotNull null
        val lon = point.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        val lat = point.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        fun text(key: String) = properties[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val address = listOfNotNull(text("housenumber"), text("street")).joinToString(" ").ifEmpty { null }
        val town = listOfNotNull(text("postcode"), text("city") ?: text("county")).joinToString(" ").ifEmpty { null }
        val name = text("name") ?: address ?: town ?: return@mapNotNull null
        val detail = listOfNotNull(address, town, text("country")).filter { it != name }.distinct()
        Place(name, detail.joinToString(", "), lat, lon) to properties
    }
}
