package com.jarvis.ai.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Real-time Voice Activity Detector (VAD) that runs ONLY while JARVIS TTS is speaking.
 * Uses VOICE_COMMUNICATION + AcousticEchoCanceler so JARVIS's own speaker output
 * does not falsely trigger interruption, while user speech stops TTS within ~80ms.
 */
class BargeInDetector(
    private val scope: CoroutineScope
) {
    private var monitorJob: Job? = null
    @Volatile
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null

    @SuppressLint("MissingPermission")
    fun start(
        rmsThreshold: Double = 1450.0,
        consecutiveFramesRequired: Int = 4,
        onSpeechDetected: () -> Unit
    ) {
        stop()
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(1024)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (_: Exception) {
            null
        } ?: return

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return
        }

        audioRecord = record
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
            }
        }

        monitorJob = scope.launch(Dispatchers.IO) {
            val frameSize = 320 // 20ms at 16kHz
            val buffer = ShortArray(frameSize)
            var hitCount = 0
            // Brief grace period so initial TTS audio pop doesn't trigger
            var warmupFrames = 10

            try {
                record.startRecording()
                while (isActive) {
                    val read = record.read(buffer, 0, frameSize)
                    if (read <= 0) continue
                    if (warmupFrames > 0) {
                        warmupFrames--
                        continue
                    }

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = buffer[i].toDouble()
                        sumSq += s * s
                    }
                    val rms = sqrt(sumSq / read)
                    if (rms > rmsThreshold) {
                        hitCount++
                        if (hitCount >= consecutiveFramesRequired) {
                            stopInternal()
                            onSpeechDetected()
                            break
                        }
                    } else {
                        hitCount = (hitCount - 1).coerceAtLeast(0)
                    }
                }
            } catch (_: Exception) {
                // Ignore read errors on teardown
            } finally {
                stopInternal()
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
        stopInternal()
    }

    @Synchronized
    private fun stopInternal() {
        runCatching { aec?.release() }
        aec = null
        runCatching { ns?.release() }
        ns = null
        runCatching {
            audioRecord?.let {
                if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    it.stop()
                }
                it.release()
            }
        }
        audioRecord = null
    }
}
