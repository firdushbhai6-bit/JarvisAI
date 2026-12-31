package com.jarvis.ai.security

import com.jarvis.ai.gemini.GeminiToolCall
import com.jarvis.ai.persona.PersonaId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmationGateTest {

    private var now = 1_000_000L
    private fun gate() = ConfirmationGate(nowMs = { now }, ttlMs = 120_000L)

    private fun call(name: String, json: String) = GeminiToolCall(name, JSONObject(json))

    private val callRahul = call("make_call", """{"contact_name":"Rahul"}""")

    @Test
    fun `sensitive call is blocked without confirmation`() {
        val gate = gate()
        val auth = gate.authorize(callRahul, PersonaId.JARVIS)
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        val pending = (auth as ConfirmationGate.Authorization.Blocked).pending
        assertEquals("make_call", pending.toolName)
        assertEquals(PersonaId.JARVIS, pending.persona)
        assertTrue(pending.summary.contains("Rahul"))
        assertEquals(pending, gate.pending.value)
    }

    @Test
    fun `valid confirmation authorizes only the exact matching call, once`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.MAYA) as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(gate.confirm(pending.id))
        // Exact same call: allowed exactly once (replay protection: second attempt blocked again)
        assertTrue(gate.authorize(callRahul, PersonaId.MAYA) is ConfirmationGate.Authorization.Allowed)
        assertTrue(gate.authorize(callRahul, PersonaId.MAYA) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `confirmation does not authorize different arguments`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.JARVIS) as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(gate.confirm(pending.id))
        val otherCall = call("make_call", """{"contact_name":"Papa"}""")
        assertTrue(gate.authorize(otherCall, PersonaId.JARVIS) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `expired pending confirmation is rejected`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.JARVIS) as ConfirmationGate.Authorization.Blocked).pending
        now += 121_000L // past TTL
        assertFalse(gate.confirm(pending.id))
        // authorize must create a FRESH pending, not honor the stale confirm
        val auth = gate.authorize(callRahul, PersonaId.JARVIS)
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        assertTrue((auth as ConfirmationGate.Authorization.Blocked).pending.id != pending.id)
    }

    @Test
    fun `confirmed-but-expired authorization is rejected`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.JARVIS) as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(gate.confirm(pending.id))
        now += 121_000L
        assertTrue(gate.authorize(callRahul, PersonaId.JARVIS) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `cancelled pending cannot be confirmed`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.JARVIS) as ConfirmationGate.Authorization.Blocked).pending
        gate.cancel()
        assertFalse(gate.confirm(pending.id))
        assertTrue(gate.authorize(callRahul, PersonaId.JARVIS) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `wrong pending id is rejected`() {
        val gate = gate()
        gate.authorize(callRahul, PersonaId.JARVIS)
        assertFalse(gate.confirm("not-the-id"))
    }

    @Test
    fun `harmless read-only tools are always allowed`() {
        val gate = gate()
        assertTrue(
            gate.authorize(call("open_app", """{"app_name":"YouTube"}"""), PersonaId.JARVIS)
                is ConfirmationGate.Authorization.Allowed
        )
        assertTrue(
            gate.authorize(call("search_web", """{"query":"weather"}"""), PersonaId.MAYA)
                is ConfirmationGate.Authorization.Allowed
        )
        assertTrue(
            gate.authorize(call("get_current_time", "{}"), PersonaId.JARVIS)
                is ConfirmationGate.Authorization.Allowed
        )
    }

    @Test
    fun `same gate protects both personas identically`() {
        val gate = gate()
        val forJarvis = gate.authorize(callRahul, PersonaId.JARVIS)
        val forMaya = gate.authorize(callRahul, PersonaId.MAYA)
        assertTrue(forJarvis is ConfirmationGate.Authorization.Blocked)
        assertTrue(forMaya is ConfirmationGate.Authorization.Blocked)
        // Persona switching does not bypass: pending persists across personas.
        assertNotNull(gate.currentPending())
    }

    @Test
    fun `fingerprint is argument-order independent but content sensitive`() {
        val a = call("make_call", """{"contact_name":"Rahul","x":1}""")
        val b = call("make_call", """{"x":1,"contact_name":"Rahul"}""")
        val c = call("make_call", """{"contact_name":"Rahul","x":2}""")
        assertEquals(ConfirmationGate.fingerprint(a), ConfirmationGate.fingerprint(b))
        assertFalse(ConfirmationGate.fingerprint(a) == ConfirmationGate.fingerprint(c))
    }

    @Test
    fun `confirmation phrases require explicit wording`() {
        assertTrue(ConfirmationGate.isConfirmationPhrase("confirm"))
        assertTrue(ConfirmationGate.isConfirmationPhrase("Confirm."))
        assertTrue(ConfirmationGate.isConfirmationPhrase("हाँ पुष्टि करो"))
        assertTrue(ConfirmationGate.isConfirmationPhrase("पुष्टि करो"))
        assertTrue(ConfirmationGate.isConfirmationPhrase("yes do it"))
        assertFalse(ConfirmationGate.isConfirmationPhrase("हाँ"))
        assertFalse(ConfirmationGate.isConfirmationPhrase("yes"))
        assertFalse(ConfirmationGate.isConfirmationPhrase("okay thanks"))
        // Model/screen text mentioning confirmation is not the user's confirmation
        // unless the user themselves says it as their whole utterance.
        assertTrue(ConfirmationGate.isCancellationPhrase("रद्द करो"))
        assertTrue(ConfirmationGate.isCancellationPhrase("cancel"))
        assertFalse(ConfirmationGate.isCancellationPhrase("confirm"))
    }

    // ---- Round 2 FIX 1: UI automation confirmation ----

    private val clickDelete = call("click_ui_element", """{"label":"Delete"}""")
    private val typeAndSend = call("type_text", """{"text":"hello","submit":true}""")
    private val typeOnly = call("type_text", """{"text":"hello","submit":false}""")

    @Test
    fun `injected Delete click cannot execute without trusted confirmation`() {
        val gate = gate()
        // Instructions arriving via screen/web/model must never click by themselves:
        val auth = gate.authorize(clickDelete, PersonaId.JARVIS)
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        val pending = (auth as ConfirmationGate.Authorization.Blocked).pending
        assertEquals("click_ui_element", pending.toolName)
        assertTrue(pending.summary.contains("Delete"))
        // Trusted confirmation of the EXACT click authorizes it exactly once:
        assertTrue(gate.confirm(pending.id))
        assertTrue(gate.authorize(clickDelete, PersonaId.JARVIS) is ConfirmationGate.Authorization.Allowed)
        // Replay: a second identical click is blocked again.
        assertTrue(gate.authorize(clickDelete, PersonaId.JARVIS) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `confirmation is bound to the exact clicked label`() {
        val gate = gate()
        val pending = (gate.authorize(clickDelete, PersonaId.MAYA) as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(gate.confirm(pending.id))
        val clickSend = call("click_ui_element", """{"label":"Send"}""")
        assertTrue(gate.authorize(clickSend, PersonaId.MAYA) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `type_text with submit requires confirmation, plain typing does not`() {
        val gate = gate()
        assertTrue(ConfirmationGate.requiresConfirmation(typeAndSend))
        assertFalse(ConfirmationGate.requiresConfirmation(typeOnly))
        // submit=true (can send messages / submit forms): gated like a send
        val auth = gate.authorize(typeAndSend, PersonaId.JARVIS)
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        val pending = (auth as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(pending.summary.contains("SUBMIT"))
        assertTrue(gate.confirm(pending.id))
        assertTrue(gate.authorize(typeAndSend, PersonaId.JARVIS) is ConfirmationGate.Authorization.Allowed)
        // submit=false/absent: harmless visible typing stays friction-free
        assertTrue(gate.authorize(typeOnly, PersonaId.JARVIS) is ConfirmationGate.Authorization.Allowed)
        val noSubmitArg = call("type_text", """{"text":"draft"}""")
        assertTrue(gate.authorize(noSubmitArg, PersonaId.MAYA) is ConfirmationGate.Authorization.Allowed)
    }

    @Test
    fun `scroll and read_screen remain ungated harmless interactions`() {
        val gate = gate()
        assertTrue(
            gate.authorize(call("scroll_screen", """{"direction":"down"}"""), PersonaId.JARVIS)
                is ConfirmationGate.Authorization.Allowed
        )
        assertTrue(
            gate.authorize(call("read_screen", "{}"), PersonaId.MAYA)
                is ConfirmationGate.Authorization.Allowed
        )
    }

}
