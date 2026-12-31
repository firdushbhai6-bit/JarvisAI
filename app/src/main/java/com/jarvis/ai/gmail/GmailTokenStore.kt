package com.jarvis.ai.gmail

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/**
 * Encrypted storage for Gmail OAuth tokens, prepared drafts, seen-message
 * ids and pending mail summaries. Mirrors SecureConfigStore's fail-closed
 * pattern: values live in Android-Keystore-backed EncryptedSharedPreferences
 * when available; otherwise in memory only (never plaintext on disk) --
 * tokens then simply do not survive a restart and the user reconnects.
 * Gmail passwords are never handled or stored anywhere in the app.
 */
class GmailTokenStore(context: Context) {

    private val memory = mutableMapOf<String, String>()
    private val prefs: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "jarvis_gmail_store",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        null // fail closed: in-memory only, nothing reaches disk unencrypted
    }

    private fun put(key: String, value: String?) {
        if (prefs != null) {
            prefs.edit().apply {
                if (value == null) remove(key) else putString(key, value)
            }.apply()
        } else {
            synchronized(memory) {
                if (value == null) memory.remove(key) else memory[key] = value
            }
        }
    }

    private fun get(key: String): String? =
        prefs?.getString(key, null) ?: synchronized(memory) { memory[key] }

    // ---- OAuth tokens -------------------------------------------------

    var accessToken: String?
        get() = get(KEY_ACCESS_TOKEN)
        set(value) = put(KEY_ACCESS_TOKEN, value)

    var refreshToken: String?
        get() = get(KEY_REFRESH_TOKEN)
        set(value) = put(KEY_REFRESH_TOKEN, value)

    var accountEmail: String?
        get() = get(KEY_ACCOUNT_EMAIL)
        set(value) = put(KEY_ACCOUNT_EMAIL, value)

    var accessExpiresAtEpochSec: Long
        get() = get(KEY_EXPIRES_AT)?.toLongOrNull() ?: 0L
        set(value) = put(KEY_EXPIRES_AT, value.toString())

    fun saveOAuthSession(verifier: String, state: String) {
        put(KEY_OAUTH_VERIFIER, verifier)
        put(KEY_OAUTH_STATE, state)
    }

    fun oauthVerifier(): String? = get(KEY_OAUTH_VERIFIER)
    fun oauthState(): String? = get(KEY_OAUTH_STATE)

    fun clearOAuthSession() {
        put(KEY_OAUTH_VERIFIER, null)
        put(KEY_OAUTH_STATE, null)
    }

    fun clearTokens() {
        accessToken = null
        refreshToken = null
        accessExpiresAtEpochSec = 0L
        accountEmail = null
        clearOAuthSession()
    }

    // ---- Prepared reply drafts -----------------------------------------

    private fun readDrafts(): MutableList<GmailDraft> {
        val raw = get(KEY_DRAFTS) ?: return mutableListOf()
        val out = mutableListOf<GmailDraft>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                out.add(GmailDraft.fromJson(arr.getJSONObject(i)))
            }
        }
        return out
    }

    private fun writeDrafts(drafts: List<GmailDraft>) {
        val arr = JSONArray()
        drafts.forEach { arr.put(it.toJson()) }
        put(KEY_DRAFTS, arr.toString())
    }

    fun saveDraft(draft: GmailDraft) {
        val drafts = readDrafts()
        drafts.removeAll { it.id == draft.id }
        drafts.add(draft)
        writeDrafts(drafts)
    }

    fun loadDraft(id: String): GmailDraft? = readDrafts().firstOrNull { it.id == id }

    fun deleteDraft(id: String) {
        writeDrafts(readDrafts().filterNot { it.id == id })
    }

    fun clearDrafts() = put(KEY_DRAFTS, null)

    // ---- Seen message ids (background new-mail detection) ---------------

    fun seenIds(): Set<String> {
        val raw = get(KEY_SEEN_IDS) ?: return emptySet()
        val out = mutableSetOf<String>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out.add(arr.optString(i))
        }
        return out
    }

    fun addSeenIds(ids: Collection<String>) {
        val merged = (seenIds() + ids).toList().takeLast(MAX_SEEN_IDS)
        val arr = JSONArray()
        merged.forEach { arr.put(it) }
        put(KEY_SEEN_IDS, arr.toString())
    }

    // ---- Pending new-mail summaries (surfaced in persona prompt) -----------

    fun pendingSummaries(): List<GmailMessageSummary> {
        val raw = get(KEY_PENDING) ?: return emptyList()
        val out = mutableListOf<GmailMessageSummary>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    GmailMessageSummary(
                        id = o.optString("id"),
                        threadId = o.optString("threadId"),
                        from = o.optString("from"),
                        subject = o.optString("subject"),
                        date = o.optString("date"),
                        snippet = o.optString("snippet")
                    )
                )
            }
        }
        return out
    }

    fun addPendingSummaries(summaries: List<GmailMessageSummary>) {
        if (summaries.isEmpty()) return
        val merged = (summaries + pendingSummaries()).distinctBy { it.id }.take(MAX_PENDING)
        val arr = JSONArray()
        merged.forEach {
            arr.put(
                JSONObject().apply {
                    put("id", it.id); put("threadId", it.threadId)
                    put("from", it.from); put("subject", it.subject)
                    put("date", it.date); put("snippet", it.snippet)
                }
            )
        }
        put(KEY_PENDING, arr.toString())
    }

    fun clearPendingSummaries() = put(KEY_PENDING, null)

    private companion object {
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_EXPIRES_AT = "expires_at_epoch_sec"
        const val KEY_ACCOUNT_EMAIL = "account_email"
        const val KEY_OAUTH_VERIFIER = "oauth_verifier"
        const val KEY_OAUTH_STATE = "oauth_state"
        const val KEY_DRAFTS = "drafts_json"
        const val KEY_SEEN_IDS = "seen_ids_json"
        const val KEY_PENDING = "pending_summaries_json"
        const val MAX_SEEN_IDS = 60
        const val MAX_PENDING = 10
    }
}
