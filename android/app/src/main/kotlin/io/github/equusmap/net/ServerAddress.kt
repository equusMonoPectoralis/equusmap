package io.github.equusmap.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed interface AddressCheck {
    data class Secure(val url: HttpUrl) : AddressCheck

    /** Plain HTTP on a private network: allowed once the user confirms. */
    data class NeedsConfirmation(val url: HttpUrl) : AddressCheck

    /** Plain HTTP to a public address: refused. */
    data object InsecurePublic : AddressCheck
    data object Invalid : AddressCheck
}

fun checkAddress(input: String): AddressCheck {
    val text = input.trim()
    if (text.isEmpty()) return AddressCheck.Invalid
    val https = "https://$text".toHttpUrlOrNull()
    // 192.168.1.20:8080 is what a home server shows: plain HTTP, still to be confirmed.
    val homeServer = https != null && https.port != 443 && isPrivateHost(https.host)
    val url = when {
        "://" in text -> text.toHttpUrlOrNull()
        homeServer -> "http://$text".toHttpUrlOrNull()
        else -> https
    }
    if (url == null || url.query != null || url.username.isNotEmpty()) return AddressCheck.Invalid
    val clean = url.newBuilder().fragment(null).build()
    return when {
        clean.isHttps -> AddressCheck.Secure(clean)
        isPrivateHost(clean.host) -> AddressCheck.NeedsConfirmation(clean)
        else -> AddressCheck.InsecurePublic
    }
}

/** Home networks, VPN ranges (Tailscale uses 100.64.0.0/10) and local names. Never asks a DNS server. */
fun isPrivateHost(host: String): Boolean {
    val h = host.lowercase()
    if (":" in h) {
        return h == "::1" || h.startsWith("fc") || h.startsWith("fd") || Regex("^fe[89ab]").containsMatchIn(h)
    }
    val parts = h.split(".")
    val ip = parts.mapNotNull { it.toIntOrNull() }
    if (parts.size == 4 && ip.size == 4) {
        val (a, b) = ip
        return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
            (a == 169 && b == 254) || (a == 100 && b in 64..127)
    }
    return "." !in h || listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".ts.net").any(h::endsWith)
}

/** The address as people write it: no "https://", and a port only when it is not the usual one. */
fun HttpUrl.short(): String = toString().substringAfter("://").trimEnd('/')

data class PairLink(val address: String, val code: String)

/** Content of the QR code: equusmap://pair?url=...&code=... */
fun parsePairLink(text: String): PairLink? {
    if (!text.startsWith("equusmap://pair?")) return null
    val url = text.replaceFirst("equusmap://", "https://").toHttpUrlOrNull() ?: return null
    val address = url.queryParameter("url") ?: return null
    val code = url.queryParameter("code") ?: return null
    return PairLink(address, code)
}
