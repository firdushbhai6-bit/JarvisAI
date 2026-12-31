package com.jarvis.ai.persona

import java.util.Locale

/**
 * Describes one installed Android TTS voice as seen by the MAYA voice picker.
 * Android's TTS API exposes no reliable gender field, so nothing here (or
 * anywhere else) ever guesses a voice's gender: the user auditions voices in
 * Settings and picks the female-sounding one explicitly.
 */
data class MayaVoiceCandidate(
    val name: String,
    val languageTag: String,
    /** True when the voice needs a network connection (Android KEY_FEATURE_NETWORK). */
    val requiresNetwork: Boolean,
    val isNetworkConnectionRequired: Boolean,
    val qualityRank: Int,
    val latencyRank: Int,
    /** Inferred only from the voice name, e.g. "...female...". Empty when unknown. */
    val nameHint: String
)

object MayaVoiceSelector {

    const val FEATURE_NETWORK = "android.voice.listing"
    const val FEATURE_NOT_NETWORK = "android.voice.listing.NOT_NETWORK_REQUIRED"

    /** Script-majority language for a reply: Devanagari chars => Hindi. */
    fun replyLanguage(text: String): String {
        val devanagari = text.count { it in '\u0900'..'\u097F' }
        val latin = text.count { it.isLetter() && it.code < 128 }
        return if (devanagari > latin) "hi" else "en"
    }

    /** Prefers the language the user picked in Settings when it is meaningful. */
    fun replyLanguage(text: String, preferredLanguage: String?): String {
        return when (preferredLanguage?.lowercase()) {
            "hi", "hi_in", "hindi" -> "hi"
            "en", "en_in", "english" -> "en"
            else -> replyLanguage(text)
        }
    }

    fun nameGenderHint(voiceName: String): String {
        val n = voiceName.lowercase(Locale.US)
        return when {
            n.contains("female") -> "female"
            n.contains("woman") -> "woman"
            n.contains("male") -> "male"
            n.contains("man") -> "man"
            else -> ""
        }
    }

    fun candidatesForLanguage(
        voices: List<MayaVoiceCandidate>,
        language: String
    ): List<MayaVoiceCandidate> {
        val lang = language.lowercase(Locale.US)
        val matching = voices.filter { it.languageTag.lowercase(Locale.US).startsWith(lang) }
        return matching.sortedWith(
            compareByDescending<MayaVoiceCandidate> { it.qualityRank }
                .thenBy { it.latencyRank }
                .thenBy { it.name }
        )
    }

    /**
     * Resolves the voice to use for a MAYA reply. Returns null when nothing
     * usable is installed — callers must show a visible warning and deliver
     * the reply as text; they must NEVER silently fall back to the JARVIS
     * (male) voice. An exact saved-name match always wins; otherwise the
     * best installed voice for the reply language is offered (still the
     * user's auditioned choice takes priority whenever one is saved).
     */
    fun resolveVoice(
        installed: List<MayaVoiceCandidate>,
        language: String,
        savedVoiceName: String?,
        excludeVoiceName: String? = null
    ): MayaVoiceCandidate? {
        val lang = language.lowercase(Locale.US)
        if (!savedVoiceName.isNullOrBlank()) {
            installed.firstOrNull {
                it.name == savedVoiceName &&
                    it.languageTag.lowercase(Locale.US).startsWith(lang)
            }?.let { return it }
        }
        val candidates = candidatesForLanguage(installed, lang)
        // Voice restoration: with no saved choice, prefer an explicitly
        // female-hinted voice so MAYA does not silently adopt a male voice.
        candidates.firstOrNull {
            it.nameHint == "female" || it.nameHint == "woman"
        }?.let { return it }
        // Never use JARVIS's own selected voice for MAYA (no silent fallback
        // to his male voice); if only that voice exists, report unavailable
        // so the user can pick another installed voice in Settings.
        return candidates.firstOrNull { it.name != excludeVoiceName }
    }

    fun hasUsableVoice(installed: List<MayaVoiceCandidate>, language: String): Boolean =
        candidatesForLanguage(installed, language).isNotEmpty()
}
