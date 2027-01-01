package com.jarvis.ai.voice

import java.util.concurrent.atomic.AtomicLong

/**
 * Generation guard for the ONE shared microphone capture pipeline.
 *
 * Android's SpeechRecognizer is one-shot: continuous listening is a
 * sequence of short sessions on a single recognizer instance owned by
 * [JarvisVoiceEngine] (never two recognizers, never a second listener for
 * the other persona). This guard makes "at most one active session" an
 * enforceable invariant instead of a hope:
 *
 * - [begin] starts a new generation; every earlier generation instantly
 *   becomes stale, so late callbacks from a destroyed recognizer (its
 *   asynchronous onError/onResults echoes) can be ignored instead of
 *   corrupting the live session's state.
 * - [invalidate] ends the active session (stop / superseded by a new one).
 * - [isCurrent] is the check every recognizer callback performs first.
 *
 * [startedCount] is the diagnostics counter surfaced in Settings: it
 * proves sessions rotate on one pipeline instead of accumulating.
 */
class CaptureSessionGuard {

    private val generation = AtomicLong(0L)
    private val started = AtomicLong(0L)

    /** Begins a new capture session and returns its generation id (> 0). */
    fun begin(): Int {
        started.incrementAndGet()
        return generation.incrementAndGet().toInt()
    }

    /** Ends the active session; its callbacks are stale from now on. */
    fun invalidate() {
        generation.incrementAndGet()
    }

    /** True only for the currently active generation (0 is never current). */
    fun isCurrent(sessionId: Int): Boolean =
        sessionId != 0 && generation.get() == sessionId.toLong()

    /** Total sessions begun since this guard was created (diagnostics). */
    val startedCount: Long
        get() = started.get()
}
