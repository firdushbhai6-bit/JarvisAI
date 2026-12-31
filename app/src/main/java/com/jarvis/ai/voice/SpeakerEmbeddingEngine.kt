package com.jarvis.ai.voice

import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor as SherpaSpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.File
import kotlin.math.sqrt

/**
 * Extracts normalized speaker embeddings from 16 kHz mono float audio.
 * Audio capture and speaker matching are handled by separate components.
 */
class SpeakerEmbeddingEngine(modelFile: File) : AutoCloseable {

    private val extractor: SherpaSpeakerEmbeddingExtractor
    private var closed = false

    init {
        require(modelFile.isFile && modelFile.length() > 0L) {
            "Verified speaker model file is missing"
        }

        val config = SpeakerEmbeddingExtractorConfig(
            modelFile.absolutePath,
            1,
            false,
            "cpu"
        )
        extractor = SherpaSpeakerEmbeddingExtractor(null, config)

        require(extractor.dim() in 1..4096) {
            "Invalid speaker embedding model dimension"
        }
    }

    @Synchronized
    fun extract(samples: FloatArray): FloatArray {
        check(!closed) { "Speaker embedding engine is closed" }
        require(samples.size >= MIN_AUDIO_SAMPLES) {
            "Speaker audio must contain at least two seconds"
        }
        require(samples.all { it.isFinite() && it in -1.0f..1.0f }) {
            "Invalid speaker audio samples"
        }

        val stream: OnlineStream = extractor.createStream()

        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            stream.inputFinished()

            check(extractor.isReady(stream)) {
                "Speaker model could not process this audio sample"
            }

            val embedding = extractor.compute(stream)
            check(embedding.size == extractor.dim()) {
                "Unexpected speaker embedding dimension"
            }
            check(embedding.isNotEmpty() && embedding.all { it.isFinite() }) {
                "Speaker model returned an invalid embedding"
            }

            var squaredNorm = 0.0
            for (value in embedding) {
                squaredNorm += value.toDouble() * value.toDouble()
            }

            val norm = sqrt(squaredNorm)
            check(norm.isFinite() && norm > MIN_NORM) {
                "Speaker embedding has insufficient signal"
            }

            return FloatArray(embedding.size) { index ->
                (embedding[index] / norm).toFloat()
            }
        } finally {
            stream.release()
        }
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            extractor.release()
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val MIN_AUDIO_SAMPLES = SAMPLE_RATE * 2
        private const val MIN_NORM = 1.0e-12
    }
}
