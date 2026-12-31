package com.jarvis.ai.security

import com.jarvis.ai.gemini.GeminiToolCall
import com.jarvis.ai.persona.PersonaId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/**
 * Execution-layer confirmation gate for sensitive/irreversible tools.
 *
 * This is the ONLY authorization path for gated tools, shared identically
 * by JARVIS and MAYA through JarvisActionEngine. A gated tool call is
 * blocked until the user confirms the *exact* pending call (tool + args
 * fingerprint) through a trusted local input path (their own voice/text
 * via JarvisBrain, or the HUD confirm button). Statements by the model,
 * screen/webpage/memory content, or tool outputs can never create a
 * confirmation. Confirmations are single-use and expire.
 */
class ConfirmationGate(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val ttlMs: Long = DEFAULT_TTL_MS
) {
    data class Pending(
        val id: String,
        val toolName: String,
        val argsFingerprint: String,
        val summary: String,
        val persona: PersonaId,
        val toolCall: GeminiToolCall,
        val createdAtMs: Long,
        val expiresAtMs: Long
    )

    sealed interface Authorization {
        /** Proceed with execution (non-sensitive tool, or a consumed confirmation). */
        data object Allowed : Authorization

        /** Execution blocked; user confirmation of [pending] is required. */
        data class Blocked(val pending: Pending) : Authorization
    }

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    /** fingerprint -> expiry of confirmed-but-not-yet-executed calls. */
    private val confirmedFingerprints = mutableMapOf<String, Long>()

    /** Returns the live (unexpired) pending confirmation, pruning stale state. */
    fun currentPending(): Pending? {
        val p = _pending.value ?: return null
        if (nowMs() > p.expiresAtMs) {
            _pending.value = null
            return null
        }
        return p
    }

    /**
     * Authorizes [call] (which [persona] requested) for execution.
     * Non-sensitive tools are always Allowed. Sensitive tools require a
     * previously confirmed fingerprint for these exact arguments; a
     * successful authorization consumes that confirmation (no replay).
     */
    @Synchronized
    fun authorize(call: GeminiToolCall, persona: PersonaId): Authorization {
        if (!requiresConfirmation(call)) return Authorization.Allowed

        val fingerprint = fingerprint(call)
        val now = nowMs()
        val confirmedExpiry = confirmedFingerprints[fingerprint]
        if (confirmedExpiry != null) {
            confirmedFingerprints.remove(fingerprint) // single-use
            if (now <= confirmedExpiry) return Authorization.Allowed
            // expired confirmation: fall through and require a fresh one
        }

        val existing = currentPending()
        if (existing != null && existing.argsFingerprint == fingerprint) {
            return Authorization.Blocked(existing)
        }

        val pending = Pending(
            id = UUID.randomUUID().toString(),
            toolName = call.name,
            argsFingerprint = fingerprint,
            summary = summarize(call),
            persona = persona,
            toolCall = call,
            createdAtMs = now,
            expiresAtMs = now + ttlMs
        )
        _pending.value = pending
        return Authorization.Blocked(pending)
    }

    /**
     * Records the user's confirmation for pending [pendingId].
     * Returns false when the pending entry is missing, mismatched, or expired.
     * Does NOT execute anything — JarvisBrain re-executes the stored call
     * afterwards, at which point [authorize] consumes the confirmation.
     */
    @Synchronized
    fun confirm(pendingId: String): Boolean {
        val pending = currentPending() ?: return false
        if (pending.id != pendingId) return false
        confirmedFingerprints[pending.argsFingerprint] = nowMs() + ttlMs
        _pending.value = null
        return true
    }

    @Synchronized
    fun cancel() {
        _pending.value = null
    }

    companion object {
        const val DEFAULT_TTL_MS = 120_000L

        /** Tools that require explicit user confirmation at the execution layer. */
        val SENSITIVE_TOOLS: Set<String> = setOf(
            "make_call",
            "send_whatsapp_message",
            "write_termux_file",
            // Any model-initiated click can hit irreversible UI (Delete, Send, Pay…)
            "click_ui_element",
            // Gated only when submit=true (see requiresConfirmation); typing
            // without submitting is visible/reversible in the focused field.
            "type_text",
            // run_termux_command: JarvisActionEngine consults
            // TermuxCommandPolicy first — Allowed (safe read-only) commands
            // never reach authorize(); RequiresConfirmation ones do.
            "run_termux_command"
        )

        /**
         * Whether [call] must be gated before execution. type_text is gated
         * only when it submits (sends/enters); click_ui_element is always
         * gated because a label can resolve to any — possibly destructive —
         * control. Pure and unit-testable; used by both authorize() and
         * JarvisActionEngine.securityPreCheck.
         */
        fun requiresConfirmation(call: GeminiToolCall): Boolean {
            if (call.name == "type_text") {
                return call.args.optBoolean("submit", false)
            }
            return call.name in SENSITIVE_TOOLS
        }

        fun fingerprint(call: GeminiToolCall): String {
            val canonical = call.name + "|" + canonicalJson(call.args)
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun canonicalJson(value: Any?): String {
            return when (value) {
                null, JSONObject.NULL -> "null"
                is JSONObject -> value.keys().asSequence().sorted().joinToString(
                    separator = ",",
                    prefix = "{",
                    postfix = "}"
                ) { k -> "\"$k\":${canonicalJson(value.opt(k))}" }
                is JSONArray -> (0 until value.length()).joinToString(
                    separator = ",",
                    prefix = "[",
                    postfix = "]"
                ) { canonicalJson(value.opt(it)) }
                is String -> "\"$value\""
                is Number, is Boolean -> value.toString()
                else -> "\"$value\""
            }
        }

        fun summarize(call: GeminiToolCall): String {
            val args = call.args
            return when (call.name) {
                "make_call" -> "Call ${args.optString("contact_name").ifBlank { "contact" }}"
                "send_whatsapp_message" ->
                    "WhatsApp to ${args.optString("contact_name").ifBlank { "contact" }}: " +
                        args.optString("message").take(90)
                "run_termux_command" -> "Termux command: ${args.optString("command").take(140)}"
                "write_termux_file" ->
                    "Write Termux file ${args.optString("path")} (${args.optString("content").length} chars)"
                "click_ui_element" ->
                    "Tap the UI element '${args.optString("label")}' on the current screen"
                "type_text" ->
                    "Type and SUBMIT this text: '${args.optString("text").take(90)}'"
                else -> "${call.name}: ${args.toString().take(140)}"
            }
        }

        // ---- Trusted-path confirmation phrases (user's own voice/text) ----

        private val CONFIRM_PHRASES = listOf(
            "confirm", "confirmed", "yes confirm", "please confirm", "i confirm",
            "yes do it", "do it", "go ahead", "yes go ahead", "please go ahead",
            "हाँ पुष्टि करो", "पुष्टि करो", "हाँ कन्फर्म करो", "कन्फर्म करो",
            "हाँ कर दो", "कर दो", "ठीक है कर दो", "हाँ, कर दो", "पुष्टि है"
        )

        private val CANCEL_PHRASES = listOf(
            "cancel", "cancel it", "don't do it", "do not do it", "no cancel",
            "रद्द करो", "मत करो", "नहीं मत करो", "रद्द कर दो", "रुको रद्द करो"
        )

        fun isConfirmationPhrase(text: String): Boolean {
            val t = text.trim().trimEnd('.', '!', '?', ',').lowercase()
            // Bare "yes/हाँ" alone is too weak — explicit confirm wording is required.
            return CONFIRM_PHRASES.any { phrase ->
                t == phrase || t.startsWith("$phrase ") || t.startsWith("$phrase,")
            }
        }

        fun isCancellationPhrase(text: String): Boolean {
            val t = text.trim().trimEnd('.', '!', '?', ',').lowercase()
            return CANCEL_PHRASES.any { phrase ->
                t == phrase || t.startsWith("$phrase ") || t.startsWith("$phrase,")
            }
        }
    }
}
