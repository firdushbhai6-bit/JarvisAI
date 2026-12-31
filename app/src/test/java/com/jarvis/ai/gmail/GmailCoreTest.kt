package com.jarvis.ai.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure Gmail core logic: PKCE (RFC 7636 test vector), base64url padding
 * tolerance, draft JSON round-trip (the encrypted draft store format),
 * and least-privilege scope discipline.
 */
class GmailCoreTest {

    @Test
    fun `RFC7636 appendix B S256 challenge vector`() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
        )
    }

    @Test
    fun `verifier is 43 url-safe chars and challenges differ`() {
        val v = Pkce.newCodeVerifier()
        assertEquals(43, v.length)
        assertTrue(v.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertTrue(Pkce.challenge(v) != Pkce.challenge(Pkce.newCodeVerifier()))
    }

    @Test
    fun `base64url decode tolerates missing padding`() {
        val encoded = Pkce.base64Url("Hello, Gmail!".toByteArray(Charsets.UTF_8))
        assertEquals("Hello, Gmail!", String(Pkce.decodeBase64Url(encoded), Charsets.UTF_8))
        val stripped = encoded.trimEnd('=')
        assertEquals("Hello, Gmail!", String(Pkce.decodeBase64Url(stripped), Charsets.UTF_8))
    }

    @Test
    fun `draft JSON round-trips exactly`() {
        val draft = GmailDraft(
            id = "d-1",
            to = "rahul@example.com",
            subject = "Re: कल का plan",
            body = "ठीक है, कल मिलते हैं।",
            threadId = "t-9",
            inReplyTo = "<abc@mail>",
            createdAtMs = 123456789L
        )
        assertEquals(draft, GmailDraft.fromJson(draft.toJson()))
    }

    @Test
    fun `scopes are least privilege readonly plus send`() {
        assertEquals(
            setOf(
                "https://www.googleapis.com/auth/gmail.readonly",
                "https://www.googleapis.com/auth/gmail.send"
            ),
            GmailConfig.SCOPES.toSet()
        )
        assertEquals("com.jarvis.ai:/oauth2redirect", GmailConfig.REDIRECT_URI)
    }
}
