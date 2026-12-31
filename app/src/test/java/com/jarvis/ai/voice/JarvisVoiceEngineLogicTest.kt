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
}
