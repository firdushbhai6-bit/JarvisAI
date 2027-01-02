package com.jarvis.ai.security

import com.jarvis.ai.automation.TermuxCommandPolicy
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
 *
 * Voice-first execution policy (both personas identically):
 *  - DIRECT: ordinary tools, and sensitive tools the user explicitly
 *    commanded in their current utterance (provenance heuristics in
 *    [userCommandAuthorizes]) execute immediately -- no popup, no tap.
 *  - SPOKEN_CONFIRM: sensitive actions NOT clearly user-commanded (e.g.
 *    derived from screen/web content) ask ONE spoken question; the stored
 *    exact call runs only on an affirmative voice reply.
 *  - FINANCIAL: money actions always require TWO independent spoken
 *    confirmations with details announced (see [advanceFinancial]).
 * Destructive Termux commands always stay SPOKEN_CONFIRM, even when the
 * user dictated them, because a misheard shell command is unrecoverable.
 */
class ConfirmationGate(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val ttlMs: Long = DEFAULT_TTL_MS
) {
    /** Why a pending confirmation exists (drives the spoken prompts). */
    enum class PendingKind { SPOKEN, FINANCIAL_STAGE_1, FINANCIAL_STAGE_2 }

    /** Execution-layer classification for one tool call. */
    enum class GateDecision { DIRECT, SPOKEN_CONFIRM, FINANCIAL }

    data class Pending(
        val id: String,
        val toolName: String,
        val argsFingerprint: String,
        val summary: String,
        val persona: PersonaId,
        val toolCall: GeminiToolCall,
        val createdAtMs: Long,
        val expiresAtMs: Long,
        val kind: PendingKind = PendingKind.SPOKEN,
        val announcement: String = ""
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
     * A previously voice-confirmed exact call is Allowed once (single-use,
     * no replay). Otherwise [classify] decides: DIRECT runs immediately;
     * SPOKEN_CONFIRM / FINANCIAL block until spoken confirmation(s) arrive
     * through JarvisBrain's trusted live-user-turn path.
     * [userCommandText] is the user's current utterance (provenance).
     */
    @Synchronized
    fun authorize(
        call: GeminiToolCall,
        persona: PersonaId,
        userCommandText: String = ""
    ): Authorization {
        val fingerprint = fingerprint(call)
        val now = nowMs()
        val confirmedExpiry = confirmedFingerprints[fingerprint]
        if (confirmedExpiry != null) {
            confirmedFingerprints.remove(fingerprint) // single-use
            if (now <= confirmedExpiry) return Authorization.Allowed
            // expired confirmation: fall through and require a fresh one
        }

        val decision = classify(call, userCommandText)
        if (decision == GateDecision.DIRECT) return Authorization.Allowed

        val existing = currentPending()
        if (existing != null && existing.argsFingerprint == fingerprint) {
            return Authorization.Blocked(existing)
        }

        val kind = if (decision == GateDecision.FINANCIAL) {
            PendingKind.FINANCIAL_STAGE_1
        } else {
            PendingKind.SPOKEN
        }
        val pending = Pending(
            id = UUID.randomUUID().toString(),
            toolName = call.name,
            argsFingerprint = fingerprint,
            summary = summarize(call),
            persona = persona,
            toolCall = call,
            createdAtMs = now,
            expiresAtMs = now + ttlMs,
            kind = kind,
            announcement = announcementFor(kind, call, persona)
        )
        _pending.value = pending
        return Authorization.Blocked(pending)
    }

    /**
     * Financial two-step flow, step 1 -> 2: after the FIRST affirmative
     * voice reply, the pending entry advances to stage 2 (details are
     * announced again by the caller). Only a second affirmative reply
     * followed by [confirm] authorizes execution. Returns false unless
     * [pendingId] is the live stage-1 financial pending.
     */
    @Synchronized
    fun advanceFinancial(pendingId: String): Boolean {
        val pending = currentPending() ?: return false
        if (pending.id != pendingId || pending.kind != PendingKind.FINANCIAL_STAGE_1) return false
        _pending.value = pending.copy(
            kind = PendingKind.FINANCIAL_STAGE_2,
            announcement = announcementFor(PendingKind.FINANCIAL_STAGE_2, pending.toolCall, pending.persona)
        )
        return true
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
            // gmail_send_reply: sending email ALWAYS needs the user's
            // spoken approval of the exact stored draft (see classify);
            // listed here so the execution layer gates it even if classify
            // behaviour ever changes.
            "gmail_send_reply",
            // run_termux_command: JarvisActionEngine consults
            // TermuxCommandPolicy first — Allowed (safe read-only) commands
            // never reach authorize(); RequiresConfirmation ones do.
            "run_termux_command",
            // Phone-control additions (AndroidActionEngine): SMS is a
            // person-payload (provenance-checked like WhatsApp); force-stop
            // disrupts the named app; move deletes the source after copy.
            "send_sms_message",
            "force_stop_app",
            "move_file",
            // Always-confirm set (see classify): data destruction must
            // never ride on an explicit-command turn alone.
            "uninstall_app",
            "clear_app_data",
            "delete_file"
        )

        /** Destructive phone-control tools: spoken-confirm even when user-commanded. */
        val ALWAYS_SPOKEN_CONFIRM_TOOLS: Set<String> = setOf(
            "uninstall_app",
            "clear_app_data",
            "delete_file"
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
                "gmail_send_reply" ->
                    "Send prepared Gmail reply (draft ${args.optString("draft_id").take(8)})"
                "send_sms_message" ->
                    "SMS to ${args.optString("contact_name").ifBlank { args.optString("phone_number").ifBlank { "contact" } }}: " +
                        args.optString("message").take(90)
                "force_stop_app" ->
                    "Force-stop ${args.optString("app_name").ifBlank { args.optString("package_name").ifBlank { "app" } }}"
                "clear_app_data" ->
                    "Erase ALL data of ${args.optString("app_name").ifBlank { args.optString("package_name").ifBlank { "app" } }} (this deletes its stored data!)"
                "uninstall_app" ->
                    "Uninstall ${args.optString("app_name").ifBlank { args.optString("package_name").ifBlank { "app" } }}"
                "delete_file" -> "Delete ${args.optString("path").take(120)}"
                "move_file" ->
                    "Move ${args.optString("source_path").take(60)} → ${args.optString("dest_path").take(60)}"
                else -> "${call.name}: ${args.toString().take(140)}"
            }
        }

        // ---- Voice-first classification (both personas, identical policy) ----

        private val AMOUNT_REGEX = Regex(
            "(₹|rs\\.?|inr|रुपये|रुपया)\\s*\\d[\\d,]*(\\.\\d{1,2})?|\\d[\\d,]*(\\.\\d{1,2})?\\s*(₹|रुपये|रुपया|rs\\.?|inr)",
            RegexOption.IGNORE_CASE
        )
        private val PAY_WORD_REGEX = Regex("(?i)\\b(pay|upi|transfer)\\b|payment|send money")

        private fun argsHaystacks(call: GeminiToolCall): List<String> {
            val args = call.args
            return listOf("url", "label", "text", "message", "query", "command")
                .map { args.optString(it) }
                .filter { it.isNotBlank() }
        }

        /**
         * Financial actions always require TWO spoken confirmations:
         * UPI links (any tool), and automation carrying an amount together
         * with a payment word. Opening a payment app alone moves no money
         * and stays an ordinary (direct) action; the actual pay step hits
         * this check. Android/provider security (UPI PIN etc.) still applies.
         */
        fun isFinancial(call: GeminiToolCall): Boolean {
            val joined = argsHaystacks(call).joinToString(" ").lowercase()
            if (joined.contains("upi://")) return true
            val amountHit = AMOUNT_REGEX.containsMatchIn(joined)
            val payHit = PAY_WORD_REGEX.containsMatchIn(joined) ||
                joined.contains("भुगतान") || joined.contains("पेमेंट")
            return amountHit && payHit
        }

        /** Hindi noun phrase announced before financial confirmations. */
        fun financialDetails(call: GeminiToolCall): String {
            val source = argsHaystacks(call).firstOrNull { it.contains("upi://") }
            if (source != null) {
                val query = source.substringAfter("?", "")
                val params = query.split("&").mapNotNull { pair ->
                    val idx = pair.indexOf('=')
                    if (idx <= 0) null else pair.substring(0, idx) to pair.substring(idx + 1)
                }.toMap()
                fun decoded(v: String?): String? = v?.let {
                    runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
                }?.ifBlank { null }
                val amount = decoded(params["am"])
                val who = decoded(params["pn"]) ?: decoded(params["pa"])
                return when {
                    amount != null && who != null -> "₹$amount $who को भेजना"
                    amount != null -> "₹$amount का भुगतान"
                    who != null -> "$who को UPI भुगतान"
                    else -> "UPI भुगतान"
                }
            }
            val amount = AMOUNT_REGEX.find(argsHaystacks(call).joinToString(" "))?.value?.trim()
            return if (amount != null) "$amount का भुगतान करना" else summarize(call)
        }

        /**
         * Pure classification. Financial first (never direct, even when
         * user-commanded); destructive Termux always spoken-confirm;
         * sensitive tools execute directly ONLY when the user's current
         * utterance clearly commanded that exact target/content
         * ([userCommandAuthorizes]); everything else sensitive asks one
         * spoken question. No persona input: identical policy for both.
         */
        fun classify(call: GeminiToolCall, userCommandText: String): GateDecision {
            if (isFinancial(call)) return GateDecision.FINANCIAL
            if (call.name == "run_termux_command") {
                return when (TermuxCommandPolicy.classify(call.args.optString("command"))) {
                    TermuxCommandPolicy.Verdict.Allowed -> GateDecision.DIRECT
                    else -> GateDecision.SPOKEN_CONFIRM // Rejected never reaches the gate
                }
            }
            if (call.name == "write_termux_file") return GateDecision.SPOKEN_CONFIRM
            // Email sending is NEVER direct: even an explicit "भेज दो"
            // command only reaches the spoken-approval prompt, which reads
            // the exact stored draft back. The approval itself arrives via
            // the trusted pending-confirmation path, never from email or
            // model content.
            if (call.name == "gmail_send_reply") return GateDecision.SPOKEN_CONFIRM
            // Irreversible phone-control actions are NEVER direct, even in
            // an explicit command turn: uninstalling, wiping app data and
            // deleting files must always get one spoken approval naming
            // the exact target. Remove/rename/copy of files stay ordinary
            // work; move_file (source-deleting) is sensitive but follows
            // the normal provenanced-direct path.
            if (call.name in ALWAYS_SPOKEN_CONFIRM_TOOLS) return GateDecision.SPOKEN_CONFIRM
            if (!requiresConfirmation(call)) return GateDecision.DIRECT
            return when {
                userCommandAuthorizes(call, userCommandText) -> GateDecision.DIRECT
                // The user's own utterance is an explicit command turn: the
                // command itself authorizes that turn's ordinary work -- no
                // confirmation round-trip. Financial and destructive-Termux
                // classifications above still win, and person-payload tools
                // (call/WhatsApp) still need the named person/message to
                // have come from the user (see below).
                isExplicitCommandTurn(userCommandText) &&
                    !targetsUnutteredPersonPayload(call, userCommandText) ->
                    GateDecision.DIRECT
                else -> GateDecision.SPOKEN_CONFIRM
            }
        }

        private fun tokensOf(text: String): List<String> =
            text.lowercase()
                .replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ")
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }

        private val SYNONYM_GROUPS: List<Set<String>> = listOf(
            setOf("search", "सर्च", "खोजो", "खोज"),
            setOf("install", "download", "get", "इंस्टॉल", "डाउनलोड", "प्राप्त"),
            setOf("send", "भेजो", "भेजें", "भेज"),
            setOf("open", "play", "खोलो", "खोलें", "चलाओ", "चलाएं", "बजाओ", "खोल"),
            setOf("call", "कॉल", "बुलाओ", "लगाओ")
        )

        /**
         * Provenance heuristic: did the user's CURRENT utterance clearly
         * command this exact sensitive action? The action's target (contact
         * name, clicked label, dictated text) must visibly come from the
         * user's own words. Content-derived actions (screen/webpage text
         * the user never said) do not match and stay spoken-confirm gated,
         * which is what keeps prompt injection from executing by itself.
         * Conservative by design: paraphrase misses fall back to one spoken
         * question, never to a popup.
         */
        fun userCommandAuthorizes(call: GeminiToolCall, userCommandText: String): Boolean {
            val args = call.args
            val userTokens = tokensOf(userCommandText).toSet()
            if (userTokens.isEmpty()) return false
            fun significant(t: String) = t.length >= 2
            fun anyOf(text: String): Boolean =
                tokensOf(text).any { significant(it) && it in userTokens }
            fun majorityOf(text: String): Boolean {
                val toks = tokensOf(text).filter { significant(it) }
                if (toks.isEmpty()) return false
                val hits = toks.count { it in userTokens }
                return hits * 2 >= toks.size
            }
            fun conceptHit(text: String): Boolean {
                val toks = tokensOf(text).toSet()
                return SYNONYM_GROUPS.any { group ->
                    toks.any { it in group } && userTokens.any { it in group }
                }
            }
            return when (call.name) {
                "make_call" -> anyOf(args.optString("contact_name"))
                "send_whatsapp_message", "send_sms_message" -> {
                    val msg = args.optString("message")
                    val shortMsg = tokensOf(msg).count { significant(it) } <= 3
                    anyOf(args.optString("contact_name")) &&
                        (majorityOf(msg) || (shortMsg && anyOf(msg)))
                }
                "click_ui_element" -> {
                    val label = args.optString("label")
                    anyOf(label) || conceptHit(label)
                }
                "type_text" -> {
                    val text = args.optString("text")
                    val shortText = tokensOf(text).count { significant(it) } <= 3
                    majorityOf(text) || (shortText && anyOf(text))
                }
                else -> false
            }
        }

        /**
         * Person-payload carve-out for explicit command turns: a command
         * verb alone never authorizes calling a person the user did not
         * name ("पापा को कॉल करो" must not silently call राहुल), nor
         * sending message text the user never dictated. Those two tools
         * keep the provenance requirement -- one spoken question beats
         * acting on a wrong/invented recipient. Everything else (clicks,
         * typing, opening, navigating) follows the command directly.
         */
        private fun targetsUnutteredPersonPayload(
            call: GeminiToolCall,
            userCommandText: String
        ): Boolean =
(call.name == "make_call" || call.name == "send_whatsapp_message" ||
                call.name == "send_sms_message") &&
                !userCommandAuthorizes(call, userCommandText)

        private val COMMAND_VERBS: Set<String> = setOf(
            // Hindi / Hinglish imperatives
            "खोलो", "खोल", "चलाओ", "चला", "बजाओ", "बजा", "भेजो", "भेज", "सर्च", "खोजो", "खोज",
            "क्लिक", "टैप", "डाउनलोड", "कॉल", "लगाओ", "बढ़ाओ", "घटाओ", "करो", "कर", "दिखाओ",
            "सुनाओ", "जाओ", "भेजिए", "खोलिए", "चलाइए", "उठाओ", "डालो", "लाओ", "बंद", "चालू",
            // English imperatives
            "open", "play", "search", "send", "click", "tap", "download", "install", "call",
            "turn", "start", "stop", "show", "launch", "run", "navigate", "go", "set", "make",
            "put", "switch", "close", "press", "type", "write", "dial"
        )

        private val NEGATION_STARTERS: Set<String> = setOf("मत", "नहीं", "don", "never", "no")

        /**
         * True when the user's utterance is an explicit command (contains an
         * imperative verb) rather than a read/report/question turn. In such
         * a turn the user has already commanded the work, so sensitive steps
         * of that turn execute directly -- this is what stops the
         * confirmation loop on multi-step flows (open -> search -> click
         * result) where interim UI labels never echo the user's words.
         * Turns STARTING with a negation are never explicit commands.
         * Only ever fed the user's own live utterance (screen/web content
         * never reaches this check), so injection turns stay gated.
         */
        fun isExplicitCommandTurn(userCommandText: String): Boolean {
            val toks = tokensOf(userCommandText)
            if (toks.isEmpty()) return false
            if (toks.first() in NEGATION_STARTERS) return false
            return toks.any { it in COMMAND_VERBS }
        }

        /**
         * Deterministic spoken prompt for a pending confirmation, in the
         * pending persona's voice gender (JARVIS masculine, MAYA feminine)
         * and Hindi-first. Financial prompts always carry the exact details.
         */
        fun announcementFor(kind: PendingKind, call: GeminiToolCall, persona: PersonaId): String {
            val maya = persona == PersonaId.MAYA
            return when (kind) {
                PendingKind.SPOKEN -> if (maya) {
                    "बाबू, मैं यह करने जा रही हूँ: ${summarize(call)}। क्या आगे बढ़ूँ? हाँ कहो तो करूँगी।"
                } else {
                    "सर, मैं यह करने जा रहा हूँ: ${summarize(call)}। क्या आगे बढ़ूँ? हाँ कहें तो करूँगा।"
                }
                PendingKind.FINANCIAL_STAGE_1 -> {
                    val d = financialDetails(call)
                    if (maya) {
                        "रुको बाबू — यह पैसों वाला काम है: आप $d चाहते हैं। क्या मैं आगे बढ़ूँ?"
                    } else {
                        "सर, यह पैसों वाला काम है: आप $d चाहते हैं। क्या मैं आगे बढ़ूँ?"
                    }
                }
                PendingKind.FINANCIAL_STAGE_2 -> {
                    val d = financialDetails(call)
                    if (maya) {
                        "एक बार फिर पुष्टि करो बाबू — $d ही है ना? हाँ कहो तो आगे बढ़ूँगी।"
                    } else {
                        "एक बार फिर पुष्टि करें सर — $d ही है ना? हाँ कहें तो आगे बढ़ूँगा।"
                    }
                }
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

        private val AFFIRMATIVE_PHRASES = CONFIRM_PHRASES + listOf(
            "हाँ", "हां", "yes", "yeah", "yep", "ok", "okay", "ठीक है", "ठीक",
            "हाँ भेज दो", "भेज दो", "हाँ करो", "करो"
        )

        /**
         * Short spoken ANSWERS to a pending spoken confirmation, e.g. bare
         * "हाँ" / "हाँ भेज दो". Long utterances never count (a stray "हाँ
         * बाबू अब दूसरी बात सुनो" is a new command, not an answer), so a
         * pending action can never be triggered by unrelated speech.
         * Only ever fed with the user's own live utterance by JarvisBrain.
         */
        fun isAffirmativeVoiceReply(text: String): Boolean {
            val t = text.trim().trimEnd('.', '!', '?', ',').lowercase()
            if (t.isEmpty()) return false
            if (tokensOf(t).size > 4) return false
            return AFFIRMATIVE_PHRASES.any { phrase ->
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
