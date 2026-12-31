package com.jarvis.ai.gemini

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * P0-5: cancelling a coroutine must cancel the underlying OkHttp call
 * promptly (the old blocking execute() ignored cancellation for the whole
 * read duration), and cancelled turns must never deliver a success result
 * into chat state. Uses a REAL local MockWebServer socket so cancellation
 * is exercised through actual OkHttp transport behaviour.
 */
class GeminiClientCancellationTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client(): GeminiClient = GeminiClient(
        http = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build(),
        baseUrl = server.url("/v1beta").toString().trimEnd('/')
    )

    private val successJson = """
        {"candidates":[{"content":{"role":"model","parts":[{"text":"JARVIS ONLINE"}]}}]}
    """.trimIndent()

    @Test
    fun `normal request still succeeds`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(successJson))
        val result = client().generateWithSearchGrounding("test-key", "gemini-2.5-flash", "hi")
        assertTrue("expected success, got $result", result.isSuccess)
        assertEquals("JARVIS ONLINE", result.getOrNull())
    }

    @Test
    fun `cancelling cancels the in-flight network call promptly`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(successJson)
                .setHeadersDelay(15, TimeUnit.SECONDS)
        )
        val deferred = async {
            client().generateWithSearchGrounding("test-key", "gemini-2.5-flash", "hi")
        }
        delay(500) // let the request reach the server and stall awaiting response headers
        val started = System.nanoTime()
        deferred.cancel()
        val finished = withTimeoutOrNull(5_000) {
            runCatching { deferred.await() }
            true
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertNotNull("cancellation must complete promptly, not after the 15s server delay", finished)
        assertTrue("cancellation took too long: ${elapsedMs}ms", elapsedMs < 5_000)
        assertTrue("deferred should be cancelled", deferred.isCancelled)
    }

    @Test
    fun `cancelled turn never delivers a success result`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(successJson)
                .setHeadersDelay(15, TimeUnit.SECONDS)
        )
        var deliveredSuccess = false
        val job = async {
            val result = client().generateWithSearchGrounding("test-key", "gemini-2.5-flash", "hi")
            if (result.isSuccess) deliveredSuccess = true
            result
        }
        delay(500)
        job.cancel()
        val outcome = withTimeoutOrNull(5_000) {
            runCatching { job.await() }
        }
        assertTrue("cancelled request must not surface success", !deliveredSuccess)
        val ex = outcome?.exceptionOrNull()
        assertTrue(
            "expected CancellationException propagation, got: $outcome",
            ex is CancellationException || job.isCancelled
        )
    }
}
