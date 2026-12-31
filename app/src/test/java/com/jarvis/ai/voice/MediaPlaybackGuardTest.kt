package com.jarvis.ai.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * App media audio must not become a voice command, while the user's real
 * voice during playback must still work. The guard is deliberately
 * fail-open: it only drops recognitions the platform scored very low
 * WHILE other media playback is active.
 */
class MediaPlaybackGuardTest {

    @Test
    fun `low confidence during media playback is ignored`() {
        assertTrue(MediaPlaybackGuard.shouldIgnore(mediaPlaybackActive = true, confidence = 0.1f))
        assertTrue(MediaPlaybackGuard.shouldIgnore(mediaPlaybackActive = true, confidence = 0.44f))
    }

    @Test
    fun `confident user voice during media playback proceeds`() {
        assertFalse(MediaPlaybackGuard.shouldIgnore(mediaPlaybackActive = true, confidence = 0.45f))
        assertFalse(MediaPlaybackGuard.shouldIgnore(mediaPlaybackActive = true, confidence = 0.9f))
    }

    @Test
    fun `no media playback never ignores`() {
        assertFalse(MediaPlaybackGuard.shouldIgnore(mediaPlaybackActive = false, confidence = 0.0f))
        assertFalse(MediaPlaybackGuard.shouldIgnore(mediaPlaybackActive = false, confidence = null))
    }

    @Test
    fun `missing confidence never blocks the user voice`() {
        assertFalse(MediaPlaybackGuard.shouldIgnore(mediaPlaybackActive = true, confidence = null))
    }
}
