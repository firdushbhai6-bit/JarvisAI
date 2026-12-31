package com.jarvis.ai.persona

import java.util.Locale

/**
 * Result of parsing a user utterance as a persona-switch command.
 * [remainder] is any follow-up request the user attached ("" for a pure
 * switch), to be submitted as the first query of the new persona.
 */
data class PersonaSwitch(
    val target: PersonaId,
    val remainder: String = ""
)

/**
 * Anchored English/Hindi/Hinglish persona-switch parser.
 *
 * Only matches when the persona name is used as an *address* or *command*
 * (start of utterance, "send me to X", "come back to X", "X ko bhejo",
 * "X par aao", ...). Ordinary sentences merely mentioning a name
 * ("माया एक नाम है", "I like Maya's voice") never match, so casual talk
 * about either persona can never trigger an accidental switch.
 *
 * Accepted forms include:
 *  - "माया", "माया सुनो", "माया, मेरी बात सुनो"
 *  - "जार्विस", "जार्विस सुनो"
 *  - "Maya, listen to me", "Maya come here", "Switch to Maya"
 *  - "माया को भेजो", "जार्विस को भेजो, YouTube खोलो"
 *  - "माया से जार्विस पर आओ", "Back to Jarvis", "जाओ जार्विस के पास"
 */
object PersonaSwitchParser {

    private val JARVIS_NAMES = listOf(
        "जार्विस", "jarvis"
    )
    private val MAYA_NAMES = listOf(
        "माया", "maya"
    )
    private val ALL_NAMES = JARVIS_NAMES + MAYA_NAMES

    private fun PersonaId.names(): List<String> = when (this) {
        PersonaId.JARVIS -> JARVIS_NAMES
        PersonaId.MAYA -> MAYA_NAMES
    }

    private fun otherPersona(p: PersonaId): PersonaId =
        if (p == PersonaId.JARVIS) PersonaId.MAYA else PersonaId.JARVIS

    /** Normalizes for matching: lowercase Latin, Devanagari untouched, quotes/punctuation collapsed. */
    private fun normalize(raw: String): String {
        val lower = raw.lowercase(Locale.ROOT)
        val sb = StringBuilder(lower.length)
        for (ch in lower) {
            sb.append(
                when (ch) {
                    '“', '”', '"', '\'', '‘', '’', '`' -> ' '
                    else -> ch
                }
            )
        }
        return sb.toString().trim().replace(Regex("\\s+"), " ")
    }

    /** Word-ish tokens (Latin words or Devanagari words). */
    private fun tokensOf(normalized: String): List<String> {
        // Keep Unicode marks too: Devanagari vowel signs (e.g. ा in माया) are \p{M}, not \p{L}.
        val cleaned = normalized.replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ")
        return cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
    }

    private fun cleanRemainder(raw: String): String =
        raw.trim().trimStart(',', '।', '.', ':', ';', '-', '—').trim()

    /**
     * Parses [raw] as a persona-switch command relative to [current].
     * Returns null when the utterance is not a switch command (including
     * mere mentions of a persona name).
     */
    fun parse(raw: String, current: PersonaId): PersonaSwitch? {
        val text = normalize(raw)
        if (text.isBlank()) return null
        val tokens = tokensOf(text)
        if (tokens.isEmpty()) return null

        // ---- "back to X" / "X par aao" / "X ko bhejo" style explicit forms ----
        explicitTarget(tokens)?.let { target ->
            return PersonaSwitch(target, extractRemainder(text, tokens, target))
        }

        // ---- Anchored addressing: utterance begins with the other persona's name ----
        val targetPersona = otherPersona(current)
        val first = tokens.first()
        if (first in targetPersona.names()) {
            val remainder = remainderAfterName(text, first)
            return if (isNameMention(remainder)) null
            else PersonaSwitch(targetPersona, remainder)
        }
        if (first == "hey" || first == "ok" || first == "okay" || first == "हे" || first == "अरे") {
            val second = tokens.getOrNull(1)
            if (second != null && second in targetPersona.names()) {
                val remainder = remainderAfterName(text, second)
                return if (isNameMention(remainder)) null
                else PersonaSwitch(targetPersona, remainder)
            }
        }
        return null
    }

    /**
     * Detects explicit switch phrases anywhere they form the command core:
     * "switch to maya", "back to jarvis", "send me to maya",
     * "maya ko bhejo", "jarvis par aao", "maya ke paas jao".
     * Returns the target if the utterance is (starts as) such a command.
     */
    private fun explicitTarget(tokens: List<String>): PersonaId? {
        fun nameAt(index: Int): PersonaId? {
            val t = tokens.getOrNull(index) ?: return null
            return when (t) {
                in JARVIS_NAMES -> PersonaId.JARVIS
                in MAYA_NAMES -> PersonaId.MAYA
                else -> null
            }
        }

        // "switch/send/go/come/meet ... to <name>" near the start
        val switchVerbs = setOf("switch", "send", "go", "come", "bring", "take", "move", "return", "back")
        if (tokens.firstOrNull() in switchVerbs || tokens.take(3).any { it in switchVerbs }) {
            for (i in tokens.indices) {
                if (tokens[i] == "to" || tokens[i] == "me" || tokens[i] == "पर" || tokens[i] == "पे" ||
                    tokens[i] == "के" || tokens[i] == "को" || tokens[i] == "से" || tokens[i] == "पास"
                ) {
                    nameAt(i + 1)?.let { return it }
                    // "to me maya"? unlikely; "send me to maya" handled above at i=to
                }
                if (tokens[i] in ALL_NAMES) {
                    // A switch verb before a name within the first 4 tokens => command.
                    val verbBefore = tokens.subList(0, i).any { it in switchVerbs || it == "to" }
                    if (verbBefore) return nameAt(i)
                }
            }
        }

        // "<name> ko bhejo/bulao" or "<name> par/pe aao" or "<name> ke paas jao"
        for (i in tokens.indices) {
            val p = nameAt(i) ?: continue
            val next = tokens.getOrNull(i + 1)
            val next2 = tokens.getOrNull(i + 2)
            if (next == "को" && (next2 == "भेजो" || next2 == "भेज" || next2 == "बुलाओ" || next2 == "बुला")) {
                return p
            }
            if ((next == "पर" || next == "पे") && (next2 == "आओ" || next2 == "आ" || next2 == "आइए" || next2 == "आइये")) {
                return p
            }
            if (next == "के" && tokens.getOrNull(i + 2) == "पास") return p
            if (next == "ko" && (next2 == "bhejo" || next2 == "bulao" || next2 == "bhej")) return p
            if ((next == "par" || next == "pe") && (next2 == "aao" || next2 == "aa" || next2 == "aaiye")) return p
            if (next == "ke" && tokens.getOrNull(i + 2) == "paas") return p
        }

        // "back to <name>" / "come back to <name>" anywhere at command core
        for (i in tokens.indices) {
            if (tokens[i] == "back" && tokens.getOrNull(i + 1) == "to") {
                nameAt(i + 2)?.let { return it }
            }
        }
        return null
    }

    /** Remainder for explicit forms: text after the switch phrase, if any. */
    private fun extractRemainder(text: String, tokens: List<String>, target: PersonaId): String {
        // Find the last token index that is part of the switch phrase:
        // the target name token within the first ~5 tokens.
        val nameIndex = tokens.indexOfFirst { it in target.names() }
        if (nameIndex < 0) return ""
        // Swallow following connector tokens that belong to the phrase.
        var end = nameIndex
        val followers = setOf("को", "पर", "पे", "के", "पास", "भेजो", "भेज", "बुलाओ", "बुला", "आओ", "आ", "आइए", "आइये",
            "ko", "par", "pe", "ke", "paas", "bhejo", "bhej", "bulao", "bula", "aao", "aa", "aaiye", "aaiye")
        while (end + 1 < tokens.size && tokens[end + 1] in followers) end++
        // Phrase may start the utterance; remainder = tokens after phrase end.
        // If phrase is not at the start (e.g. "jarvis par aao youtube kholo"), drop prefix too.
        val rest = tokens.subList(end + 1, tokens.size)
        if (rest.isEmpty()) return ""
        // Reconstruct remainder text from the original normalized string is hard after
        // tokenization; rebuild from tokens (punctuation loss is harmless for STT text).
        return cleanRemainder(rest.joinToString(" "))
    }

    /**
     * True when the utterance is merely talking ABOUT a name
     * ("माया एक नाम है", "Maya is a name") rather than addressing the persona.
     * Such mentions must never trigger a switch.
     */
    private fun isNameMention(remainder: String): Boolean {
        if (remainder.isBlank()) return false
        val rt = tokensOf(remainder).take(4)
        return rt.any { it == "नाम" || it == "name" }
    }

    /** Remainder after an anchored name at the start ("माया, मेरी बात सुनो" -> "मेरी बात सुनो"). */
    private fun remainderAfterName(text: String, name: String): String {
        val idx = text.indexOf(name)
        if (idx < 0) return ""
        val after = text.substring(idx + name.length)
        return cleanRemainder(after)
    }
}
