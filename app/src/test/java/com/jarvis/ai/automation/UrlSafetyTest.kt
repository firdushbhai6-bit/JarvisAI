package com.jarvis.ai.automation

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class UrlSafetyTest {

    private fun rejected(url: String) {
        val v = UrlSafety.validatePublicUrl(url)
        assertTrue("expected Rejected for $url, got $v", v is UrlSafety.UrlVerdict.Rejected)
    }

    private fun allowed(url: String) {
        val v = UrlSafety.validatePublicUrl(url)
        assertTrue("expected Allowed for $url, got $v", v is UrlSafety.UrlVerdict.Allowed)
    }

    @Test
    fun `localhost is rejected`() {
        rejected("http://localhost/admin")
        rejected("http://localhost:8080/x")
        rejected("http://sub.localhost/x")
        rejected("http://127.0.0.1/x")
        rejected("http://127.5.0.9/x")
    }

    @Test
    fun `private network destinations are rejected`() {
        rejected("http://10.0.0.5/x")
        rejected("http://192.168.1.10/x")
        rejected("http://172.16.0.1/x")
        rejected("http://172.31.255.255/x")
        rejected("http://100.64.0.1/x")
        rejected("http://0.0.0.0/x")
        rejected("http://198.18.0.1/x")
        rejected("https://[fd00::1]/x")
        rejected("https://[fe80::1]/x")
        rejected("https://[::1]/x")
    }

    @Test
    fun `cloud metadata destinations are rejected`() {
        rejected("http://169.254.169.254/latest/meta-data/")
        rejected("http://100.100.100.200/latest/meta-data/")
    }

    @Test
    fun `ipv4-embedded ipv6 forms are judged by embedded address`() {
        rejected("http://[::ffff:10.1.2.3]/x")
        rejected("http://[64:ff9b::a9fe:a9fe]/x") // NAT64 of 169.254.169.254
        allowed("http://[::ffff:8.8.8.8]/x")
    }

    @Test
    fun `scheme and credential smuggling are rejected`() {
        rejected("file:///etc/passwd")
        rejected("ftp://93.184.216.34/file")
        rejected("gopher://93.184.216.34/")
        rejected("http://user:pass@93.184.216.34/x")
        rejected("//93.184.216.34/x")
    }

    @Test
    fun `public destinations remain allowed`() {
        allowed("https://93.184.216.34/path?q=1")
        allowed("http://172.32.0.1/x") // just outside 172.16/12
        allowed("https://[2606:2800:220:1:248:1893:25c8:1946]/")
    }

    @Test
    fun `private address classifier covers ranges directly`() {
        fun priv(ip: String) = UrlSafety.isPrivateOrReserved(InetAddress.getByName(ip))
        assertTrue(priv("10.1.2.3"))
        assertTrue(priv("192.168.0.1"))
        assertTrue(priv("169.254.169.254"))
        assertTrue(priv("::1"))
        assertTrue(priv("fe80::1"))
        assertTrue(priv("fd12::1"))
        assertFalse(priv("8.8.8.8"))
        assertFalse(priv("1.1.1.1"))
        assertFalse(priv("172.32.0.1"))
    }

    @Test
    fun `safe dns rejects private resolutions`() {
        val fakeDelegate = object : okhttp3.Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                if (hostname == "rebind.example") {
                    listOf(InetAddress.getByName("10.9.9.9"))
                } else {
                    listOf(InetAddress.getByName("93.184.216.34"))
                }
        }
        val dns = UrlSafety.SafeDns(delegate = fakeDelegate)
        assertEquals(1, dns.lookup("good.example").size)
        var threw = false
        try {
            dns.lookup("rebind.example")
        } catch (e: Exception) {
            threw = true
        }
        assertTrue("SafeDns must reject private resolution (rebinding defence)", threw)
        var threwLocal = false
        try {
            dns.lookup("localhost")
        } catch (e: Exception) {
            threwLocal = true
        }
        assertTrue(threwLocal)
    }

    @Test
    fun `oversized responses are stopped while streaming`() {
        val big = "x".repeat(5000)
        val body = big.toResponseBody("text/html".toMediaType())
        var threw = false
        try {
            UrlSafety.readBodyLimited(body, maxBytes = 1024)
        } catch (e: IllegalStateException) {
            threw = true
        }
        assertTrue("oversized body must abort", threw)

        val small = "hello".toResponseBody("text/html".toMediaType())
        assertEquals("hello", UrlSafety.readBodyLimited(small, maxBytes = 1024).toString(Charsets.UTF_8))
    }

    @Test
    fun `dangerous content types are rejected`() {
        assertTrue(UrlSafety.isAllowedContentType("text/html; charset=utf-8"))
        assertTrue(UrlSafety.isAllowedContentType("text/plain"))
        assertTrue(UrlSafety.isAllowedContentType(null))
        assertFalse(UrlSafety.isAllowedContentType("image/png"))
        assertFalse(UrlSafety.isAllowedContentType("application/octet-stream"))
        assertFalse(UrlSafety.isAllowedContentType("video/mp4"))
    }

    // ---- Round 2 FIX 3: open_url normalization + validation ----

    private fun openCandidate(raw: String): UrlSafety.UrlVerdict? =
        UrlSafety.normalizeWebUrl(raw)?.let { UrlSafety.validatePublicUrl(it) }

    @Test
    fun `normalizeWebUrl locks scheme to http and https`() {
        assertEquals("https://example.com/page?q=1", UrlSafety.normalizeWebUrl("example.com/page?q=1"))
        assertEquals("https://93.184.216.34/path", UrlSafety.normalizeWebUrl("https://93.184.216.34/path"))
        assertEquals(null, UrlSafety.normalizeWebUrl("ftp://93.184.216.34/file"))
        assertEquals(null, UrlSafety.normalizeWebUrl("file:///etc/passwd"))
        assertEquals(null, UrlSafety.normalizeWebUrl("intent://scan#Intent;scheme=zxing;end"))
        assertEquals(null, UrlSafety.normalizeWebUrl(""))
        assertEquals(null, UrlSafety.normalizeWebUrl("   "))
    }

    @Test
    fun `open_url style inputs are blocked for local and metadata targets`() {
        assertTrue(openCandidate("http://127.0.0.1/admin") is UrlSafety.UrlVerdict.Rejected)
        assertTrue(openCandidate("localhost:8080/admin") is UrlSafety.UrlVerdict.Rejected)
        assertTrue(openCandidate("192.168.1.1/router") is UrlSafety.UrlVerdict.Rejected)
        assertTrue(openCandidate("169.254.169.254/latest/meta-data/") is UrlSafety.UrlVerdict.Rejected)
        assertTrue(openCandidate("http://[::1]/x") is UrlSafety.UrlVerdict.Rejected)
        // Non-http(s) scheme can never even be normalized into a candidate:
        assertEquals(null, openCandidate("ftp://93.184.216.34/file"))
    }

    @Test
    fun `open_url style public links remain allowed`() {
        assertTrue(openCandidate("https://93.184.216.34/path?q=1") is UrlSafety.UrlVerdict.Allowed)
        assertTrue(openCandidate("93.184.216.34/article") is UrlSafety.UrlVerdict.Allowed)
    }

}
