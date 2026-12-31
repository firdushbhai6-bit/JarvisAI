package com.jarvis.ai.automation

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Wrong-video avoidance for click targeting: exact matches always beat
 * earlier contains-only nodes, clickable targets win ties, and shorter
 * (closer-to-exact) matches win contains ties.
 */
class ClickTargetMatcherTest {

    private fun c(text: String = "", desc: String = "", actionable: Boolean = true) =
        ClickTargetMatcher.Candidate(text, desc, actionable)

    @Test
    fun `exact requested title beats earlier wrong-video contains candidate`() {
        // Regression: depth-first first-match used to click DILRUBA when the
        // user asked for "Dil De Diya".
        val candidates = listOf(
            c(text = "DILRUBA DILNASHEEN", desc = "DILRUBA DILNASHEEN"),
            c(text = "Dil De Diya | Kumar Sanu | Alka Yagnik", desc = "Dil De Diya | Kumar Sanu")
        )
        assertEquals(1, ClickTargetMatcher.bestIndex("Dil De Diya", candidates))
    }

    @Test
    fun `exact description beats exact text`() {
        val candidates = listOf(
            c(text = "Play", desc = ""),
            c(text = "", desc = "Play", actionable = false)
        )
        assertEquals(1, ClickTargetMatcher.bestIndex("play", candidates))
    }

    @Test
    fun `actionable thumbnail description beats non-actionable exact text node`() {
        val candidates = listOf(
            c(text = "Dil De Diya", actionable = false),
            c(desc = "Dil De Diya", actionable = true)
        )
        assertEquals(1, ClickTargetMatcher.bestIndex("Dil De Diya", candidates))
    }

    @Test
    fun `shorter contains match wins ties`() {
        val candidates = listOf(
            c(text = "Dil De Diya | Kumar Sanu | Alka Yagnik"),
            c(text = "Dil Mera")
        )
        assertEquals(1, ClickTargetMatcher.bestIndex("Dil", candidates))
    }

    @Test
    fun `no match and blank label return minus one`() {
        val candidates = listOf(c(text = "Something else"))
        assertEquals(-1, ClickTargetMatcher.bestIndex("Dil De Diya", candidates))
        assertEquals(-1, ClickTargetMatcher.bestIndex("  ", candidates))
        assertEquals(-1, ClickTargetMatcher.bestIndex("Dil", emptyList()))
    }
}
