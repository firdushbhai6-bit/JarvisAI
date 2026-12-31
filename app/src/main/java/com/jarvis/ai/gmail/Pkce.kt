package com.jarvis.ai.gmail

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * PKCE (RFC 7636) helpers for the Gmail OAuth flow. Native-app OAuth
 * (RFC 8252) uses a public client + PKCE verifier, so no client secret
 * is ever needed or stored in the app.
 */
object Pkce {

    private val random = SecureRandom()

    fun newCodeVerifier(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return base64Url(bytes)
    }

    /** S256 code challenge for [verifier] per RFC 7636 §4.2. */
    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return base64Url(digest)
    }

    fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** Gmail API returns base64url body data, sometimes without padding. */
    fun decodeBase64Url(text: String): ByteArray {
        val padded = text + "=".repeat((4 - text.length % 4) % 4)
        return Base64.getUrlDecoder().decode(padded)
    }
}
