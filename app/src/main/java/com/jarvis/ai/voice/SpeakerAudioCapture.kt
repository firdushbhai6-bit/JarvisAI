package com.jarvis.ai.voice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Captures temporary 16 kHz mono PCM audio for speaker verification.
 * The caller must stop other microphone consumers before capture.
 */
class SpeakerAudioCapture {

    suspend fun capture(
        durationMs: Int = DEFAULT_DURATION_MS,
        onRecordingStateChanged: (Boolean) -> Unit = {}
    ): FloatArray =
        withContext(Dispatchers.IO) {
            require(durationMs in MIN_DURATION_MS..MAX_DURATION_MS) {
                "Invalid speaker capture duration"
            }

            val sampleCount = SAMPLE_RATE * durationMs / 1000
            val minBufferBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )

            check(minBufferBytes > 0) {
                "Speaker microphone buffer is unavailable: $minBufferBytes"
            }

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBufferBytes * 2, 8192)
            )

            try {
                check(recorder.state == AudioRecord.STATE_INITIALIZED) {
                    "Speaker microphone could not be initialized"
                }

                val output = FloatArray(sampleCount)
                val buffer = ShortArray(maxOf(320, minBufferBytes / 2))

                recorder.startRecording()
                check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "Speaker microphone did not start"
                }
                onRecordingStateChanged(true)

                var offset = 0
                while (offset < sampleCount) {
                    coroutineContext.ensureActive()

                    val requested = minOf(buffer.size, sampleCount - offset)
                    val count = recorder.read(
                        buffer,
                        0,
                        requested,
                        AudioRecord.READ_NON_BLOCKING
                    )

                    if (count == 0) {
                        delay(10)
                        continue
                    }

                    check(count > 0) {
                        "Speaker microphone read failed: $count"
                    }

                    for (i in 0 until count) {
                        output[offset + i] = buffer[i] / 32768.0f
                    }
                    offset += count
                }

                var squaredSum = 0.0
                var clippedSamples = 0

                for (sample in output) {
                    squaredSum += sample.toDouble() * sample.toDouble()
                    if (abs(sample) >= CLIPPING_THRESHOLD) clippedSamples++
                }

                val rms = sqrt(squaredSum / output.size)
                val clippingRatio = clippedSamples.toDouble() / output.size

                check(rms >= MIN_RMS) {
                    "Voice sample is too quiet; please speak clearly"
                }
                check(clippingRatio <= MAX_CLIPPING_RATIO) {
                    "Voice sample is distorted; move slightly away from the microphone"
                }

                output
            } finally {
                runCatching { onRecordingStateChanged(false) }
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                }
                recorder.release()
            }
        }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val DEFAULT_DURATION_MS = 4_000
        private const val MIN_DURATION_MS = 2_000
        private const val MAX_DURATION_MS = 8_000
        private const val MIN_RMS = 0.008
        private const val CLIPPING_THRESHOLD = 0.995f
        private const val MAX_CLIPPING_RATIO = 0.10
    }
}
