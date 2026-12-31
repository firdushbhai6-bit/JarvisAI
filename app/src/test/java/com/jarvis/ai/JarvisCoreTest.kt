package com.jarvis.ai

import com.jarvis.ai.automation.ContactsCaller
import com.jarvis.ai.gemini.GeminiToolSchema
import com.jarvis.ai.voice.JarvisVoiceEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisCoreTest {

    @Test
    fun `tool schema contains all core operator tools`() {
        val decls = GeminiToolSchema.buildFunctionDeclarations()
        val names = (0 until decls.length()).map { decls.getJSONObject(it).getString("name") }.toSet()
        assertTrue(names.contains("open_app"))
        assertTrue(names.contains("make_call"))
        assertTrue(names.contains("read_screen"))
        assertTrue(names.contains("set_screen_awareness"))
        assertTrue(names.contains("type_text"))
        assertTrue(names.contains("run_termux_command"))
        assertTrue(names.contains("search_web"))
        assertTrue(names.contains("save_memory"))
    }

    @Test
    fun `wake word and emergency stop detection work accurately`() {
        assertTrue(JarvisVoiceEngine.isWakeWordOnly("Hey Jarvis"))
        assertTrue(JarvisVoiceEngine.isWakeWordOnly("jarvis!"))
        assertFalse(JarvisVoiceEngine.isWakeWordOnly("Hey Jarvis open YouTube"))
        assertTrue(JarvisVoiceEngine.containsWakeWord("Hey Jarvis open YouTube"))
        assertFalse(JarvisVoiceEngine.containsWakeWord("random background conversation"))
        assertEquals("open YouTube", JarvisVoiceEngine.stripWakeWord("Hey Jarvis open YouTube"))
        assertTrue(JarvisVoiceEngine.isEmergencyStopPhrase("Jarvis stop"))
        assertTrue(JarvisVoiceEngine.isEmergencyStopPhrase("Jarvis ruk jao"))
    }

    @Test
    fun `maya wake addressing and emergency stop are additive`() {
        // MAYA addressing passes the wake gate; random speech still does not.
        assertTrue(JarvisVoiceEngine.containsWakeWord("माया, मेरी बात सुनो"))
        assertTrue(JarvisVoiceEngine.containsWakeWord("Hey Maya open YouTube"))
        assertFalse(JarvisVoiceEngine.containsWakeWord("random background conversation"))
        // JARVIS wake behaviour is unchanged.
        assertTrue(JarvisVoiceEngine.isWakeWordOnly("Hey Jarvis"))
        assertEquals("open YouTube", JarvisVoiceEngine.stripWakeWord("Hey Jarvis open YouTube"))
        // MAYA address stripping (only applied while MAYA is active).
        assertEquals("मेरी बात सुनो", JarvisVoiceEngine.stripMayaAddress("माया, मेरी बात सुनो"))
        assertEquals("listen to me", JarvisVoiceEngine.stripMayaAddress("Hey Maya listen to me"))
        // Emergency stop covers both personas; JARVIS phrases unchanged.
        assertTrue(JarvisVoiceEngine.isEmergencyStopPhrase("Jarvis stop"))
        assertTrue(JarvisVoiceEngine.isEmergencyStopPhrase("माया रुक जाओ"))
        assertTrue(JarvisVoiceEngine.isEmergencyStopPhrase("maya stop"))
        assertFalse(JarvisVoiceEngine.isEmergencyStopPhrase("open YouTube"))
    }

    @Test
    fun `tool schema memory tools expose persona scope`() {
        val decls = GeminiToolSchema.buildFunctionDeclarations()
        val byName = (0 until decls.length()).associate {
            decls.getJSONObject(it).getString("name") to decls.getJSONObject(it)
        }
        assertTrue(byName.getValue("save_memory").getJSONObject("parameters").getJSONObject("properties").has("scope"))
        assertTrue(byName.getValue("recall_memories").getJSONObject("parameters").getJSONObject("properties").has("scope"))
    }

    @Test
    fun `contact alias normalization handles Hindi and English family terms`() {
        assertEquals("papa", ContactsCaller.normalizeSpokenContact("my father"))
        assertEquals("papa", ContactsCaller.normalizeSpokenContact("Papa"))
        assertEquals("mom", ContactsCaller.normalizeSpokenContact("Mummy"))
        assertEquals("rahul", ContactsCaller.normalizeSpokenContact("Rahul"))
    }
}
