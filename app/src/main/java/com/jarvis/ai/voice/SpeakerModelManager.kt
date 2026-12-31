package com.jarvis.ai.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class SpeakerModelManager(context: Context) {
    private val appContext = context.applicationContext
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .build()

    private val modelFile = File(appContext.filesDir, MODEL_FILE)
    private val temporaryFile = File(appContext.filesDir, "$MODEL_FILE.download")

    suspend fun ensureModel(
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        if (modelFile.isFile && verifyChecksum(modelFile)) {
            return@withContext modelFile
        }

        if (modelFile.exists() && !modelFile.delete()) {
            error("Cannot remove invalid speaker model")
        }
        if (temporaryFile.exists() && !temporaryFile.delete()) {
            error("Cannot remove incomplete speaker model")
        }

        try {
            val request = Request.Builder()
                .url(MODEL_URL)
                .header("User-Agent", "JARVIS-AI-Android")
                .build()

            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) {
                    "Speaker model download failed: HTTP ${response.code}"
                }

                val body = response.body ?: error("Speaker model response is empty")
                val total = body.contentLength()
                check(total == -1L || total in 1..MAX_MODEL_BYTES) {
                    "Invalid speaker model download size"
                }

                body.byteStream().use { input ->
                    temporaryFile.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L

                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break

                            downloaded += count
                            check(downloaded <= MAX_MODEL_BYTES) {
                                "Speaker model exceeds allowed size"
                            }

                            output.write(buffer, 0, count)
                            onProgress(downloaded, total)
                        }

                        output.flush()
                        check(downloaded > 0L && (total == -1L || downloaded == total)) {
                            "Speaker model download was incomplete"
                        }
                    }
                }
            }

            check(verifyChecksum(temporaryFile)) {
                "Speaker model SHA-256 verification failed"
            }

            check(temporaryFile.renameTo(modelFile)) {
                "Could not install verified speaker model"
            }

        } catch (error: Exception) {
            temporaryFile.delete()
            throw error
        }
        modelFile
    }

    private fun verifyChecksum(file: File): Boolean {
        if (!file.isFile || file.length() !in 1..MAX_MODEL_BYTES) return false

        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }

        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(MODEL_SHA256, ignoreCase = true)
    }

    companion object {
        private const val MODEL_FILE =
            "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"

        private const val MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"

        private const val MODEL_SHA256 =
            "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b"

        private const val MAX_MODEL_BYTES = 100L * 1024L * 1024L
    }
}
