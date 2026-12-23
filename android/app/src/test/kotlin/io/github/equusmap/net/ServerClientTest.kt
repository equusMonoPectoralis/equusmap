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
}
