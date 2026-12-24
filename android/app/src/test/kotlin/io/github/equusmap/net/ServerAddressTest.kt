package io.github.equusmap.net

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressTest {
    @Test fun `https is the default`() {
        assertEquals("https://maps.example.com/", (checkAddress(" maps.example.com ") as AddressCheck.Secure).url.toString())
    }

    @Test fun `plain http needs a private address and a confirmation`() {
        for (ok in listOf("192.168.1.20:8080", "10.0.0.2", "172.16.0.1", "100.100.1.1", "nas", "nas.local", "[fd00::1]", "[::1]")) {
            assertTrue(ok, checkAddress("http://$ok") is AddressCheck.NeedsConfirmation)
        }
        for (bad in listOf("example.com", "8.8.8.8", "172.32.0.1", "100.128.0.1", "192.168.1.20.evil.com", "10.evil.com", "[2001:db8::1]")) {
            assertEquals(bad, AddressCheck.InsecurePublic, checkAddress("http://$bad"))
        }
    }

    @Test fun `address and port of a home server`() {
        assertEquals("http://192.168.1.20:8080/", (checkAddress("192.168.1.20:8080") as AddressCheck.NeedsConfirmation).url.toString())
        assertEquals("https://192.168.1.20/", (checkAddress("192.168.1.20") as AddressCheck.Secure).url.toString())
        assertEquals("https://maps.example.com:8443/", (checkAddress("maps.example.com:8443") as AddressCheck.Secure).url.toString())
        assertEquals("https://192.168.1.20:8443/", (checkAddress("https://192.168.1.20:8443") as AddressCheck.Secure).url.toString())
    }

    @Test fun `odd input is refused`() {
        for (bad in listOf("", "ftp://nas", "https://", "https://a b", "https://user@host", "https://host/?x=1")) {
            assertEquals(bad, AddressCheck.Invalid, checkAddress(bad))
        }
    }

    @Test fun `pairing link`() {
        assertEquals(
            PairLink("http://192.168.1.5:8080", "ABCD-EFGH"),
            parsePairLink("equusmap://pair?code=ABCD-EFGH&url=http%3A%2F%2F192.168.1.5%3A8080"),
        )
        assertNull(parsePairLink("https://pair?code=A&url=b"))
        assertNull(parsePairLink("equusmap://pair?code=A"))
        assertFalse(isPrivateHost("fdomain.com"))
    }

    @Test fun `the usual port is not shown`() {
        fun short(address: String) = address.toHttpUrl().short()
        assertEquals("maps.example.com", short("https://maps.example.com:443/"))
        assertEquals("maps.example.com:8443", short("https://maps.example.com:8443"))
        assertEquals("192.168.1.20", short("http://192.168.1.20:80"))
        assertEquals("192.168.1.20:8080/maps", short("http://192.168.1.20:8080/maps/"))
        assertEquals("[fd00::1]:8080", short("http://[fd00::1]:8080"))
    }
}
