package com.jarvis.ai.automation

import okhttp3.Dns
import okhttp3.ResponseBody
import okio.Buffer
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException

/**
 * SSRF protections for outbound web research fetches (P0-6).
 *
 * Defence in depth:
 * 1. URL validation (scheme, credentials, host) before any request.
 * 2. [SafeDns] validates EVERY resolution at connection time — including
 *    redirect hops — so DNS-rebinding/redirect bypasses to private targets
 *    are rejected by OkHttp itself before a socket connects.
 * 3. Streaming body cap — responses are never read unbounded.
 */
object UrlSafety {

    /** Hard cap on any single fetched body (bytes). */
    const val MAX_RESPONSE_BYTES: Int = 2_000_000

    sealed interface UrlVerdict {
        data object Allowed : UrlVerdict
        data class Rejected(val reason: String) : UrlVerdict
    }

    /**
     * Normalizes a model/user-supplied web address for [validatePublicUrl]:
     * bare hosts get an https:// prefix; anything with an explicit non-http
     * scheme (file:, ftp:, javascript:, intent:, …) returns null so callers
     * fail closed. Pure function — unit-testable without network.
     */
    fun normalizeWebUrl(rawUrl: String): String? {
        val raw = rawUrl.trim()
        if (raw.isEmpty()) return null
        val lower = raw.lowercase()
        return when {
            lower.startsWith("http://") || lower.startsWith("https://") -> raw
            raw.contains("://") -> null
            else -> "https://$raw"
        }
    }

    /**
     * Validates [rawUrl] for a public-web fetch. Literal-IP hosts are
     * checked directly; hostnames are resolved and EVERY resolved address
     * must be public. (SafeDns re-checks at connect time regardless.)
     */
    fun validatePublicUrl(rawUrl: String): UrlVerdict {
        val uri = try {
            URI(rawUrl)
        } catch (e: Exception) {
            return UrlVerdict.Rejected("Malformed URL.")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return UrlVerdict.Rejected("Only http/https URLs are allowed.")
        }
        if (uri.userInfo != null) {
            return UrlVerdict.Rejected("URLs with embedded credentials are not allowed.")
        }
        val host = uri.host?.lowercase()?.trimEnd('.')
            ?: return UrlVerdict.Rejected("URL has no host.")

        if (host == "localhost" || host.endsWith(".localhost")) {
            return UrlVerdict.Rejected("Localhost destinations are blocked.")
        }

        val literalIp = parseLiteralIp(host)
        if (literalIp != null) {
            return if (isPrivateOrReserved(literalIp)) {
                UrlVerdict.Rejected("Private/reserved IP destinations are blocked.")
            } else {
                UrlVerdict.Allowed
            }
        }

        val resolved = try {
            InetAddress.getAllByName(host)
        } catch (e: Exception) {
            return UrlVerdict.Rejected("Host could not be resolved.")
        }
        if (resolved.isEmpty()) return UrlVerdict.Rejected("Host could not be resolved.")
        return if (resolved.any { isPrivateOrReserved(it) }) {
            UrlVerdict.Rejected("Host resolves to a private/reserved address.")
        } else {
            UrlVerdict.Allowed
        }
    }

    private fun parseLiteralIp(host: String): InetAddress? {
        val candidate = host.removeSurrounding("[", "]")
        // IPv4 dotted-quad literal: parse ourselves (no DNS involved).
        val parts = candidate.split('.')
        if (parts.size == 4 && parts.all { it.length in 1..3 && it.all(Char::isDigit) }) {
            val bytes = ByteArray(4)
            var ok = true
            for (i in 0..3) {
                val v = parts[i].toIntOrNull()
                if (v == null || v !in 0..255) { ok = false; break }
                bytes[i] = v.toByte()
            }
            if (ok) return InetAddress.getByAddress(bytes)
        }
        // Bracketed/stringy IPv6 literal: getByName parses locally, no DNS.
        if (candidate.contains(':')) {
            return runCatching { InetAddress.getByName(candidate) }.getOrNull()
        }
        return null
    }

    /** True for loopback, private, link-local, CGNAT, multicast, reserved, unspecified. */
    fun isPrivateOrReserved(address: InetAddress): Boolean {
        if (address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isAnyLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        val bytes = address.address
        return when (address) {
            is Inet4Address -> isPrivateIpv4(bytes)
            is Inet6Address -> isPrivateIpv6(bytes)
            else -> true // unknown family: fail closed
        }
    }

    private fun isPrivateIpv4(b: ByteArray): Boolean {
        if (b.size != 4) return true
        val a = b[0].toInt() and 0xFF
        val bb = b[1].toInt() and 0xFF
        return when {
            a == 0 -> true                                   // 0.0.0.0/8 "this host"
            a == 10 -> true                                  // 10/8 private
            a == 127 -> true                                 // loopback
            a == 100 && bb in 64..127 -> true                // CGNAT 100.64/10
            a == 169 && bb == 254 -> true                    // link-local (incl. 169.254.169.254 metadata)
            a == 172 && bb in 16..31 -> true                 // 172.16/12 private
            a == 192 && bb == 0 -> true                      // 192.0.0/24 + 192.0.2/24 TEST-NET-1
            a == 192 && bb == 88 -> true                     // 192.88.99/24 deprecated relay
            a == 192 && bb == 168 -> true                    // 192.168/16 private
            a == 198 && (bb == 18 || bb == 19) -> true       // benchmarking 198.18/15
            a == 198 && bb == 51 -> true                     // TEST-NET-2
            a == 203 && bb == 0 -> true                      // TEST-NET-3
            a >= 224 -> true                                 // multicast + reserved (incl. 255.255.255.255)
            else -> false
        }
    }

    private fun isPrivateIpv6(b: ByteArray): Boolean {
        if (b.size != 16) return true
        // :: (unspecified) and ::1 (loopback) handled by Inet6Address checks
        // via isAnyLocalAddress/isLoopbackAddress above; keep byte checks too.
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        // IPv4-embedding forms — judge by embedded v4:
        // ::ffff:a.b.c.d (mapped) and 64:ff9b::a.b.c.d (NAT64 well-known prefix)
        val isMapped = (0..9).all { b[it].toInt() == 0 } &&
            b[10].toInt() == (-1) && b[11].toInt() == (-1)
        val isNat64 = b[0].toInt() == 0 && b[1].toInt() == 0x64 &&
            b[2].toInt() == (-1) && b[3].toInt() == 0x9B.toByte().toInt() &&
            (4..11).all { b[it].toInt() == 0 }
        if (isMapped || isNat64) {
            return isPrivateIpv4(b.copyOfRange(12, 16))
        }
        return when {
            (b0 and 0xFE) == 0xFC -> true   // fc00::/7 unique-local
            b0 == 0xFE && (b1 and 0xC0) == 0x80 -> true // fe80::/10 link-local
            b0 == 0xFF -> true              // ff00::/8 multicast
            b0 == 0x00 && b1 == 0x00 -> true // ::/128 unspecified region head (covers ::1 forms not caught above)
            else -> false
        }
    }

    /**
     * OkHttp Dns that rejects any resolution containing a private/reserved
     * address. Applied to every connection (original host AND redirect hops),
     * which closes DNS-rebinding gaps between URL validation and connect.
     */
    class SafeDns(private val delegate: Dns = Dns.SYSTEM) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val lower = hostname.lowercase().trimEnd('.')
            if (lower == "localhost" || lower.endsWith(".localhost")) {
                throw UnknownHostException("Blocked local destination: $hostname")
            }
            val resolved = delegate.lookup(hostname)
            if (resolved.any { isPrivateOrReserved(it) }) {
                throw UnknownHostException("Blocked private/reserved destination: $hostname")
            }
            return resolved
        }
    }

    fun isAllowedContentType(contentType: String?): Boolean {
        if (contentType.isNullOrBlank()) return true
        val ct = contentType.substringBefore(';').trim().lowercase()
        return ct.startsWith("text/") ||
            ct == "application/xhtml+xml" ||
            ct == "application/json" ||
            ct == "application/xml"
    }

    /**
     * Reads [body] fully but stops (throws) as soon as more than [maxBytes]
     * would be consumed. Never buffers unbounded untrusted content.
     */
    fun readBodyLimited(body: ResponseBody, maxBytes: Int = MAX_RESPONSE_BYTES): ByteArray {
        body.contentLength().takeIf { it > maxBytes }?.let {
            throw IllegalStateException("Response too large.")
        }
        val sink = Buffer()
        body.source().use { source ->
            while (true) {
                val chunk = Buffer()
                val read = source.read(chunk, 8192)
                if (read == -1L) break
                if (sink.size + read > maxBytes) {
                    throw IllegalStateException("Response too large.")
                }
                sink.write(chunk, read)
            }
        }
        return sink.readByteArray()
    }
}
