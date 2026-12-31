package com.jarvis.ai.ui

import com.jarvis.ai.gemini.JarvisUiState
import com.jarvis.ai.ui.components.AvatarState
import com.jarvis.ai.ui.components.avatarStateFor
import com.jarvis.ai.ui.components.avatarStateLabel
import com.jarvis.ai.ui.components.useTwoColumnLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiAvatarStateTest {

    @Test
    fun `idle when nothing is happening`() {
        assertEquals(
            AvatarState.IDLE,
            avatarStateFor(isListening = false, isSpeaking = false, uiState = JarvisUiState.Idle)
        )
    }

    @Test
    fun `listening when mic is live and brain is idle`() {
        assertEquals(
            AvatarState.LISTENING,
            avatarStateFor(isListening = true, isSpeaking = false, uiState = JarvisUiState.Idle)
        )
    }

    @Test
    fun `thinking for plain thinking status`() {
        assertEquals(
            AvatarState.THINKING,
            avatarStateFor(false, false, JarvisUiState.Thinking("Thinking..."))
        )
    }

    @Test
    fun `executing only for tool execution statuses`() {
        assertEquals(
            AvatarState.EXECUTING,
            avatarStateFor(false, false, JarvisUiState.Thinking("Executing open_app..."))
        )
        assertEquals(
            AvatarState.THINKING,
            avatarStateFor(false, false, JarvisUiState.Thinking("Analyzing request..."))
        )
    }

    @Test
    fun `speaking wins over thinking`() {
        assertEquals(
            AvatarState.SPEAKING,
            avatarStateFor(false, true, JarvisUiState.Thinking("Thinking..."))
        )
        assertEquals(
            AvatarState.SPEAKING,
            avatarStateFor(false, true, JarvisUiState.Speaking("hello"))
        )
    }

    @Test
    fun `error always wins and is clearly labelled`() {
        assertEquals(
            AvatarState.ERROR,
            avatarStateFor(isListening = true, isSpeaking = true, uiState = JarvisUiState.Error("boom"))
        )
        assertEquals("ERROR", avatarStateLabel(AvatarState.ERROR))
        assertEquals("EXECUTING", avatarStateLabel(AvatarState.EXECUTING))
    }

    @Test
    fun `narrow portrait stacks panels`() {
        // Typical phone portrait (~360x640dp): single column.
        assertFalse(useTwoColumnLayout(360f, 640f))
        assertFalse(useTwoColumnLayout(412f, 800f))
    }

    @Test
    fun `wide or landscape uses two columns`() {
        assertTrue(useTwoColumnLayout(800f, 400f))   // landscape phone
        assertTrue(useTwoColumnLayout(720f, 1280f))  // large tablet/foldable
        assertTrue(useTwoColumnLayout(600f, 500f))   // squarish wide window
    }
}
