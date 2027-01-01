package com.jarvis.ai.data.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

enum class ScreenAwarenessMode(val label: String) {
    OFF("Off"),
    ON_DEMAND("On-Demand"),
    CONTINUOUS("Continuous")
}

/**
 * Which brain answers turns. GEMINI (default) keeps the full tool/gate
 * behaviour; OLLAMA is the user's own local server and is conversation
 * only in this app (no device actions ever run from Ollama replies).
 */
enum class AiBackend(val label: String) {
    GEMINI("Gemini"),
    OLLAMA("Ollama (local)")
}

/** Fate of the legacy plaintext prefs file during secret migration. */
enum class LegacyMigrationAction {
    /** Encrypted copy written durably and read back OK — safe to wipe legacy. */
    COPY_AND_WIPE,
    /** A valid encrypted key already exists (or no legacy key) — wipe legacy only. */
    WIPE_LEGACY,
    /** Copy could not be verified — KEEP legacy file intact for recovery. */
    KEEP_LEGACY
}

class SecureConfigStore(context: Context) {

    /**
     * True only when values are backed by Android Keystore encryption.
     * When false, storage is IN-MEMORY ONLY (fail closed — secrets are
     * never written to plaintext SharedPreferences/files; settings simply
     * do not persist across process restarts and the UI warns the user).
     */
    var isSecureStorageAvailable: Boolean = false
        private set

    /** Safe, non-sensitive explanation when secure storage is unavailable. */
    var secureStorageError: String? = null
        private set

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val encrypted = EncryptedSharedPreferences.create(
            context,
            "jarvis_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        isSecureStorageAvailable = true
        migrateLegacyPlaintextSecrets(context, encrypted)
        encrypted
    } catch (e: Exception) {
        // FAIL CLOSED: never persist secrets in plaintext. An in-memory
        // store keeps this session working; nothing reaches disk unencrypted.
        isSecureStorageAvailable = false
        secureStorageError = "Secure encrypted storage is unavailable on this device " +
            "(${e.javaClass.simpleName}). Settings will not be saved persistently; " +
            "your API key must be re-entered each launch. Any previously saved key " +
            "still in legacy plaintext storage was left untouched (never deleted) " +
            "and will migrate automatically once secure storage works again."
        InMemorySharedPreferences()
    }

    /**
     * One-time migration for installs whose Keystore failed under the old
     * (removed) plaintext fallback: copies any legacy plaintext API key into
     * encrypted storage, then wipes the legacy plaintext file. Runs only
     * when encrypted storage initialized successfully, so existing secrets
     * are neither lost nor left in plaintext.
     */
    private fun migrateLegacyPlaintextSecrets(context: Context, encrypted: SharedPreferences) {
        runCatching {
            val legacy = context.getSharedPreferences("jarvis_fallback_prefs", Context.MODE_PRIVATE)
            val legacyKey = legacy.getString(KEY_API_KEY, null)?.trim()?.ifBlank { null }
            val encryptedKey = encrypted.getString(KEY_API_KEY, null)?.trim()?.ifBlank { null }

            // Durable write + read-back verification BEFORE anything is wiped:
            // commit() (not apply()) so a process death mid-migration can
            // never leave us having wiped the only copy of a valid key.
            var writeVerified = false
            if (legacyKey != null && encryptedKey == null) {
                val committed = encrypted.edit().putString(KEY_API_KEY, legacyKey).commit()
                writeVerified = committed &&
                    encrypted.getString(KEY_API_KEY, null)?.trim() == legacyKey
            }

            when (planLegacyMigration(legacyKey, encryptedKey, writeVerified)) {
                LegacyMigrationAction.COPY_AND_WIPE, LegacyMigrationAction.WIPE_LEGACY -> {
                    if (legacy.all.isNotEmpty()) {
                        legacy.edit().clear().commit()
                    }
                }
                LegacyMigrationAction.KEEP_LEGACY -> {
                    // Encrypted write could not be verified: leave the legacy
                    // plaintext file intact as the recovery copy and tell the
                    // user (without printing the secret anywhere).
                    isSecureStorageAvailable = false
                    secureStorageError = "Secure storage works, but migrating your " +
                        "previously saved API key could not be verified. The old " +
                        "key was kept in legacy storage for recovery; please " +
                        "re-enter your API key in Settings."
                }
            }
        }
    }

    var geminiApiKey: String
        get() = prefs.getString(KEY_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_API_KEY, value.trim()).apply()

    var selectedModel: String
        get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString(KEY_MODEL, value).apply()

    var assistantName: String
        get() = prefs.getString(KEY_ASSISTANT_NAME, "JARVIS") ?: "JARVIS"
        set(value) = prefs.edit().putString(KEY_ASSISTANT_NAME, value.ifBlank { "JARVIS" }).apply()

    var preferredLanguage: String
        get() = prefs.getString(KEY_LANGUAGE, "auto") ?: "auto" // "auto", "en-IN", "hi-IN"
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value).apply()

    var customSystemPrompt: String
        get() = prefs.getString(KEY_SYSTEM_PROMPT, DEFAULT_SYSTEM_PROMPT) ?: DEFAULT_SYSTEM_PROMPT
        set(value) = prefs.edit().putString(KEY_SYSTEM_PROMPT, value).apply()

    var temperature: Float
        get() = prefs.getFloat(KEY_TEMPERATURE, 0.7f)
        set(value) = prefs.edit().putFloat(KEY_TEMPERATURE, value.coerceIn(0f, 2f)).apply()

    var speechSpeed: Float
        get() = prefs.getFloat(KEY_SPEECH_SPEED, 1.05f)
        set(value) = prefs.edit().putFloat(KEY_SPEECH_SPEED, value.coerceIn(0.5f, 2.0f)).apply()

    var speechPitch: Float
        get() = prefs.getFloat(KEY_SPEECH_PITCH, 0.95f)
        set(value) = prefs.edit().putFloat(KEY_SPEECH_PITCH, value.coerceIn(0.5f, 1.5f)).apply()

    var selectedVoiceName: String
        get() = prefs.getString(KEY_VOICE_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_VOICE_NAME, value).apply()

    // ---- Dual persona: active identity + MAYA (additive keys only) ----
    // JARVIS keys above (system_prompt, voice_name, speech_speed, speech_pitch)
    // are unchanged and remain JARVIS's own. MAYA uses separate namespaced keys.

    var activePersonaName: String
        get() = prefs.getString(KEY_ACTIVE_PERSONA, "JARVIS") ?: "JARVIS"
        set(value) = prefs.edit().putString(KEY_ACTIVE_PERSONA, value).apply()

    var mayaAssistantName: String
        get() = prefs.getString(KEY_MAYA_ASSISTANT_NAME, "MAYA") ?: "MAYA"
        set(value) = prefs.edit().putString(KEY_MAYA_ASSISTANT_NAME, value.ifBlank { "MAYA" }).apply()

    var mayaCustomSystemPrompt: String
        get() = prefs.getString(KEY_MAYA_SYSTEM_PROMPT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_MAYA_SYSTEM_PROMPT, value).apply()

    var mayaSpeechSpeed: Float
        get() = prefs.getFloat(KEY_MAYA_SPEECH_SPEED, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_MAYA_SPEECH_SPEED, value.coerceIn(0.5f, 2.0f)).apply()

    var mayaSpeechPitch: Float
        get() = prefs.getFloat(KEY_MAYA_SPEECH_PITCH, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_MAYA_SPEECH_PITCH, value.coerceIn(0.5f, 1.5f)).apply()

    var mayaSelectedVoiceNameEn: String
        get() = prefs.getString(KEY_MAYA_VOICE_NAME_EN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_MAYA_VOICE_NAME_EN, value).apply()

    var mayaSelectedVoiceNameHi: String
        get() = prefs.getString(KEY_MAYA_VOICE_NAME_HI, "") ?: ""
        set(value) = prefs.edit().putString(KEY_MAYA_VOICE_NAME_HI, value).apply()

    var mayaGreetingRotation: Int
        get() = prefs.getInt(KEY_MAYA_GREETING_ROTATION, 0)
        set(value) = prefs.edit().putInt(KEY_MAYA_GREETING_ROTATION, value).apply()

    var continuousListening: Boolean
        get() = prefs.getBoolean(KEY_CONTINUOUS_LISTEN, true)
        set(value) = prefs.edit().putBoolean(KEY_CONTINUOUS_LISTEN, value).apply()

    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKE_WORD, true)
        set(value) = prefs.edit().putBoolean(KEY_WAKE_WORD, value).apply()

    var bargeInEnabled: Boolean
        get() = prefs.getBoolean(KEY_BARGE_IN, true)
        set(value) = prefs.edit().putBoolean(KEY_BARGE_IN, value).apply()

    var googleSearchGrounding: Boolean
        get() = prefs.getBoolean(KEY_GROUNDING, true)
        set(value) = prefs.edit().putBoolean(KEY_GROUNDING, value).apply()

    var backgroundVoiceEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKGROUND_VOICE, true)
        set(value) = prefs.edit().putBoolean(KEY_BACKGROUND_VOICE, value).apply()

    var wakeWordStandbyInBackground: Boolean
        get() = prefs.getBoolean(KEY_WAKE_WORD_STANDBY, true)
        set(value) = prefs.edit().putBoolean(KEY_WAKE_WORD_STANDBY, value).apply()

    var screenAwarenessMode: ScreenAwarenessMode
        get() {
            val raw = prefs.getString(KEY_SCREEN_MODE, ScreenAwarenessMode.OFF.name)
            return runCatching { ScreenAwarenessMode.valueOf(raw ?: "") }
                .getOrDefault(ScreenAwarenessMode.OFF)
        }
        set(value) = prefs.edit().putString(KEY_SCREEN_MODE, value.name).apply()

    // ---- AI backend: Gemini (default) or local Ollama (user-configured) ----
    // Additive keys only; Gemini defaults above are unchanged. No server
    // address or model name is hard-coded — both come from Settings.
    // ollamaLastStatus is the honest outcome of the most recent fetch /
    // test / chat attempt; it is never polled in the background.

    var aiBackend: AiBackend
        get() {
            val raw = prefs.getString(KEY_AI_BACKEND, AiBackend.GEMINI.name)
            return runCatching { AiBackend.valueOf(raw ?: "") }
                .getOrDefault(AiBackend.GEMINI)
        }
        set(value) = prefs.edit().putString(KEY_AI_BACKEND, value.name).apply()

    var ollamaServerUrl: String
        get() = prefs.getString(KEY_OLLAMA_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_OLLAMA_URL, value.trim()).apply()

    var ollamaModel: String
        get() = prefs.getString(KEY_OLLAMA_MODEL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_OLLAMA_MODEL, value.trim()).apply()

    var ollamaLastStatus: String
        get() = prefs.getString(KEY_OLLAMA_LAST_STATUS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_OLLAMA_LAST_STATUS, value).apply()

    var ollamaLastStatusAtMillis: Long
        get() = prefs.getLong(KEY_OLLAMA_LAST_STATUS_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_OLLAMA_LAST_STATUS_AT, value).apply()

    companion object {
        /**
         * Decides the fate of the legacy plaintext file during migration.
         * Invariants: a valid encrypted key is never overwritten; the legacy
         * file is wiped only when the encrypted copy was durably written AND
         * read back, or a valid encrypted key already exists; otherwise it
         * is KEPT for recovery (interruption / failed-write safety).
         */
        internal fun planLegacyMigration(
            legacyKey: String?,
            encryptedKey: String?,
            encryptedWriteVerified: Boolean
        ): LegacyMigrationAction = when {
            !encryptedKey.isNullOrBlank() -> LegacyMigrationAction.WIPE_LEGACY
            legacyKey.isNullOrBlank() -> LegacyMigrationAction.WIPE_LEGACY
            encryptedWriteVerified -> LegacyMigrationAction.COPY_AND_WIPE
            else -> LegacyMigrationAction.KEEP_LEGACY
        }

        const val DEFAULT_MODEL = "gemini-2.5-flash"
        const val DEFAULT_SYSTEM_PROMPT =
            "You are JARVIS, a loyal, intelligent, and polite personal AI assistant and Android operator inspired by Iron Man's JARVIS. " +
            "Address the user respectfully (e.g., 'sir' when natural). Understand English, Hindi, and Hinglish seamlessly, and respond in the language the user prefers or uses. " +
            "Distinguish ordinary conversation and questions from action requests: do NOT call device tools for casual chat or general knowledge questions. " +
            "When the user asks you to control the phone, open apps, inspect the screen, type text, call a contact, run Termux tasks, or research topics, use the provided tools accurately. " +
            "Never fabricate tool results or claim a restricted Android setting was changed if the tool reported an error or permission requirement. Keep spoken responses concise and natural."

        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_MODEL = "gemini_model"
        private const val KEY_ASSISTANT_NAME = "assistant_name"
        private const val KEY_LANGUAGE = "preferred_language"
        private const val KEY_SYSTEM_PROMPT = "system_prompt"
        private const val KEY_TEMPERATURE = "temperature"
        private const val KEY_SPEECH_SPEED = "speech_speed"
        private const val KEY_SPEECH_PITCH = "speech_pitch"
        private const val KEY_VOICE_NAME = "voice_name"
        private const val KEY_CONTINUOUS_LISTEN = "continuous_listen"
        private const val KEY_WAKE_WORD = "wake_word_enabled"
        private const val KEY_BARGE_IN = "barge_in_enabled"
        private const val KEY_GROUNDING = "google_search_grounding"
        private const val KEY_BACKGROUND_VOICE = "background_voice_enabled"
        private const val KEY_WAKE_WORD_STANDBY = "wake_word_standby_bg"
        private const val KEY_SCREEN_MODE = "screen_awareness_mode"
        private const val KEY_ACTIVE_PERSONA = "active_persona"
        private const val KEY_MAYA_ASSISTANT_NAME = "maya_assistant_name"
        private const val KEY_MAYA_SYSTEM_PROMPT = "maya_system_prompt"
        private const val KEY_MAYA_SPEECH_SPEED = "maya_speech_speed"
        private const val KEY_MAYA_SPEECH_PITCH = "maya_speech_pitch"
        private const val KEY_MAYA_VOICE_NAME_EN = "maya_voice_name_en"
        private const val KEY_MAYA_VOICE_NAME_HI = "maya_voice_name_hi"
        private const val KEY_MAYA_GREETING_ROTATION = "maya_greeting_rotation"
        private const val KEY_AI_BACKEND = "ai_backend"
        private const val KEY_OLLAMA_URL = "ollama_server_url"
        private const val KEY_OLLAMA_MODEL = "ollama_model"
        private const val KEY_OLLAMA_LAST_STATUS = "ollama_last_status"
        private const val KEY_OLLAMA_LAST_STATUS_AT = "ollama_last_status_at"
    }
}

/**
 * Ephemeral in-memory SharedPreferences used ONLY when Keystore-backed
 * encryption is unavailable (fail-closed mode). Data never touches disk.
 */
private class InMemorySharedPreferences : SharedPreferences {
    private val data = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = HashMap(data)
    override fun getString(key: String, defValue: String?): String? =
        data[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (data[key] as? MutableSet<String>) ?: defValues

    override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        data[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = data.containsKey(key)
    override fun edit(): SharedPreferences.Editor = EditorImpl()
    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) { /* no-op: single-process ephemeral store */ }
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) { /* no-op */ }

    private inner class EditorImpl : SharedPreferences.Editor {
        private val pending = linkedMapOf<String, Any?>()
        private var clearRequested = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor =
            also { pending[key] = value }
        override fun putStringSet(
            key: String, values: MutableSet<String>?
        ): SharedPreferences.Editor = also { pending[key] = values }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor =
            also { pending[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor =
            also { pending[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
            also { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
            also { pending[key] = value }
        override fun remove(key: String): SharedPreferences.Editor =
            also { pending[key] = REMOVED }
        override fun clear(): SharedPreferences.Editor = also { clearRequested = true }
        override fun commit(): Boolean { applyChanges(); return true }
        override fun apply() = applyChanges()

        private fun applyChanges() {
            if (clearRequested) data.clear()
            for ((k, v) in pending) {
                if (v === REMOVED) data.remove(k) else data[k] = v
            }
            pending.clear()
            clearRequested = false
        }
    }

    private companion object {
        val REMOVED = Any()
    }
}
