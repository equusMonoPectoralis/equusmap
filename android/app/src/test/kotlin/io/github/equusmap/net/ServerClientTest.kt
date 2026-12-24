package io.github.equusmap.net

import java.io.IOException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class ServerClientTest {
    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()
    private val server = MockWebServer()
    private val other = MockWebServer()

    @Before fun start() { server.start(); other.start() }

    @After fun stop() { server.close(); other.close() }

    private fun client() = ServerClient(server.url("/"), "secret")

    private fun problem(code: Int, body: String, call: suspend ServerClient.() -> Unit): Problem {
        server.enqueue(MockResponse(code = code, body = body))
        return assertThrows(ServerException::class.java) { runBlocking { client().call() } }.problem
    }

    @Test fun `requests to another host never leave`() {
        assertThrows(IOException::class.java) {
            client().http.newCall(Request.Builder().url(other.url("/tile")).build()).execute()
        }
        assertEquals(0, other.requestCount)
    }

    @Test fun `redirects are not followed`() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", other.url("/")).build())
        assertThrows(ServerException::class.java) { runBlocking { client().region() } }
        assertEquals(0, other.requestCount)
    }

    @Test fun `token goes in the header, not in the address`() = runBlocking {
        server.enqueue(MockResponse(body = """{"features":[]}"""))
        client().search("rue", 48.0 to 2.0, "en")
        val sent = server.takeRequest()
        assertEquals("Bearer secret", sent.headers["Authorization"])
        assertEquals("/api/v1/search?q=rue&lang=en&lat=48.0&lon=2.0", sent.target)
    }

    @Test fun `problems are understandable`() {
        assertEquals(Problem.SIGNED_OUT, problem(401, "{}") { region() })
        assertEquals(Problem.WRONG_CODE, problem(403, """{"error":{"code":"invalid_code"}}""") { pair("x", "y") })
        assertEquals(Problem.PREPARING, problem(503, "{}") { region() })
        assertEquals(Problem.NOT_EQUUSMAP, problem(404, "<html>") { health() })
        assertEquals(Problem.NOT_EQUUSMAP, problem(200, "<html>") { health() })
        assertEquals(Problem.TOO_OLD, problem(200, """{"name":"equusmap","status":"ok","version":"0","api_version":0}""") { health() })
        val closed = server.url("/")
        server.close()
        assertEquals(
            Problem.UNREACHABLE,
            assertThrows(ServerException::class.java) { runBlocking { ServerClient(closed, null).health() } }.problem,
        )
    }

    @Test fun `style asks for the address in use`() {
        val c = ServerClient(server.url("/maps/"), null)
        assertEquals("/maps/map/styles/dark.json", okhttp3.HttpUrl.Companion.run { c.styleUrl(true).toHttpUrl() }.encodedPath)
    }

    @Test fun `places are named even without a name`() {
        val places = parsePlaces(
            """{"features":[
            {"geometry":{"coordinates":[7.42,43.74]},"properties":{"housenumber":"7","street":"Avenue de la Costa","postcode":"98000","city":"Monaco","country":"Monaco"}},
            {"geometry":{"coordinates":[7.42,43.74]},"properties":{"name":"Casino","city":"Monaco"}},
            {"geometry":{"coordinates":[]},"properties":{"name":"broken"}}]}""",
        )
        assertEquals(listOf("7 Avenue de la Costa" to "98000 Monaco, Monaco", "Casino" to "Monaco"), places.map { it.name to it.detail })
    }

    private val content = "0123456789".repeat(100)
    private val sha = java.security.MessageDigest.getInstance("SHA-256").digest(content.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    @Test fun `a download goes on where it stopped`() = runBlocking {
        val dest = folder.newFile("map").apply { delete() }
        java.io.File(dest.path + "." + sha.take(16)).writeText(content.take(300))
        server.enqueue(MockResponse(code = 206, body = content.drop(300)))
        var seen = 0L
        client().download("f", dest, sha) { seen = it }
        assertEquals(content, dest.readText())
        assertEquals(1000L, seen)
        val sent = server.takeRequest()
        assertEquals("bytes=300-", sent.headers["Range"])
        assertEquals("\"$sha\"", sent.headers["If-Range"])
    }

    @Test fun `a file that changed on the server starts again`() = runBlocking {
        val dest = folder.newFile("map").apply { delete() }
        java.io.File(dest.path + "." + sha.take(16)).writeText("something else")
        server.enqueue(MockResponse(code = 200, body = content))
        client().download("f", dest, sha) {}
        assertEquals(content, dest.readText())
    }

    @Test fun `a damaged file is refused and not kept`() {
        val dest = folder.newFile("map").apply { delete() }
        assertEquals(Problem.INTERRUPTED, problem(200, "damaged") { download("f", dest, sha) {} })
        assertEquals(emptyList<String>(), folder.root.list().orEmpty().toList())
    }

    @Test fun `a cut connection is tried again`() = runBlocking {
        val dest = folder.newFile("map").apply { delete() }
        server.enqueue(MockResponse(code = 502))
        server.enqueue(MockResponse(code = 200, body = content))
        client().download("f", dest, sha) {}
        assertEquals(content, dest.readText())
    }

    @Test fun `offline answers of the server are understood`() {
        assertEquals(Problem.EMPTY_AREA, problem(404, """{"error":{"code":"empty_area"}}""") { requestArea(Region(1.0, 1.0, 2.0, 2.0)) })
        assertEquals(Problem.AREA_GONE, problem(404, """{"error":{"code":"unknown_area"}}""") { areaJob("x") })
        assertEquals(Problem.UNREACHABLE, problem(502, "Bad gateway") { region() })
    }

    @Test fun `the phone is told when nothing answers`() {
        var failures = 0
        val c = client().apply { onFailure = { failures++ } }
        server.close()
        assertThrows(ServerException::class.java) { runBlocking { c.region() } }
        assertEquals(1, failures)
    }

    @Test fun `the engine is asked for the chosen way of travelling`() {
        val asked = io.github.equusmap.data.TravelMode.entries.filter { it != io.github.equusmap.data.TravelMode.TRANSIT }.map { routeRequest(listOf(Point(1.0, 2.0), Point(3.0, 4.0)), it, "en", 0)["costing"].toString() }
        assertEquals(listOf("\"auto\"", "\"bicycle\"", "\"pedestrian\""), asked)
    }

    @Test fun `a way too long is not a server error`() =
        assertEquals(Problem.TOO_FAR, problem(400, """{"code":"DistanceExceeded","message":"Path distance exceeds the max distance limit"}""") { route(routeRequest(listOf(Point(1.0, 2.0), Point(3.0, 4.0)), io.github.equusmap.data.TravelMode.WALK, "en", 0)) })

    @Test fun `places along a route tell where they are and the time they add`() = runBlocking {
        server.enqueue(MockResponse(body = """{"features":[{"geometry":{"coordinates":[2.5,48.5]},"properties":{"name":"Fuel","city":"Town","along_meters":12000,"detour_seconds":90}}]}"""))
        val found = client().along("fuel", listOf(Point(48.0, 2.0), Point(49.0, 3.0)), io.github.equusmap.data.TravelMode.CAR, "fr", 10).single()
        assertEquals("Fuel", found.place.name)
        assertEquals(12_000.0, found.meters, 0.0)
        assertEquals(90.0, found.detourSeconds, 0.0)
        assertEquals("""{"kind":"fuel","costing":"auto","lang":"fr","limit":10,"points":[[48.0,2.0],[49.0,3.0]]}""", server.takeRequest().body?.utf8())
    }

    @Test fun `stops are asked in their order`() {
        val asked = routeRequest(listOf(Point(1.0, 2.0), Point(3.0, 4.0), Point(5.0, 6.0)), io.github.equusmap.data.TravelMode.CAR, "en", 0, 90.0)["locations"].toString()
        assertEquals("""[{"lat":1.0,"lon":2.0,"heading":90,"heading_tolerance":60},{"lat":3.0,"lon":4.0},{"lat":5.0,"lon":6.0}]""", asked)
    }

    @Test fun `a reachable area keeps its holes and its parts`() {
        val ring = "[[2.0,48.0],[3.0,48.0],[3.0,49.0],[2.0,48.0]]"
        val found = parsePolygons("""{"features":[{"geometry":{"type":"Polygon","coordinates":[$ring,$ring]}},{"geometry":{"type":"MultiPolygon","coordinates":[[$ring],[$ring]]}}]}""")
        assertEquals(listOf(2, 1, 1), found.map { it.size })
        assertEquals(Point(48.0, 2.0), found[0][0][0])
        assertEquals(Problem.SERVER, assertThrows(ServerException::class.java) { parsePolygons("{}") }.problem)
    }
}
