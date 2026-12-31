package com.jarvis.ai.voice

/**
 * Pure guard deciding whether a recognized utterance should be ignored
 * as likely app/media playback leakage (Reels/dialogues/lyrics picked up
 * by the mic) rather than the user's own voice.
 *
 * Honest limits: Android's SpeechRecognizer does not expose who spoke or
 * a speaker embedding, and the app must not add a second microphone
 * listener or duplicate recognizer. Perfect speaker-vs-media separation
 * is therefore not possible on this platform pipeline. What IS possible,
 * without touching the mic/TTS architecture:
 *  - the recognizer's own confidence score (when the platform provides
 *    it): garbled far-field media audio typically scores much lower than
 *    the user's voice near the device;
 *  - whether OTHER media playback is active (AudioManager playback
 *    configurations) at recognition time.
 *
 * The guard only ever ignores LOW-confidence text WHILE media is playing
 * and confidence was actually reported. When confidence is unavailable it
 * always proceeds (fail-open for the user's real voice, per requirement:
 * "मेरी आवाज़ सुनाई दे"). Wake-word standby gating (existing) remains the
 * primary ambient-speech filter.
 */
object MediaPlaybackGuard {

    /**
     * Minimum recognizer confidence to accept an utterance while other
     * media playback is active. Deliberately moderate: only clearly
     * garbled/low-confidence recognitions are dropped.
     */
    const val MIN_CONFIDENCE_DURING_MEDIA = 0.45f

    fun shouldIgnore(
        mediaPlaybackActive: Boolean,
        confidence: Float?
    ): Boolean {
        if (!mediaPlaybackActive) return false
        if (confidence == null) return false
        return confidence < MIN_CONFIDENCE_DURING_MEDIA
    }
}
