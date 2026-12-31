package com.jarvis.ai.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Voice restoration: pure recognizer-language decisions.
 * Auto must be Hindi-first (English/Hinglish ride along via the language
 * preference extra), and on-device recognition must never be preferred for
 * Hindi intents (en-only on-device packs caused permanent language errors).
 */
class JarvisVoiceEngineLogicTest {

    @Test
    fun `auto defaults recognition to Hindi`() {
        assertEquals("hi-IN", JarvisVoiceEngine.effectiveRecognitionLanguage("auto"))
        assertEquals("hi-IN", JarvisVoiceEngine.effectiveRecognitionLanguage(""))
        assertEquals("hi-IN", JarvisVoiceEngine.effectiveRecognitionLanguage("something-else"))
    }

    @Test
    fun `explicit language settings are honoured`() {
        assertEquals("hi-IN", JarvisVoiceEngine.effectiveRecognitionLanguage("hi-IN"))
        assertEquals("en-IN", JarvisVoiceEngine.effectiveRecognitionLanguage("en-IN"))
    }

    @Test
    fun `on-device preferred only for English on API 31 plus`() {
        // 31 = Build.VERSION_CODES.S
        assertTrue(
            JarvisVoiceEngine.shouldPreferOnDeviceRecognizer("en-IN", sdkInt = 31, onDeviceAvailable = true, forceStandard = false)
        )
        assertFalse(
            JarvisVoiceEngine.shouldPreferOnDeviceRecognizer("hi-IN", sdkInt = 35, onDeviceAvailable = true, forceStandard = false)
        )
        assertFalse(
            JarvisVoiceEngine.shouldPreferOnDeviceRecognizer("auto", sdkInt = 35, onDeviceAvailable = true, forceStandard = false)
        )
        assertFalse(
            JarvisVoiceEngine.shouldPreferOnDeviceRecognizer("en-IN", sdkInt = 30, onDeviceAvailable = true, forceStandard = false)
        )
        assertFalse(
            JarvisVoiceEngine.shouldPreferOnDeviceRecognizer("en-IN", sdkInt = 35, onDeviceAvailable = false, forceStandard = false)
        )
        assertFalse(
            JarvisVoiceEngine.shouldPreferOnDeviceRecognizer("en-IN", sdkInt = 35, onDeviceAvailable = true, forceStandard = true)
        )
    }

    @Test
    fun `client error restarts only when continuous and not intentional stop`() {
        // Real recognizer death while background loop is on -> restart.
        assertTrue(JarvisVoiceEngine.shouldRestartOnClientError(true, false, 5000L))
        // Our own destroy() echo right after Stop/Mute -> must NOT resurrect.
        assertFalse(JarvisVoiceEngine.shouldRestartOnClientError(true, false, 100L))
        // While TTS is speaking, the utterance callbacks own the restart.
        assertFalse(JarvisVoiceEngine.shouldRestartOnClientError(true, true, 5000L))
        // Loop off -> never restart.
        assertFalse(JarvisVoiceEngine.shouldRestartOnClientError(false, false, 5000L))
    }

    @Test
    fun `conversation window covers natural background follow-ups`() {
        // Background standby discards nameless speech after this window;
        // 90s covers normal reply pauses for both personas.
        assertEquals(90_000L, JarvisVoiceEngine.CONVERSATION_WINDOW_MS)
    }
}
