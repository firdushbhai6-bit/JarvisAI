package com.jarvis.ai.ollama

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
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
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One chat message in Ollama's /api/chat shape (role: system/user/assistant). */
data class OllamaMessage(val role: String, val content: String)

/** Why an Ollama call failed — the UI turns each kind into plain guidance. */
enum class OllamaErrorKind {
    /** Server address or model not filled in yet (user hasn't configured). */
    NOT_CONFIGURED,

    /** Server address text couldn't be parsed into http(s)://host[:port]. */
    INVALID_URL,

    /** Couldn't connect at all (host down, wrong address, firewall, ...). */
    UNREACHABLE,

    /** Server didn't answer in time (busy/loading local model, asleep PC). */
    TIMEOUT,

    /** Server answered 404 (or error JSON) saying the model isn't pulled. */
    MODEL_NOT_FOUND,

    /** Server answered another HTTP error; its error text is included. */
    HTTP_ERROR,

    /** Server answered 200 but the body had no readable reply. */
    BAD_RESPONSE
}

/** Readable Ollama failure. [message] is safe to show to the user as-is. */
class OllamaException(val kind: OllamaErrorKind, message: String) : Exception(message)

/**
 * Pure server-address helpers (no hard-coded model or host anywhere:
 * the user configures the address in Settings → AI Backend → Ollama).
 */
object OllamaUrls {

    /**
     * Normalizes a user-typed/pasted server address to
     * `scheme://authority[/path]` with no trailing slash, or null when it
     * can't be a usable base. Accepts a bare `192.168.1.10:11434` (adds
     * http://) and a pasted full endpoint (`.../api/chat`) by reducing it
     * to the server base.
     */
    fun normalize(raw: String): String? {
        var candidate = raw.trim()
        if (candidate.isBlank()) return null
        if (candidate.any { it.isWhitespace() }) return null
        for (suffix in listOf("/api/chat", "/api/tags")) {
            if (candidate.endsWith(suffix, ignoreCase = true)) {
                candidate = candidate.dropLast(suffix.length)
                break
            }
        }
        if (candidate.isBlank()) return null
        if (!candidate.contains("://")) candidate = "http://$candidate"
        val uri = try {
            URI(candidate)
        } catch (e: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val authority = uri.authority ?: return null
        if (uri.host.isNullOrBlank()) return null
        val path = (uri.path ?: "").trimEnd('/')
        return "$scheme://$authority$path"
    }

    /** Friendly, actionable explanation for an address [normalize] rejected. */
    fun describeProblem(raw: String): String = when {
        raw.isBlank() ->
            "No Ollama server address yet. In Settings → AI Backend (Ollama), " +
                "enter your computer's address (e.g. http://192.168.1.10:11434), " +
                "then tap Fetch models."

        raw.any { it.isWhitespace() } ->
            "That server address has spaces: \"$raw\". Enter it like " +
                "http://192.168.1.10:11434 with no spaces."

        else ->
            "That server address doesn't look valid: \"$raw\". Use " +
                "http://<your-computer-ip>:11434 — full steps are in " +
                "docs/OLLAMA_SETUP.md in the project repo."
    }

    fun tagsUrl(base: String): String = "$base/api/tags"
    fun chatUrl(base: String): String = "$base/api/chat"
}

/**
 * Minimal Ollama HTTP client (the app's optional LOCAL brain).
 *
 * Kept deliberately separate from the Gemini client: Gemini stays the
 * default and the only path that can execute tools. This client only
 * lists models (/api/tags) and chats (/api/chat, stream=false), and all
 * calls are cancellable exactly like GeminiClient (cancelling the
 * coroutine cancels the OkHttp Call; CancellationException is never
 * swallowed into a Result).
 */
class OllamaClient(
    private val http: OkHttpClient = defaultClient()
) {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /** Models currently pulled on the server. Empty = reachable, none pulled. */
    suspend fun listModels(serverUrlRaw: String): Result<List<String>> {
        val base = OllamaUrls.normalize(serverUrlRaw)
            ?: return Result.failure(invalidUrlError(serverUrlRaw))
        return runOllama(base) {
            val request = Request.Builder().url(OllamaUrls.tagsUrl(base)).get().build()
            executeCall(request).use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw httpError(response.code, body, base)
                parseOllamaModelNames(body)
            }
        }
    }

    /** Reachability check: returns how many models the server has pulled. */
    suspend fun ping(serverUrlRaw: String): Result<Int> =
        listModels(serverUrlRaw).map { it.size }

    /**
     * One non-streaming chat turn. [messages] should already contain the
     * system prompt (the brain builds it per active persona), prior
     * persona history, and the current user message last.
     */
    suspend fun chat(
        serverUrlRaw: String,
        model: String,
        messages: List<OllamaMessage>,
        temperature: Float? = null
    ): Result<String> {
        val base = OllamaUrls.normalize(serverUrlRaw)
            ?: return Result.failure(invalidUrlError(serverUrlRaw))
        val modelName = model.trim()
        if (modelName.isBlank()) {
            return Result.failure(
                OllamaException(
                    OllamaErrorKind.NOT_CONFIGURED,
                    "No Ollama model selected. In Settings → AI Backend (Ollama), " +
                        "tap Fetch models and pick one from your server (or type " +
                        "its exact name)."
                )
            )
        }
        if (messages.isEmpty()) {
            return Result.failure(
                OllamaException(
                    OllamaErrorKind.NOT_CONFIGURED,
                    "Nothing to send to Ollama yet — type a message first."
                )
            )
        }
        return runOllama(base) {
            val payload = buildOllamaChatRequest(modelName, messages, temperature)
            val request = Request.Builder()
                .url(OllamaUrls.chatUrl(base))
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            executeCall(request).use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code == 404) {
                    throw OllamaException(
                        OllamaErrorKind.MODEL_NOT_FOUND,
                        modelNotFoundMessage(modelName, base, extractOllamaErrorField(body))
                    )
                }
                if (!response.isSuccessful) throw httpError(response.code, body, base)
                val serverError = extractOllamaErrorField(body)
                if (serverError != null) {
                    val kind = if (serverError.contains("not found", ignoreCase = true)) {
                        OllamaErrorKind.MODEL_NOT_FOUND
                    } else {
                        OllamaErrorKind.HTTP_ERROR
                    }
                    throw OllamaException(
                        kind,
                        if (kind == OllamaErrorKind.MODEL_NOT_FOUND) {
                            modelNotFoundMessage(modelName, base, serverError)
                        } else {
                            "Ollama at $base reported an error: $serverError"
                        }
                    )
                }
                val reply = parseOllamaChatReply(body)
                if (reply.isNullOrBlank()) {
                    throw OllamaException(
                        OllamaErrorKind.BAD_RESPONSE,
                        "Ollama at $base answered, but its reply was empty or " +
                            "unreadable. Try again, or check the model on your " +
                            "computer (ollama ps) and pick another model in Settings."
                    )
                }
                reply
            }
        }
    }

    /** Executes [request] as a cancellable call, mirroring GeminiClient. */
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

    /** Maps transport failures to readable OllamaExceptions; never swallows cancellation. */
    private suspend fun <T> runOllama(base: String, block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: OllamaException) {
            Result.failure(e)
        } catch (e: SocketTimeoutException) {
            Result.failure(
                OllamaException(
                    OllamaErrorKind.TIMEOUT,
                    "Timed out waiting for Ollama at $base. A local model may " +
                        "still be loading or thinking — wait a moment and try " +
                        "again. If it always times out, try a smaller/faster " +
                        "model on your computer."
                )
            )
        } catch (e: IOException) {
            Result.failure(
                OllamaException(
                    OllamaErrorKind.UNREACHABLE,
                    "Can't reach Ollama at $base" +
                        (e.message?.let { " ($it)" } ?: "") +
                        ". Check: your computer is on, Ollama is running there, " +
                        "phone and computer are on the same Wi-Fi, and Ollama " +
                        "accepts network connections (OLLAMA_HOST=0.0.0.0:11434). " +
                        "Full steps: docs/OLLAMA_SETUP.md."
                )
            )
        }

    private fun invalidUrlError(raw: String): OllamaException = OllamaException(
        if (raw.isBlank()) OllamaErrorKind.NOT_CONFIGURED else OllamaErrorKind.INVALID_URL,
        OllamaUrls.describeProblem(raw)
    )

    private fun httpError(code: Int, body: String, base: String): OllamaException {
        val serverError = extractOllamaErrorField(body)
            ?: body.trim().takeIf { it.isNotBlank() }?.take(160)
        return OllamaException(
            OllamaErrorKind.HTTP_ERROR,
            "Ollama at $base returned HTTP $code" +
                (serverError?.let { ": $it" } ?: ".") +
                " Check the server address in Settings → AI Backend (Ollama)."
        )
    }

    private fun modelNotFoundMessage(model: String, base: String, serverError: String?): String =
        "Ollama server at $base doesn't have the model '$model' pulled yet" +
            (serverError?.let { " ($it)" } ?: "") +
            ". On your computer run: ollama pull $model — or pick a different " +
            "model in Settings → AI Backend (Ollama)."

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            // Local CPU models can legitimately think for a long while;
            // failing fast would break otherwise-working setups.
            .readTimeout(180, TimeUnit.SECONDS)
            .build()
    }
}

/** Builds the /api/chat request body (stream=false → one complete reply). */
internal fun buildOllamaChatRequest(
    model: String,
    messages: List<OllamaMessage>,
    temperature: Float?
): JSONObject {
    val messagesJson = JSONArray()
    messages.forEach { message ->
        messagesJson.put(
            JSONObject()
                .put("role", message.role)
                .put("content", message.content)
        )
    }
    val request = JSONObject()
        .put("model", model)
        .put("messages", messagesJson)
        .put("stream", false)
    if (temperature != null) {
        request.put("options", JSONObject().put("temperature", temperature.toDouble()))
    }
    return request
}

/** Parses GET /api/tags bodies; malformed input yields an empty list. */
internal fun parseOllamaModelNames(body: String): List<String> {
    val models = try {
        JSONObject(body).optJSONArray("models")
    } catch (e: Exception) {
        null
    } ?: return emptyList()
    val names = mutableListOf<String>()
    for (i in 0 until models.length()) {
        val name = models.optJSONObject(i)?.optString("name")?.trim().orEmpty()
        if (name.isNotBlank()) names += name
    }
    return names
}

/** Parses a /api/chat reply body; null when no readable content exists. */
internal fun parseOllamaChatReply(body: String): String? {
    val root = try {
        JSONObject(body)
    } catch (e: Exception) {
        return null
    }
    val fromMessage = root.optJSONObject("message")?.optString("content")
    val content = fromMessage?.takeIf { it.isNotBlank() }
        ?: root.optString("response").takeIf { it.isNotBlank() }
    return content
}

/** Extracts Ollama's {"error": "..."} field when present (HTTP errors and 200s alike). */
internal fun extractOllamaErrorField(body: String): String? {
    val root = try {
        JSONObject(body)
    } catch (e: Exception) {
        return null
    }
    return root.optString("error").trim().takeIf { it.isNotBlank() }
}
