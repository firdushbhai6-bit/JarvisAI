package com.jarvis.ai.automation

/**
 * Pure scoring for accessibility click targets.
 *
 * The previous depth-first "first node containing the label wins" search
 * could click a wrong sibling (e.g. a node whose text merely contains the
 * requested title earlier in traversal order). This matcher ranks every
 * candidate instead:
 *  - exact content-description match beats exact text match, which beats
 *    contains matches (description first, then text);
 *  - a node that resolves to a real clickable target (itself, a clickable
 *    ancestor row, or a clickable thumbnail descendant) gets a small bonus
 *    that never crosses an exactness tier;
 *  - ties break toward the SHORTER matched string (closest to the exact
 *    label), then traversal order.
 *
 * Keeping this pure makes the wrong-video avoidance unit-testable without
 * an Android runtime.
 */
object ClickTargetMatcher {

    data class Candidate(
        val text: String,
        val desc: String,
        /** True when a real clickable node exists for this candidate. */
        val actionable: Boolean
    )

    /** Index of the best candidate for [label], or -1 when nothing matches. */
    fun bestIndex(label: String, candidates: List<Candidate>): Int {
        val target = label.trim().lowercase()
        if (target.isBlank() || candidates.isEmpty()) return -1

        var bestIdx = -1
        var bestScore = -1
        var bestLen = Int.MAX_VALUE
        candidates.forEachIndexed { idx, c ->
            val t = c.text.trim().lowercase()
            val d = c.desc.trim().lowercase()
            val (base, len) = when {
                d == target -> 100 to d.length
                t == target -> 90 to t.length
                d.contains(target) -> 60 to d.length
                t.contains(target) -> 50 to t.length
                else -> 0 to Int.MAX_VALUE
            }
            if (base == 0) return@forEachIndexed
            val score = base + if (c.actionable) 5 else 0
            if (score > bestScore || (score == bestScore && len < bestLen)) {
                bestScore = score
                bestLen = len
                bestIdx = idx
            }
        }
        return bestIdx
    }
}
