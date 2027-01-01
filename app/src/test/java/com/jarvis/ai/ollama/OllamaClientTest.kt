package com.jarvis.ai.ollama

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Ollama (optional local backend) client contract, exercised against a
 * REAL local MockWebServer socket so URL building, JSON shapes and error
 * mapping are tested through actual OkHttp transport — same style as
 * GeminiClientCancellationTest. These tests prove the app-side contract;
 * they do NOT prove a real Ollama server on the user's PC works (that
 * needs the device + their server, see docs/OLLAMA_SETUP.md).
 */
class OllamaClientTest {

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

    private fun client(): OllamaClient = OllamaClient(
        http = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .build()
    )

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    private val sampleMessages = listOf(
        OllamaMessage("system", "You are JARVIS."),
        OllamaMessage("user", "Namaste, kaise ho?")
    )

    // ---------- URL normalization (pure) ----------

    @Test
    fun `normalize adds scheme, strips trailing slash and pasted endpoints`() {
        assertEquals("http://192.168.1.10:11434", OllamaUrls.normalize("192.168.1.10:11434"))
        assertEquals("http://192.168.1.10:11434", OllamaUrls.normalize("http://192.168.1.10:11434/"))
        assertEquals("http://192.168.1.10:11434", OllamaUrls.normalize("http://192.168.1.10:11434/api/chat"))
        assertEquals("http://192.168.1.10:11434", OllamaUrls.normalize("  http://192.168.1.10:11434/api/tags  "))
        assertEquals("https://ollama.example.com", OllamaUrls.normalize("https://ollama.example.com"))
    }

    @Test
    fun `normalize rejects blank, spaced and wrong-scheme addresses`() {
        assertNull(OllamaUrls.normalize(""))
        assertNull(OllamaUrls.normalize("   "))
        assertNull(OllamaUrls.normalize("http://192.168. 1.10:11434"))
        assertNull(OllamaUrls.normalize("ftp://192.168.1.10:11434"))
    }

    // ---------- /api/tags ----------

    @Test
    fun `listModels parses model names from tags response`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"models":[{"name":"llama3.2:latest"},{"name":"qwen2.5:7b"}]}"""
            )
        )
        val result = client().listModels(baseUrl())
        assertTrue(result.isSuccess)
        assertEquals(listOf("llama3.2:latest", "qwen2.5:7b"), result.getOrThrow())
        assertEquals("/api/tags", server.takeRequest().path)
    }

    @Test
    fun `listModels empty array is a reachable server with no models`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"models":[]}"""))
        val result = client().listModels(baseUrl())
        assertTrue(result.isSuccess)
        assertEquals(emptyList<String>(), result.getOrThrow())
    }

    @Test
    fun `ping returns the pulled model count`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"models":[{"name":"a"},{"name":"b"},{"name":"c"}]}"""
            )
        )
        val result = client().ping(baseUrl())
        assertTrue(result.isSuccess)
        assertEquals(3, result.getOrThrow())
    }

    // ---------- /api/chat ----------

    @Test
    fun `chat sends model messages and stream false and returns reply`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"model":"llama3.2:latest","message":{"role":"assistant","content":"Main theek hoon!"},"done":true}"""
            )
        )
        val result = client().chat(
            serverUrlRaw = baseUrl(),
            model = "llama3.2:latest",
            messages = sampleMessages,
            temperature = 0.7f
        )
        assertTrue(result.isSuccess)
        assertEquals("Main theek hoon!", result.getOrThrow())

        val recorded = server.takeRequest()
        assertEquals("/api/chat", recorded.path)
        val sentBody = org.json.JSONObject(recorded.body.readUtf8())
        assertEquals("llama3.2:latest", sentBody.optString("model"))
        assertEquals(false, sentBody.optBoolean("stream"))
        val sentMessages = sentBody.optJSONArray("messages")!!
        assertEquals(2, sentMessages.length())
        assertEquals("system", sentMessages.optJSONObject(0).optString("role"))
        assertEquals("user", sentMessages.optJSONObject(1).optString("role"))
        assertEquals(0.7, sentBody.optJSONObject("options").optDouble("temperature"), 0.001)
    }

    @Test
    fun `chat 404 maps to MODEL_NOT_FOUND with pull guidance`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(404).setBody(
                """{"error":"model 'nope' not found, try pulling it first"}"""
            )
        )
        val result = client().chat(baseUrl(), "nope", sampleMessages)
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as OllamaException
        assertEquals(OllamaErrorKind.MODEL_NOT_FOUND, err.kind)
        assertTrue(err.message!!.contains("ollama pull nope"))
    }

    @Test
    fun `chat blank model fails as NOT_CONFIGURED without any network call`() = runBlocking {
        val result = client().chat(baseUrl(), "  ", sampleMessages)
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as OllamaException
        assertEquals(OllamaErrorKind.NOT_CONFIGURED, err.kind)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `chat blank server fails as NOT_CONFIGURED with settings guidance`() = runBlocking {
        val result = client().chat("", "llama3.2", sampleMessages)
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as OllamaException
        assertEquals(OllamaErrorKind.NOT_CONFIGURED, err.kind)
        assertTrue(err.message!!.contains("Settings"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `chat invalid server fails as INVALID_URL`() = runBlocking {
        val result = client().chat("http://bad host:11434", "llama3.2", sampleMessages)
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as OllamaException
        assertEquals(OllamaErrorKind.INVALID_URL, err.kind)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `chat HTTP 500 surfaces the server error text`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(500).setBody("""{"error":"llama runner crashed"}""")
        )
        val result = client().chat(baseUrl(), "llama3.2", sampleMessages)
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as OllamaException
        assertEquals(OllamaErrorKind.HTTP_ERROR, err.kind)
        assertTrue(err.message!!.contains("llama runner crashed"))
    }

    @Test
    fun `chat empty reply body maps to BAD_RESPONSE`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"message":{"content":"  "}}""")
        )
        val result = client().chat(baseUrl(), "llama3.2", sampleMessages)
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as OllamaException
        assertEquals(OllamaErrorKind.BAD_RESPONSE, err.kind)
    }

    @Test
    fun `chat unreachable server maps to UNREACHABLE with setup hints`() = runBlocking {
        val result = client().chat("http://127.0.0.1:1", "llama3.2", sampleMessages)
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as OllamaException
        assertEquals(OllamaErrorKind.UNREACHABLE, err.kind)
        assertTrue(err.message!!.contains("OLLAMA_HOST"))
    }

    // ---------- Pure JSON helpers ----------

    @Test
    fun `chat request omits options when temperature is null`() {
        val body = buildOllamaChatRequest("m1", sampleMessages, null).toString()
        assertTrue(body.contains(""""model":"m1""""))
        assertTrue(!body.contains("options"))
    }

    @Test
    fun `parsers tolerate malformed bodies`() {
        assertEquals(emptyList<String>(), parseOllamaModelNames("not json"))
        assertNull(parseOllamaChatReply("not json"))
        assertNull(parseOllamaChatReply("""{"message":{}}"""))
        assertNull(extractOllamaErrorField("""{"ok":true}"""))
        assertEquals("boom", extractOllamaErrorField("""{"error":"boom"}"""))
    }
}
