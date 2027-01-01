package com.jarvis.ai.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Single-shared-mic invariant: at most one capture session is current at
 * any moment; starting a new session (or invalidating) instantly makes
 * every earlier session's callbacks stale and safely rejectable.
 */
class CaptureSessionGuardTest {

    @Test
    fun `first session is current and id zero never is`() {
        val guard = CaptureSessionGuard()
        val id = guard.begin()
        assertTrue(id > 0)
        assertTrue(guard.isCurrent(id))
        assertFalse(guard.isCurrent(0))
        assertFalse(guard.isCurrent(id + 100))
    }

    @Test
    fun `begin supersedes the previous session immediately`() {
        val guard = CaptureSessionGuard()
        val first = guard.begin()
        val second = guard.begin()
        assertTrue(second > first)
        assertFalse(guard.isCurrent(first))
        assertTrue(guard.isCurrent(second))
    }

    @Test
    fun `invalidate ends the active session`() {
        val guard = CaptureSessionGuard()
        val id = guard.begin()
        guard.invalidate()
        assertFalse(guard.isCurrent(id))
        // A later begin is a fresh, current generation again.
        val next = guard.begin()
        assertTrue(guard.isCurrent(next))
        assertFalse(guard.isCurrent(id))
    }

    @Test
    fun `startedCount tracks total begins for diagnostics`() {
        val guard = CaptureSessionGuard()
        assertEquals(0L, guard.startedCount)
        repeat(7) { guard.begin() }
        assertEquals(7L, guard.startedCount)
        guard.invalidate()
        assertEquals(7L, guard.startedCount)
    }

    @Test
    fun `many rapid begins keep exactly the last session current`() {
        val guard = CaptureSessionGuard()
        var last = 0
        repeat(100) { last = guard.begin() }
        assertTrue(guard.isCurrent(last))
        assertFalse(guard.isCurrent(last - 1))
        assertEquals(100L, guard.startedCount)
    }
}
