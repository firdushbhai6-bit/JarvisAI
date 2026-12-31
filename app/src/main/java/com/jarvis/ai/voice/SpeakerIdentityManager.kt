package com.jarvis.ai.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.jarvis.ai.data.security.VoiceProfileStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Coordinates guided enrollment and session-start speaker verification.
 *
 * This is speaker similarity, not liveness detection. A recording or voice
 * imitation may still spoof it. The initial threshold requires device testing.
 */
class SpeakerIdentityManager(context: Context) {
    private val appContext = context.applicationContext
    private val profileStore = VoiceProfileStore(appContext)
    private val modelManager = SpeakerModelManager(appContext)
    private val audioCapture = SpeakerAudioCapture()
    private val operationMutex = Mutex()

    suspend fun hasStoredProfile(): Boolean = withContext(Dispatchers.IO) {
        try {
            profileStore.loadEmbeddings().isNotEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun enroll(
        promptAndWait: suspend (String) -> Unit,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
        onRecordingStateChanged: (Boolean) -> Unit = {}
    ) = operationMutex.withLock {
        ensureMicrophonePermission()
        require(SAMPLE_PROMPTS.size == REQUIRED_SAMPLES)

        val modelFile = modelManager.ensureModel()
        val embeddings = ArrayList<FloatArray>(REQUIRED_SAMPLES)

        SpeakerEmbeddingEngine(modelFile).use { engine ->
            SAMPLE_PROMPTS.forEachIndexed { index, prompt ->
                promptAndWait(prompt)
                val audio = audioCapture.capture(onRecordingStateChanged = onRecordingStateChanged)
                val embedding = withContext(Dispatchers.Default) {
                    engine.extract(audio)
                }
                embeddings += embedding
                onProgress(index + 1, REQUIRED_SAMPLES)
            }
        }

        val consistency = averagePairSimilarity(embeddings)
        check(consistency >= ENROLLMENT_CONSISTENCY_MIN) {
            "Voice samples were inconsistent (${"%.3f".format(consistency)}). Please retry enrollment in a quiet place."
        }

        withContext(Dispatchers.IO) {
            profileStore.saveEmbeddings(embeddings)
            // Verify that the encrypted profile can be read back before success.
            val saved = profileStore.loadEmbeddings()
            check(saved.size == REQUIRED_SAMPLES) {
                "Saved voice profile could not be validated"
            }
        }
    }

    suspend fun authenticate(
        promptAndWait: suspend (String) -> Unit
    ): VerificationResult = operationMutex.withLock {
        ensureMicrophonePermission()
        val enrolled = withContext(Dispatchers.IO) {
            profileStore.loadEmbeddings()
        }
        check(enrolled.isNotEmpty()) {
            "No valid enrolled voice profile exists. Enroll your voice first."
        }

        val modelFile = modelManager.ensureModel()
        promptAndWait(AUTH_PROMPT)

        val audio = audioCapture.capture()
        val probe = SpeakerEmbeddingEngine(modelFile).use { engine ->
            withContext(Dispatchers.Default) {
                engine.extract(audio)
            }
        }

        require(enrolled.all { it.size == probe.size }) {
            "Stored voice profile does not match the installed speaker model"
        }

        val score = withContext(Dispatchers.Default) {
            enrolled.map { cosineSimilarity(it, probe) }.average().toFloat()
        }

        VerificationResult(
            accepted = score >= AUTHENTICATION_THRESHOLD,
            similarity = score,
            threshold = AUTHENTICATION_THRESHOLD
        )
    }

    suspend fun resetProfile() = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            profileStore.deleteProfile()
        }
    }

    private fun ensureMicrophonePermission() {
        check(
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            "Microphone permission is required for voice identity verification"
        }
    }

    private fun averagePairSimilarity(vectors: List<FloatArray>): Double {
        if (vectors.size < 2) return 1.0
        var total = 0.0
        var pairs = 0
        for (i in vectors.indices) {
            for (j in i + 1 until vectors.size) {
                total += cosineSimilarity(vectors[i], vectors[j])
                pairs++
            }
        }
        return if (pairs == 0) 1.0 else total / pairs
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Double {
        require(a.isNotEmpty() && a.size == b.size)
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val x = a[i].toDouble()
            val y = b[i].toDouble()
            dot += x * y
            normA += x * x
            normB += y * y
        }
        val denominator = sqrt(normA * normB)
        require(denominator.isFinite() && denominator > 1.0e-12) {
            "Invalid speaker embedding norm"
        }
        return (dot / denominator).coerceIn(-1.0, 1.0)
    }

    data class VerificationResult(
        val accepted: Boolean,
        val similarity: Float,
        val threshold: Float
    )

    companion object {
        const val REQUIRED_SAMPLES = 6

        // Initial experimental values only; calibrate with genuine and impostor
        // samples on the target phone before enabling this as an access control.
        const val AUTHENTICATION_THRESHOLD = 0.62f
        private const val ENROLLMENT_CONSISTENCY_MIN = 0.55

        private val SAMPLE_PROMPTS = listOf(
            "पहला वाक्य बोलिए: मेरा नाम और मेरी आवाज़ मेरी पहचान है।",
            "दूसरा वाक्य बोलिए: आज मैं JARVIS के साथ काम कर रहा हूँ।",
            "तीसरा वाक्य बोलिए: Please remember the sound of my natural voice.",
            "चौथा वाक्य बोलिए: मैं सामान्य आवाज़ में साफ़ और आराम से बोलता हूँ।",
            "पाँचवाँ वाक्य बोलिए: Jarvis, listen carefully and understand my commands.",
            "आखिरी वाक्य बोलिए: मेरी आवाज़ से मेरी पहचान की पुष्टि होनी चाहिए।"
        )

        private const val AUTH_PROMPT =
            "Voice check. कृपया बोलिए: JARVIS, यह मेरी असली आवाज़ है।"
    }
}
