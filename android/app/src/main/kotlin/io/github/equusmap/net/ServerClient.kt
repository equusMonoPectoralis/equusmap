package io.github.equusmap.net

import io.github.equusmap.data.Place
import io.github.equusmap.data.Trip
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What went wrong, in terms the user can act on. */
enum class Problem { UNREACHABLE, CERTIFICATE, NOT_EQUUSMAP, TOO_OLD, WRONG_CODE, TOO_MANY_ATTEMPTS, SIGNED_OUT, PREPARING, NO_ROUTE, HISTORY_OFF, SERVER }

class ServerException(val problem: Problem, cause: Throwable? = null) : IOException(problem.name, cause)

@Serializable
data class Health(
    val name: String,
    val status: String,
    val version: String,
    @SerialName("api_version") val apiVersion: Int,
    val services: Map<String, Boolean> = emptyMap(),
    val features: Map<String, Boolean> = emptyMap(),
)

@Serializable
data class Region(val west: Double, val south: Double, val east: Double, val north: Double)

@Serializable
private data class PairAnswer(val token: String)

@Serializable
private data class Device(val id: String, val current: Boolean)

@Serializable
private data class Devices(val devices: List<Device>)

val AppJson = Json { ignoreUnknownKeys = true }

/**
 * The only way out of the phone. Requests to any address other than the
 * configured server fail before a connection is opened, including those of the
 * map renderer, which uses [http] too.
 */
class ServerClient(val base: HttpUrl, private val token: String?) {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .addInterceptor(Interceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (url.host != base.host || url.port != base.port || url.scheme != base.scheme) {
                throw IOException("Blocked a request to another host")
            }
            val signed = request.newBuilder().header("User-Agent", "equusMap")
            token?.let { signed.header("Authorization", "Bearer $it") }
            chain.proceed(signed.build())
        })
        .build()

    fun url(path: String): HttpUrl = base.newBuilder().addPathSegments(path).build()

    fun styleUrl(dark: Boolean): String = url("map/styles/${if (dark) "dark" else "light"}.json")
        .newBuilder().addQueryParameter("base", base.toString().trimEnd('/')).build().toString()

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

    /** Raw OSRM answer of the routing engine. */
    suspend fun route(body: JsonObject): String = post("api/v1/route", body.toString())

    suspend fun revokeThisDevice() {
        val current = decode<Devices>(get(url("api/v1/devices"))).devices.find { it.current } ?: return
        delete("api/v1/devices/${current.id}")
    }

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

    private suspend fun call(request: Request): String = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { response ->
                val text = response.body.string()
                if (!response.isSuccessful) throw ServerException(problemOf(response.code, text))
                text
            }
        } catch (e: CancellationException) {
            throw e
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
        status == 404 -> Problem.TOO_OLD // every address this app calls exists on a current server
        status == 403 && "invalid_code" in body -> Problem.WRONG_CODE
        status == 403 && "history_disabled" in body -> Problem.HISTORY_OFF
        status == 429 -> Problem.TOO_MANY_ATTEMPTS
        status == 503 -> Problem.PREPARING
        status == 400 && ("NoRoute" in body || "NoSegment" in body) -> Problem.NO_ROUTE
        else -> Problem.SERVER
    }

    companion object {
        /** Oldest server API this app can use. */
        const val API_VERSION = 1
        private val JSON = "application/json".toMediaType()
    }
}

/** Reads the GeoJSON answer of Photon. */
fun parsePlaces(text: String): List<Place> {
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
        Place(name, detail.joinToString(", "), lat, lon)
    }.distinctBy { it.name to it.detail }
}
