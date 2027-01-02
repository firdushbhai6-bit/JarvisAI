package com.jarvis.ai.automation

import com.jarvis.ai.gemini.GeminiToolSchema
import com.jarvis.ai.security.ConfirmationGate
import com.jarvis.ai.gemini.GeminiToolCall
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone-control upgrade contracts:
 *  - uninstall / clear-data / delete-file ALWAYS need spoken approval,
 *    even when directly commanded (never direct, never silent).
 *  - force-stop and move follow the sensitive-but-provenanced path.
 *  - SMS is a person-payload: direct only when the user named the person
 *    AND dictated the message words in the same utterance.
 *  - every AndroidActionEngine-owned tool exists in the Gemini schema.
 *  - pure helpers (SMS number, screen timeout, file-zone containment).
 */
class PhoneControlGateTest {

    private fun call(name: String, json: String) = GeminiToolCall(name, JSONObject(json))

    @Test
    fun `destructive phone tools are never direct, even when commanded`() {
        val explicit = "WhatsApp uninstall karo" // explicit Hindi command turn
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(
                call("uninstall_app", """{"app_name":"WhatsApp"}"""), explicit
            )
        )
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(
                call("clear_app_data", """{"app_name":"WhatsApp"}"""), "WhatsApp ka data clear karo"
            )
        )
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(
                call("delete_file", """{"path":"/storage/emulated/0/Documents/a.txt"}"""),
                "yeh file delete karo"
            )
        )
    }

    @Test
    fun `force-stop follows provenanced sensitive path`() {
        val stopCall = call("force_stop_app", """{"app_name":"YouTube"}""")
        // Explicit user command naming the app -> direct (minimum interruption).
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(stopCall, "stop youtube app")
        )
        // Derived (not user-commanded) -> spoken confirm first.
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(stopCall, "what is the weather today")
        )
        assertTrue(ConfirmationGate.SENSITIVE_TOOLS.contains("force_stop_app"))
    }

    @Test
    fun `sms needs user-named recipient and dictated words`() {
        val sms = call(
            "send_sms_message",
            """{"contact_name":"Rahul","message":"kal milte hain"}"""
        )
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(sms, "Rahul ko sms bhejo kal milte hain")
        )
        // A command verb alone must not sms an unuttered person/message.
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(sms, "use samjha do")
        )
        assertTrue(ConfirmationGate.userCommandAuthorizes(sms, "rahul ko ye sms bhejo kal milte hain"))
        assertFalse(ConfirmationGate.userCommandAuthorizes(sms, "papa ko phone karo"))
    }

    @Test
    fun `gate summaries name the exact sensitive target`() {
        assertTrue(
            ConfirmationGate.summarize(call("uninstall_app", """{"app_name":"WhatsApp"}"""))
                .contains("WhatsApp")
        )
        assertTrue(
            ConfirmationGate.summarize(
                call("delete_file", """{"path":"/data/JARVIS/old.txt"}""")
            ).contains("old.txt")
        )
        assertTrue(
            ConfirmationGate.summarize(
                call("send_sms_message", """{"contact_name":"Rahul","message":"hi"}""")
            ).contains("Rahul")
        )
    }

    @Test
    fun `every android-engine tool exists in the gemini schema`() {
        val decls = GeminiToolSchema.buildFunctionDeclarations()
        val names = mutableSetOf<String>()
        for (i in 0 until decls.length()) {
            names.add(decls.getJSONObject(i).optString("name"))
        }
        val missing = AndroidActionEngine.OWNED_TOOLS.filter { it !in names }
        assertTrue("Owned tools missing from schema: $missing", missing.isEmpty())
        // And the long-standing JarvisActionEngine tools must still be there.
        listOf(
            "open_app", "make_call", "send_whatsapp_message", "navigate_system",
            "set_wifi", "set_bluetooth", "gmail_send_reply", "run_termux_command"
        ).forEach { assertTrue("schema lost tool $it", it in names) }
    }

    @Test
    fun `sms recipient normalization keeps plus, strips punctuation, rejects names`() {
        assertEquals("+919876543210", AndroidActionEngine.normalizeSmsRecipient("+91 98765-43210"))
        assertEquals("9876543210", AndroidActionEngine.normalizeSmsRecipient("(987) 654-3210"))
        assertEquals("919876543210", AndroidActionEngine.normalizeSmsRecipient("91 98765 43210"))
        assertNull(AndroidActionEngine.normalizeSmsRecipient("Rahul Sharma"))
        assertNull(AndroidActionEngine.normalizeSmsRecipient("12345"))
        assertNull(AndroidActionEngine.normalizeSmsRecipient(""))
        assertNull(AndroidActionEngine.normalizeSmsRecipient("+91-98765-ABCDE"))
    }

    @Test
    fun `screen timeout conversion is minutes to milliseconds`() {
        assertEquals(60_000, AndroidActionEngine.screenTimeoutMsForMinutes(1))
        assertEquals(120_000, AndroidActionEngine.screenTimeoutMsForMinutes(2))
        assertEquals(1_800_000, AndroidActionEngine.screenTimeoutMsForMinutes(30))
    }

    @Test
    fun `file zone containment refuses escapes and sibling prefixes`() {
        val root = "/storage/emulated/0/Android/data/com.jarvis.ai/files/Documents"
        assertTrue(FileController.isUnderRoot("$root/JARVIS/a.txt", root))
        assertTrue(FileController.isUnderRoot(root, root))
        assertFalse(FileController.isUnderRoot("/storage/emulated/0/Android/data/com.jarvis.ai/files2/a.txt", root))
        assertFalse(FileController.isUnderRoot("/storage/emulated/0/Download/a.txt", root))
        assertEquals("1 KB", FileController.sizeLabel(1024))
        assertEquals("1.0 MB", FileController.sizeLabel(1024 * 1024))
    }
}
