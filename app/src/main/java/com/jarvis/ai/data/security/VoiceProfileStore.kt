package com.jarvis.ai.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Strict encrypted storage for speaker embeddings.
 * Never falls back to plaintext storage.
 */
class VoiceProfileStore(context: Context) {
    private val appContext = context.applicationContext
    private val profileFile = appContext.getFileStreamPath(FILE_NAME)
    private val tempFile = appContext.getFileStreamPath("$FILE_NAME.tmp")

    fun hasProfile(): Boolean = profileFile.isFile && profileFile.length() > 0L

    @Synchronized
    fun saveEmbeddings(embeddings: List<FloatArray>) {
        require(embeddings.isNotEmpty() && embeddings.size <= MAX_SAMPLES) {
            "Invalid speaker sample count"
        }

        val dimension = embeddings.first().size
        require(dimension in 1..MAX_DIMENSION) { "Invalid embedding dimension" }
        require(embeddings.all { it.size == dimension && it.all(Float::isFinite) }) {
            "Inconsistent or invalid speaker embeddings"
        }

        val plainBytes = ByteArrayOutputStream().use { buffer ->
            DataOutputStream(buffer).use { out ->
                out.writeInt(FORMAT_VERSION)
                out.writeInt(embeddings.size)
                out.writeInt(dimension)
                embeddings.forEach { vector ->
                    vector.forEach(out::writeFloat)
                }
            }
            buffer.toByteArray()
        }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(plainBytes)
        val iv = cipher.iv

        require(iv.size == GCM_IV_LENGTH) { "Unexpected encryption IV length" }

        val payload = byteArrayOf(iv.size.toByte()) + iv + encrypted
        tempFile.outputStream().use { it.write(payload) }

        try {
            Files.move(
                tempFile.toPath(),
                profileFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (error: Exception) {
            tempFile.delete()
            throw error
        }
    }

    @Synchronized
    fun loadEmbeddings(): List<FloatArray> {
        check(hasProfile()) { "No enrolled voice profile exists" }

        val payload = profileFile.readBytes()
        require(payload.size > GCM_IV_LENGTH + 1) { "Voice profile is damaged" }

        val ivLength = payload[0].toInt() and 0xff
        require(ivLength == GCM_IV_LENGTH && payload.size > 1 + ivLength) {
            "Invalid voice profile format"
        }

        val iv = payload.copyOfRange(1, 1 + ivLength)
        val encrypted = payload.copyOfRange(1 + ivLength, payload.size)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getExistingKey(),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        val plainBytes = cipher.doFinal(encrypted)

        return DataInputStream(ByteArrayInputStream(plainBytes)).use { input ->
            val version = input.readInt()
            require(version == FORMAT_VERSION) { "Unsupported voice profile version" }

            val count = input.readInt()
            val dimension = input.readInt()
            require(count in 1..MAX_SAMPLES) { "Invalid voice profile sample count" }
            require(dimension in 1..MAX_DIMENSION) { "Invalid voice profile dimension" }

            val result = List(count) {
                FloatArray(dimension) {
                    input.readFloat().also { value ->
                        require(value.isFinite()) { "Invalid embedding value" }
                    }
                }
            }
            require(input.available() == 0) { "Unexpected voice profile data" }
            result
        }
    }

    @Synchronized
    fun deleteProfile() {
        if (tempFile.exists()) check(tempFile.delete()) { "Could not remove temporary profile" }
        if (profileFile.exists()) check(profileFile.delete()) { "Could not remove voice profile" }

        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) {
            keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) {
            return (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)
                ?: error("Voice profile encryption key is unavailable")
        }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun getExistingKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)
            ?: error("Voice profile key is missing; authentication is unavailable")
    }

    companion object {
        private const val FILE_NAME = "jarvis_voice_profile.enc"
        private const val KEY_ALIAS = "jarvis_voice_profile_aes_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val FORMAT_VERSION = 1
        private const val MAX_SAMPLES = 16
        private const val MAX_DIMENSION = 4096
    }
}
