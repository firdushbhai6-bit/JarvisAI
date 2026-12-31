package com.jarvis.ai.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MayaVoiceSelectorTest {

    private fun voice(
        name: String,
        lang: String,
        network: Boolean = false,
        quality: Int = 500,
        latency: Int = 200
    ) = MayaVoiceCandidate(
        name = name,
        languageTag = lang,
        requiresNetwork = network,
        isNetworkConnectionRequired = network,
        qualityRank = quality,
        latencyRank = latency,
        nameHint = MayaVoiceSelector.nameGenderHint(name)
    )

    private val installed = listOf(
        voice("en-in-x-ven-network", "en-IN", network = true, quality = 400, latency = 300),
        voice("hi-in-female-voice", "hi-IN", network = false, quality = 450, latency = 200),
        voice("en-us-male-voice", "en-US", network = false, quality = 100, latency = 100)
    )

    @Test
    fun `devanagari majority reply picks hindi`() {
        assertEquals("hi", MayaVoiceSelector.replyLanguage("हाँ बाबू, बताओ क्या हुआ?"))
        assertEquals("hi", MayaVoiceSelector.replyLanguage("मेरे बाबू, खाना खाया या नहीं?"))
    }

    @Test
    fun `latin reply picks english`() {
        assertEquals("en", MayaVoiceSelector.replyLanguage("Hello baboo, tell me what happened?"))
        assertEquals("en", MayaVoiceSelector.replyLanguage("Opening YouTube for you, sir."))
    }

    @Test
    fun `saved hindi voice wins for hindi replies`() {
        val resolved = MayaVoiceSelector.resolveVoice(installed, "hi", "hi-in-female-voice")
        assertEquals("hi-in-female-voice", resolved?.name)
    }

    @Test
    fun `saved voice for wrong language is ignored`() {
        // Saved Hindi voice must not be used for an English reply.
        val resolved = MayaVoiceSelector.resolveVoice(installed, "en", "hi-in-female-voice")
        assertTrue(resolved?.languageTag?.startsWith("en") == true)
    }

    @Test
    fun `no installed voice for language resolves null - never falls back`() {
        val resolved = MayaVoiceSelector.resolveVoice(installed, "fr", "")
        assertNull(resolved)
        assertFalse(MayaVoiceSelector.hasUsableVoice(installed, "fr"))
        assertTrue(MayaVoiceSelector.hasUsableVoice(installed, "hi"))
    }

    @Test
    fun `name gender hint only reads the name`() {
        assertEquals("female", MayaVoiceSelector.nameGenderHint("hi-in-female-voice"))
        assertEquals("male", MayaVoiceSelector.nameGenderHint("en-us-male-voice"))
        assertEquals("", MayaVoiceSelector.nameGenderHint("en-in-x-ven-network"))
    }
}
