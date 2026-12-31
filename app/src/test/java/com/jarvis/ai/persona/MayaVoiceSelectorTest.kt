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

    // ---- Voice restoration: gender preference + never JARVIS's voice ----

    @Test
    fun `female hinted voice preferred over higher quality male voice`() {
        val voices = listOf(
            voice("en-us-male-voice", "en-US", quality = 500),
            voice("en-in-female-voice", "en-IN", quality = 300)
        )
        val resolved = MayaVoiceSelector.resolveVoice(voices, "en", null)
        assertEquals("en-in-female-voice", resolved?.name)
    }

    @Test
    fun `jarvis selected voice is never handed to MAYA`() {
        val voices = listOf(
            voice("en-in-jarvis-pick", "en-IN", quality = 500),
            voice("en-in-other-voice", "en-IN", quality = 300)
        )
        val resolved = MayaVoiceSelector.resolveVoice(
            voices, "en", null, excludeVoiceName = "en-in-jarvis-pick"
        )
        assertEquals("en-in-other-voice", resolved?.name)
    }

    @Test
    fun `only jarvis voice installed resolves null for MAYA - unavailable not fallback`() {
        val voices = listOf(voice("en-in-jarvis-pick", "en-IN", quality = 500))
        val resolved = MayaVoiceSelector.resolveVoice(
            voices, "en", null, excludeVoiceName = "en-in-jarvis-pick"
        )
        assertNull(resolved)
    }

    @Test
    fun `hindi female voice preferred for hindi replies`() {
        // MAYA must speak Hindi replies with a Hindi voice, preferring the
        // female-hinted one over a higher-quality male Hindi voice.
        val voices = listOf(
            voice("hi-in-male-voice", "hi-IN", quality = 500),
            voice("hi-in-female-voice", "hi-IN", quality = 300)
        )
        val resolved = MayaVoiceSelector.resolveVoice(voices, "hi", null)
        assertEquals("hi-in-female-voice", resolved?.name)
    }

}
