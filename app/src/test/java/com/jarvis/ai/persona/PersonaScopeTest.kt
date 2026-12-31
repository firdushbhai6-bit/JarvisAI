package com.jarvis.ai.persona

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonaScopeTest {

    @Test
    fun `scope parse defaults to active persona`() {
        assertEquals(MemoryScope.JARVIS, MemoryScope.parseOrDefault(null, PersonaId.JARVIS))
        assertEquals(MemoryScope.MAYA, MemoryScope.parseOrDefault("", PersonaId.MAYA))
        assertEquals(MemoryScope.MAYA, MemoryScope.parseOrDefault("something-else", PersonaId.MAYA))
    }

    @Test
    fun `scope parse explicit values`() {
        assertEquals(MemoryScope.JARVIS, MemoryScope.parseOrDefault("jarvis", PersonaId.MAYA))
        assertEquals(MemoryScope.MAYA, MemoryScope.parseOrDefault("Maya", PersonaId.JARVIS))
        assertEquals(MemoryScope.COMMON, MemoryScope.parseOrDefault("common", PersonaId.JARVIS))
        assertEquals(MemoryScope.COMMON, MemoryScope.parseOrDefault("shared", PersonaId.MAYA))
    }

    @Test
    fun `persona storage defaults to jarvis`() {
        assertEquals(PersonaId.JARVIS, PersonaId.fromStorageOrDefault(null))
        assertEquals(PersonaId.JARVIS, PersonaId.fromStorageOrDefault("garbage"))
        assertEquals(PersonaId.MAYA, PersonaId.fromStorageOrDefault("MAYA"))
    }

    @Test
    fun `maya greetings rotate`() {
        val g0 = PersonaManager.greetingFor(PersonaId.MAYA, 0)
        val g1 = PersonaManager.greetingFor(PersonaId.MAYA, 1)
        val gCycle = PersonaManager.greetingFor(PersonaId.MAYA, PersonaManager.MAYA_GREETINGS.size)
        assertEquals(g0, gCycle)
        assertEquals(PersonaManager.MAYA_GREETINGS[0], g0)
        assertEquals(PersonaManager.MAYA_GREETINGS[1], g1)
    }

    @Test
    fun `jarvis greeting unchanged`() {
        assertEquals("Yes sir, I am listening.", PersonaManager.greetingFor(PersonaId.JARVIS, 3))
    }

    @Test
    fun `handoff lines are exact per outgoing persona`() {
        // Pure voice switch, step 1: the OUTGOING persona speaks its own
        // line to completion before the active persona flips.
        // JARVIS: masculine form. MAYA: feminine form.
        assertEquals(
            "ठीक है, मैं जा रहा हूँ, MAYA को भेज रहा हूँ।",
            PersonaManager.handoffLine(PersonaId.JARVIS)
        )
        assertEquals(
            "ठीक है, मैं जा रही हूँ, JARVIS को भेज रही हूँ।",
            PersonaManager.handoffLine(PersonaId.MAYA)
        )
    }

    @Test
    fun `incoming announcement lines are exact per new persona`() {
        // Pure voice switch, step 2: after the flip, the INCOMING persona
        // announces itself in its own voice.
        assertEquals(
            "MAYA आ गई है।",
            PersonaManager.incomingLine(PersonaId.MAYA)
        )
        assertEquals(
            "JARVIS आ गया है।",
            PersonaManager.incomingLine(PersonaId.JARVIS)
        )
    }
}
