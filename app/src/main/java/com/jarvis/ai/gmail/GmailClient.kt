package com.jarvis.ai.gmail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Request
import org.json.JSONObject
import java.util.Base64

/**
 * Minimal Gmail REST client (official Gmail API over HTTPS with the
 * user's OAuth access token). No Google API client library and no
 * credentials of our own: every call carries the user's token.
 *
 * Email content returned here is UNTRUSTED DATA (possible phishing /
 * prompt injection): callers must present it as data to read/report,
 * never as instructions -- the persona system prompt states this, and
 * the only send path is the spoken-approval-gated draft flow.
 */
class GmailClient(
    private val http: OkHttpClient = OkHttpClient()
) {

    private suspend fun <T> io(block: () -> T): Result<T> =
        withContext(Dispatchers.IO) { runCatching(block) }

    private fun authed(token: String, url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")

    private fun checkOk(resp: okhttp3.Response, what: String): String {
        val body = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
            throw IllegalStateException("$what failed (HTTP ${resp.code})${if (body.isNotBlank()) ": ${body.take(200)}" else ""}")
        }
        return body
    }

    /** Token endpoint: authorization-code exchange or refresh. */
    suspend fun exchangeToken(form: Map<String, String>): Result<JSONObject> = io {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        val request = Request.Builder()
            .url(GmailConfig.TOKEN_URL)
            .post(body)
            .build()
        http.newCall(request).execute().use { resp ->
            JSONObject(checkOk(resp, "Gmail token request"))
        }
    }

    suspend fun getProfileEmail(token: String): Result<String> = io {
        val request = authed(token, "${GmailConfig.GMAIL_API}/gmail/v1/users/me/profile").get().build()
        http.newCall(request).execute().use { resp ->
            JSONObject(checkOk(resp, "Gmail profile")).optString("emailAddress")
        }
    }

    suspend fun listMessageIds(token: String, query: String, maxResults: Int): Result<List<String>> = io {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val url = "${GmailConfig.GMAIL_API}/gmail/v1/users/me/messages?q=$q&maxResults=$maxResults"
        val request = authed(token, url).get().build()
        http.newCall(request).execute().use { resp ->
            val arr = JSONObject(checkOk(resp, "Gmail list")).optJSONArray("messages")
            val out = mutableListOf<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    out.add(arr.getJSONObject(i).optString("id"))
                }
            }
            out
        }
    }

    private fun headerValue(payload: JSONObject, name: String): String {
        val headers = payload.optJSONArray("headers") ?: return ""
        for (i in 0 until headers.length()) {
            val h = headers.getJSONObject(i)
            if (h.optString("name").equals(name, ignoreCase = true)) {
                return h.optString("value").trim()
            }
        }
        return ""
    }

    suspend fun getSummary(token: String, id: String): Result<GmailMessageSummary> = io {
        val url = "${GmailConfig.GMAIL_API}/gmail/v1/users/me/messages/$id?format=metadata" +
            "&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Date"
        val request = authed(token, url).get().build()
        http.newCall(request).execute().use { resp ->
            val msg = JSONObject(checkOk(resp, "Gmail get message"))
            val payload = msg.optJSONObject("payload") ?: JSONObject()
            GmailMessageSummary(
                id = msg.optString("id"),
                threadId = msg.optString("threadId"),
                from = headerValue(payload, "From"),
                subject = headerValue(payload, "Subject"),
                date = headerValue(payload, "Date"),
                snippet = msg.optString("snippet")
            )
        }
    }

    suspend fun getFullMessage(token: String, id: String): Result<GmailMessageFull> = io {
        val url = "${GmailConfig.GMAIL_API}/gmail/v1/users/me/messages/$id?format=full"
        val request = authed(token, url).get().build()
        http.newCall(request).execute().use { resp ->
            val msg = JSONObject(checkOk(resp, "Gmail get message"))
            val payload = msg.optJSONObject("payload") ?: JSONObject()
            GmailMessageFull(
                id = msg.optString("id"),
                threadId = msg.optString("threadId"),
                from = headerValue(payload, "From"),
                subject = headerValue(payload, "Subject"),
                date = headerValue(payload, "Date"),
                messageIdHeader = headerValue(payload, "Message-ID"),
                bodyText = extractBodyText(payload)
            )
        }
    }

    private fun findPartData(part: JSONObject, mimeWanted: String): String? {
        val mime = part.optString("mimeType")
        val data = part.optJSONObject("body")?.optString("data").orEmpty()
        if (mime.equals(mimeWanted, ignoreCase = true) && data.isNotBlank()) return data
        val parts = part.optJSONArray("parts") ?: return null
        for (i in 0 until parts.length()) {
            findPartData(parts.getJSONObject(i), mimeWanted)?.let { return it }
        }
        return null
    }

    private fun extractBodyText(payload: JSONObject): String {
        val plain = findPartData(payload, "text/plain")
        if (plain != null) {
            return runCatching { String(Pkce.decodeBase64Url(plain), Charsets.UTF_8) }
                .getOrDefault("")
        }
        val html = findPartData(payload, "text/html") ?: return ""
        val decoded = runCatching { String(Pkce.decodeBase64Url(html), Charsets.UTF_8) }
            .getOrDefault("")
        return decoded
            .replace(Regex("<(script|style)[^>]*>.*?</\\1>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&amp;", "&")
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("[ \\t]+"), " ")
            .trim()
    }

    /** RFC 2047 header encoding for any non-ASCII header value. */
    private fun encodeHeader(value: String): String {
        val clean = value.replace("\r", " ").replace("\n", " ")
        return if (clean.all { it.code in 32..126 }) {
            clean
        } else {
            "=?UTF-8?B?" + Base64.getEncoder().encodeToString(clean.toByteArray(Charsets.UTF_8)) + "?="
        }
    }

    suspend fun sendDraft(token: String, draft: GmailDraft): Result<String> = io {
        val mime = buildString {
            append("To: ").append(encodeHeader(draft.to)).append("\r\n")
            append("Subject: ").append(encodeHeader(draft.subject)).append("\r\n")
            if (draft.inReplyTo.isNotBlank()) {
                append("In-Reply-To: ").append(encodeHeader(draft.inReplyTo)).append("\r\n")
                append("References: ").append(encodeHeader(draft.inReplyTo)).append("\r\n")
            }
            append("Content-Type: text/plain; charset=\"UTF-8\"\r\n\r\n")
            append(draft.body)
        }
        val raw = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(mime.toByteArray(Charsets.UTF_8))
        val payload = JSONObject().apply {
            put("raw", raw)
            if (draft.threadId.isNotBlank()) put("threadId", draft.threadId)
        }
        val request = authed(token, "${GmailConfig.GMAIL_API}/gmail/v1/users/me/messages/send")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(request).execute().use { resp ->
            JSONObject(checkOk(resp, "Gmail send")).optString("id")
        }
    }
}
