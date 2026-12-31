package com.jarvis.ai.persona

/**
 * Pure policy for JARVIS <-> MAYA internal consultation.
 *
 * Consultation is reasoning help only: the consulted persona receives
 * just the task text (no conversation history, no private memories, no
 * user speech), does not speak to the user, and does not switch the
 * active persona. The asking persona treats the reply as advice to
 * verify. Bounded to [MAX_CONSULTATIONS_PER_TURN] per user turn and
 * structurally loop-free -- during a consultation every tool call is
 * refused by the caller, so a consultation can never consult back.
 */
object InterAgentPolicy {

    const val CONSULT_TOOL = "consult_other_persona"

    const val MAX_CONSULTATIONS_PER_TURN = 1

    fun otherPersona(persona: PersonaId): PersonaId = when (persona) {
        PersonaId.JARVIS -> PersonaId.MAYA
        PersonaId.MAYA -> PersonaId.JARVIS
    }

    fun canConsult(consultationsUsedThisTurn: Int): Boolean =
        consultationsUsedThisTurn < MAX_CONSULTATIONS_PER_TURN
}
