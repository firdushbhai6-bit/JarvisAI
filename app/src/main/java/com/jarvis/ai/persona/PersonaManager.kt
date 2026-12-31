package com.jarvis.ai.persona

import com.jarvis.ai.data.security.SecureConfigStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Persisted active persona (defaults to JARVIS for upgraded installs). */
var SecureConfigStore.activePersona: PersonaId
    get() = PersonaId.fromStorageOrDefault(activePersonaName)
    set(value) {
        activePersonaName = value.name
    }

/**
 * Single source of truth for the active persona.
 *
 * JarvisBrain captures [activePersona] at the start of every turn, so an
 * in-flight response (prompt, history, memories, voice) can never be mixed
 * with another persona if the user switches mid-turn. The persisted value
 * defaults to JARVIS, preserving the pre-existing behaviour exactly for
 * upgraded installs.
 */
class PersonaManager(
    private val configStore: SecureConfigStore
) {
    private val _activePersona = MutableStateFlow(configStore.activePersona)
    val activePersona: StateFlow<PersonaId> = _activePersona.asStateFlow()

    val current: PersonaId get() = _activePersona.value

    fun activeScope(): MemoryScope = MemoryScope.ofPersona(_activePersona.value)

    fun switchTo(persona: PersonaId) {
        if (_activePersona.value == persona) return
        configStore.activePersona = persona
        _activePersona.value = persona
    }

    companion object {
        /**
         * MAYA greetings rotate so affectionate expressions stay contextual
         * rather than repeating mechanically on every switch.
         */
        val MAYA_GREETINGS: List<String> = listOf(
            "हाँ बाबू, बताओ क्या हुआ?",
            "अरे सोना, कहाँ थे तुम? बोलो, क्या मदद करूँ?",
            "आ गई मैं, बाबू। कहो, क्या बात है?",
            "Hello बाबू, मैं यहाँ हूँ। बताओ क्या हुआ?"
        )

        /** Existing JARVIS wake greeting — kept identical to JarvisVoiceEngine's. */
        const val JARVIS_GREETING = "Yes sir, I am listening."

        /**
         * Natural pause between the outgoing persona finishing its line and
         * the incoming persona becoming active / announcing itself.
         */
        const val HANDOFF_DELAY_MS = 700L

        /**
         * Exact line spoken by the OUTGOING persona (in its own voice) when a
         * pure voice switch hands over: JARVIS masculine, MAYA feminine.
         * Spoken to COMPLETION (TTS callback) before the switch happens --
         * the outgoing persona never vanishes mid-sentence.
         */
        fun handoffLine(from: PersonaId): String = when (from) {
            PersonaId.JARVIS -> "ठीक है, मैं जा रहा हूँ, MAYA को भेज रहा हूँ।"
            PersonaId.MAYA -> "ठीक है, मैं जा रही हूँ, JARVIS को भेज रही हूँ।"
        }

        /**
         * Exact line spoken by the INCOMING persona (in its own voice) right
         * after a pure voice switch makes it active.
         */
        fun incomingLine(to: PersonaId): String = when (to) {
            PersonaId.JARVIS -> "JARVIS आ गया है।"
            PersonaId.MAYA -> "MAYA आ गई है।"
        }

        fun greetingFor(persona: PersonaId, rotationIndex: Int): String = when (persona) {
            PersonaId.JARVIS -> JARVIS_GREETING
            PersonaId.MAYA -> MAYA_GREETINGS[
                ((rotationIndex % MAYA_GREETINGS.size) + MAYA_GREETINGS.size) % MAYA_GREETINGS.size
            ]
        }
    }
}
