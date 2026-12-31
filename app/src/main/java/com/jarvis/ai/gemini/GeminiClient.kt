package com.jarvis.ai.gemini

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Single shared Gemini client for JARVIS and MAYA (one API key/model config).
 *
 * P0-5: all network calls are cancellable — cancelling the calling
 * coroutine cancels the underlying OkHttp Call, responses are always
 * closed, and CancellationException is never swallowed into a Result.
 */
class GeminiClient(
    private val http: OkHttpClient = defaultClient(),
    private val baseUrl: String = DEFAULT_BASE_URL
) {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * Executes [request] as a cancellable suspending call. Cancelling the
     * coroutine cancels the OkHttp Call; a late response arriving after
     * cancellation is closed immediately instead of leaking.
     */
    private suspend fun executeCall(request: Request): Response =
        suspendCancellableCoroutine { cont ->
            val call = http.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isCancelled) {
                        cont.cancel()
                    } else {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isCancelled) {
                        response.close()
                        cont.cancel()
                    } else {
                        cont.resume(response)
                    }
                }
            })
        }

    /** runCatching that never swallows coroutine CancellationException. */
    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    suspend fun fetchAvailableModels(apiKey: String): Result<List<GeminiModelInfo>> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                require(apiKey.isNotBlank()) { "Gemini API key is empty." }
                val request = Request.Builder()
                    .url("$baseUrl/models?key=$apiKey")
                    .get()
                    .build()

                executeCall(request).use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IllegalStateException(parseApiError(response.code, body))
                    }
                    val root = JSONObject(body)
                    val modelsArray = root.optJSONArray("models") ?: JSONArray()
                    val result = mutableListOf<GeminiModelInfo>()
                    for (i in 0 until modelsArray.length()) {
                        val item = modelsArray.getJSONObject(i)
                        val methods = item.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                        var supportsGenerate = false
                        for (m in 0 until methods.length()) {
                            if (methods.optString(m) == "generateContent") {
                                supportsGenerate = true
                                break
                            }
                        }
                        if (supportsGenerate) {
                            val rawName = item.optString("name").removePrefix("models/")
                            if (rawName.contains("gemini", ignoreCase = true)) {
                                result.add(
                                    GeminiModelInfo(
                                        name = rawName,
                                        displayName = item.optString("displayName", rawName),
                                        description = item.optString("description", "")
                                    )
                                )
                            }
                        }
                    }
                    result.sortedByDescending { it.name }
                }
            }
        }

    suspend fun testConnection(apiKey: String, model: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                require(apiKey.isNotBlank()) { "Please enter your Gemini API key first." }
                val payload = JSONObject().apply {
                    put("contents", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", "Reply with: JARVIS ONLINE")))
                    }))
                    put("generationConfig", JSONObject().put("maxOutputTokens", 32))
                }
                val respJson = postGenerateContent(apiKey, model, payload)
                extractText(respJson).ifBlank { "Connection successful." }
            }
        }

    suspend fun generateWithTools(
        apiKey: String,
        model: String,
        systemInstruction: String,
        history: List<GeminiChatTurn>,
        userMessage: String,
        temperature: Float = 0.7f,
        screenSnapshotBase64: String? = null,
        isCancelled: () -> Boolean = { false },
        onStatus: (String) -> Unit = {},
        executeTool: suspend (GeminiToolCall) -> ToolExecutionResult
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            require(apiKey.isNotBlank()) {
                "Gemini API key is not configured. Please add your key in Settings."
            }

            val contents = JSONArray()
            history.takeLast(14).forEach { turn ->
                contents.put(JSONObject().apply {
                    put("role", turn.role)
                    put("parts", JSONArray().put(JSONObject().put("text", turn.text)))
                })
            }

            val userParts = JSONArray().apply {
                put(JSONObject().put("text", userMessage))
                if (!screenSnapshotBase64.isNullOrBlank()) {
                    put(JSONObject().apply {
                        put("inlineData", JSONObject().apply {
                            put("mimeType", "image/jpeg")
                            put("data", screenSnapshotBase64)
                        })
                    })
                }
            }
            contents.put(JSONObject().apply {
                put("role", "user")
                put("parts", userParts)
            })

            val tools = JSONArray().put(
                JSONObject().put("functionDeclarations", GeminiToolSchema.buildFunctionDeclarations())
            )

            var finalReply = ""
            var receivedFinalResponse = false
            for (step in 0 until 6) {
                currentCoroutineContext().ensureActive()
                if (isCancelled()) {
                    throw InterruptedException("Cancelled by user speech interruption.")
                }

                val payload = JSONObject().apply {
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
                    })
                    put("contents", contents)
                    put("tools", tools)
                    put("generationConfig", JSONObject().apply {
                        put("temperature", temperature.toDouble())
                        put("maxOutputTokens", 1024)
                    })
                }

                val responseJson = postGenerateContent(apiKey, model, payload)
                if (isCancelled()) {
                    throw InterruptedException("Cancelled by user speech interruption.")
                }

                val candidate = responseJson.optJSONArray("candidates")?.optJSONObject(0)
                    ?: throw IllegalStateException("Gemini returned no candidates.")
                val modelContent = candidate.optJSONObject("content")
                    ?: throw IllegalStateException("Gemini returned empty content.")
                contents.put(modelContent)

                val parts = modelContent.optJSONArray("parts") ?: JSONArray()
                val functionCalls = mutableListOf<GeminiToolCall>()
                val textChunks = mutableListOf<String>()

                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    if (part.has("functionCall")) {
                        val fc = part.getJSONObject("functionCall")
                        functionCalls.add(
                            GeminiToolCall(
                                name = fc.getString("name"),
                                args = fc.optJSONObject("args") ?: JSONObject()
                            )
                        )
                    } else if (part.has("text")) {
                        textChunks.add(part.getString("text"))
                    }
                }

                if (functionCalls.isEmpty()) {
                    finalReply = textChunks.joinToString("\n").trim()
                    receivedFinalResponse = finalReply.isNotBlank()
                    break
                }

                val functionResponseParts = JSONArray()
                for (call in functionCalls) {
                    if (isCancelled()) {
                        throw InterruptedException("Cancelled by user speech interruption.")
                    }
                    onStatus("Executing ${call.name}...")
                    val toolResult = try {
                        executeTool(call)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (cancelled: InterruptedException) {
                        throw cancelled
                    } catch (error: Exception) {
                        ToolExecutionResult(
                            success = false,
                            message = "Tool ${call.name} failed: ${error.message ?: error.javaClass.simpleName}"
                        )
                    }
                    currentCoroutineContext().ensureActive()
                    // P0-1: tool outputs are untrusted data for the model.
                    val delimitedMessage =
                        "<tool_output untrusted=\"true\">\n${toolResult.message}\n</tool_output>"
                    val responseJson = toolResult.toJson().apply {
                        put("message", delimitedMessage)
                    }
                    functionResponseParts.put(JSONObject().apply {
                        put("functionResponse", JSONObject().apply {
                            put("name", call.name)
                            put("response", responseJson)
                        })
                    })
                }

                contents.put(JSONObject().apply {
                    put("role", "user")
                    put("parts", functionResponseParts)
                })
            }

            if (!receivedFinalResponse) {
                throw IllegalStateException("Gemini tool loop ended without a final response.")
            }
            finalReply
        }
    }

    suspend fun generateWithSearchGrounding(
        apiKey: String,
        model: String,
        prompt: String,
        temperature: Float = 0.4f
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            require(apiKey.isNotBlank()) { "Gemini API key is not configured." }
            val payload = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                }))
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
                put("generationConfig", JSONObject().apply {
                    put("temperature", temperature.toDouble())
                    put("maxOutputTokens", 2048)
                })
            }
            val resp = postGenerateContent(apiKey, model, payload)
            extractText(resp).ifBlank { "No grounded answer returned." }
        }
    }

    private suspend fun postGenerateContent(apiKey: String, model: String, payload: JSONObject): JSONObject {
        val cleanModel = model.removePrefix("models/").ifBlank { "gemini-2.5-flash" }
        val request = Request.Builder()
            .url("$baseUrl/models/$cleanModel:generateContent?key=$apiKey")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        executeCall(request).use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(parseApiError(response.code, body))
            }
            return JSONObject(body)
        }
    }

    private fun extractText(resp: JSONObject): String {
        val parts = resp.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val t = parts.optJSONObject(i)?.optString("text").orEmpty()
            if (t.isNotBlank()) sb.append(t)
        }
        return sb.toString().trim()
    }

    private fun parseApiError(code: Int, body: String): String {
        val msg = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull().orEmpty()
        return when (code) {
            400 -> "Bad request (400): $msg"
            401, 403 -> "Invalid or unauthorized Gemini API key ($code): $msg"
            404 -> "Selected Gemini model not found ($code): $msg"
            429 -> "Gemini API quota/rate limit exceeded (429): $msg"
            else -> "Gemini API error ($code): ${msg.ifBlank { body.take(200) }}"
        }
    }
}
