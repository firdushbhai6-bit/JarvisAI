package com.jarvis.ai.persona

/**
 * The two independent AI identities sharing one JarvisAI installation.
 *
 * JARVIS is the original persona: its persisted settings (system prompt,
 * voice name, speech rate/pitch, language) all remain under the original
 * SecureConfigStore keys, and its TTS path is the untouched
 * `applyTtsSettings()`. MAYA only adds *new* keys/namespaces.
 */
enum class PersonaId(val displayName: String) {
    JARVIS("JARVIS"),
    MAYA("MAYA");

    companion object {
        fun fromStorageOrDefault(raw: String?): PersonaId =
            runCatching { valueOf(raw ?: "") }.getOrDefault(JARVIS)
    }
}

/**
 * Memory namespace. JARVIS/MAYA memories are private to that persona.
 * COMMON memories are explicitly shared: they are readable by both
 * personas and are never created implicitly (a save must opt into COMMON).
 */
enum class MemoryScope(val storageName: String) {
    JARVIS("JARVIS"),
    MAYA("MAYA"),
    COMMON("COMMON");

    fun toPersonaId(): PersonaId? = when (this) {
        JARVIS -> PersonaId.JARVIS
        MAYA -> PersonaId.MAYA
        COMMON -> null
    }

    companion object {
        fun ofPersona(persona: PersonaId): MemoryScope = valueOf(persona.name)

        /** Parses a model/user supplied scope string, falling back to the active persona. */
        fun parseOrDefault(raw: String?, activePersona: PersonaId): MemoryScope {
            return when (raw?.trim()?.lowercase()) {
                "jarvis" -> JARVIS
                "maya" -> MAYA
                "common", "shared" -> COMMON
                else -> ofPersona(activePersona)
            }
        }

        fun fromStorageOrDefault(raw: String?, activePersona: PersonaId): MemoryScope {
            return runCatching { valueOf((raw ?: "").uppercase()) }
                .getOrDefault(ofPersona(activePersona))
        }
    }
}
