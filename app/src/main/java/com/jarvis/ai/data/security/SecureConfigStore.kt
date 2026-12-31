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

class SecureConfigStore(context: Context) {

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "jarvis_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        // Fallback only if Keystore is unavailable on a specific device
        context.getSharedPreferences("jarvis_fallback_prefs", Context.MODE_PRIVATE)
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

    companion object {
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
    }
}
