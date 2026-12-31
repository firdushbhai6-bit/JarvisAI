package com.jarvis.ai.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.jarvis.ai.data.security.SecureConfigStore
import com.jarvis.ai.voice.SpeakerIdentityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

data class VoiceInfoItem(
    val name: String,
    val locale: String,
    val quality: Int
)

class JarvisVoiceEngine(
    private val context: Context,
    private val configStore: SecureConfigStore,
    private val scope: CoroutineScope,
    private val speakerIdentityManager: SpeakerIdentityManager
) : TextToSpeech.OnInitListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bargeInDetector = BargeInDetector(scope)

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var forceStandardRecognizer = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isBackgroundLoopActive = MutableStateFlow(false)
    val isBackgroundLoopActive: StateFlow<Boolean> = _isBackgroundLoopActive.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<VoiceInfoItem>>(emptyList())
    val availableVoices: StateFlow<List<VoiceInfoItem>> = _availableVoices.asStateFlow()

    private var currentUtteranceId: String? = null
    private var lastCommandText: String = ""
    private var lastCommandTimeMs: Long = 0L

    @Volatile
    private var isAppInForeground: Boolean = true
    @Volatile
    private var activeConversationUntilMs: Long = 0L
    @Volatile
    private var identitySessionUntilMs: Long = 0L
    @Volatile
    private var identityVerificationInProgress = false
    @Volatile
    private var identityVerificationGeneration = 0L
    private var identityVerificationJob: Job? = null
    @Volatile
    private var identityEnrollmentInProgress = false
    @Volatile
    private var awaitingBrainTurn = false
    private var pendingIdentityTts: CompletableDeferred<Unit>? = null
    private var pendingIdentityTtsId: String? = null

    private val restartRunnable = Runnable {
        if (!identityVerificationInProgress && !identityEnrollmentInProgress && !awaitingBrainTurn && shouldContinueListening() && !_isSpeaking.value && !_isListening.value) {
            startListening()
        }
    }

    var onUserSpeechResult: ((String) -> Unit)? = null
    var onEmergencyStop: (() -> Unit)? = null
    var onBargeInInterrupt: (() -> Unit)? = null
    var onVoiceError: ((String) -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    fun setAppInForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
    }

    fun setBackgroundLoop(enabled: Boolean) {
        _isBackgroundLoopActive.value = enabled
        mainHandler.removeCallbacks(restartRunnable)
        if (enabled) {
            if (!identityEnrollmentInProgress && !identityVerificationInProgress && !awaitingBrainTurn && hasMicPermission() && !_isSpeaking.value && !_isListening.value) {
                startListening()
            }
        } else {
            stopListening()
        }
    }

    fun holdListeningForBrainTurn() {
        awaitingBrainTurn = true
        mainHandler.removeCallbacks(restartRunnable)
        stopListening()
    }

    fun resumeListeningAfterTurn() {
        awaitingBrainTurn = false
        activeConversationUntilMs = System.currentTimeMillis() + CONVERSATION_WINDOW_MS
        if (shouldContinueListening()) {
            scheduleRestart(250L)
        }
    }

    private fun shouldContinueListening(): Boolean {
        return (_isBackgroundLoopActive.value || configStore.continuousListening) && hasMicPermission()
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            applyTtsSettings()
            loadAvailableVoices()
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    if (utteranceId != currentUtteranceId) return
                    _isSpeaking.value = true
                    if (!identityVerificationInProgress && configStore.bargeInEnabled && hasMicPermission()) {
                        bargeInDetector.start {
                            handleBargeIn()
                        }
                    }
                }

                override fun onDone(utteranceId: String?) {
                    if (utteranceId != currentUtteranceId) return
                    bargeInDetector.stop()
                    _isSpeaking.value = false
                    if (pendingIdentityTtsId == utteranceId) {
                        pendingIdentityTts?.complete(Unit)
                        pendingIdentityTts = null
                        pendingIdentityTtsId = null
                    }
                    if (!identityVerificationInProgress) {
                        activeConversationUntilMs = System.currentTimeMillis() + CONVERSATION_WINDOW_MS
                    }
                    awaitingBrainTurn = false
                    if (!identityVerificationInProgress && !identityEnrollmentInProgress && shouldContinueListening()) {
                        scheduleRestart(240L)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (utteranceId != currentUtteranceId) return
                    bargeInDetector.stop()
                    _isSpeaking.value = false
                    if (pendingIdentityTtsId == utteranceId) {
                        pendingIdentityTts?.completeExceptionally(
                            IllegalStateException("Voice prompt playback failed")
                        )
                        pendingIdentityTts = null
                        pendingIdentityTtsId = null
                    }
                    awaitingBrainTurn = false
                    if (!identityVerificationInProgress && !identityEnrollmentInProgress && shouldContinueListening()) {
                        scheduleRestart(400L)
                    }
                }
            })
        }
    }

    fun applyTtsSettings() {
        val engine = tts ?: return
        if (!ttsReady) return
        val langTag = when (configStore.preferredLanguage) {
            "hi-IN" -> Locale("hi", "IN")
            "en-IN" -> Locale("en", "IN")
            else -> Locale("en", "IN")
        }
        engine.language = langTag
        engine.setSpeechRate(configStore.speechSpeed)
        engine.setPitch(configStore.speechPitch)

        val savedVoice = configStore.selectedVoiceName
        if (savedVoice.isNotBlank()) {
            val match = engine.voices?.firstOrNull { it.name == savedVoice }
            if (match != null) {
                engine.voice = match
            }
        }
    }

    private fun loadAvailableVoices() {
        val voices = tts?.voices ?: return
        _availableVoices.value = voices
            .filter { !it.isNetworkConnectionRequired && (it.locale.language == "en" || it.locale.language == "hi") }
            .sortedByDescending { it.quality }
            .map { VoiceInfoItem(it.name, it.locale.toLanguageTag(), it.quality) }
            .distinctBy { it.name }
    }

    fun speak(text: String) {
        val clean = text
            .replace(Regex("[*#`_]"), "")
            .trim()
        if (clean.isBlank()) {
            awaitingBrainTurn = false
            if (shouldContinueListening()) scheduleRestart(200L)
            return
        }

        mainHandler.post {
            mainHandler.removeCallbacks(restartRunnable)
            stopListening()
            if (!ttsReady) {
                awaitingBrainTurn = false
                if (shouldContinueListening()) scheduleRestart(300L)
                return@post
            }
            applyTtsSettings()
            val uttId = UUID.randomUUID().toString()
            currentUtteranceId = uttId
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uttId)
        }
    }

    private suspend fun speakIdentityPromptAndWait(prompt: String) {
        check(ttsReady) { "Text-to-speech is not ready; identity verification cannot continue." }
        check(prompt.isNotBlank()) { "Identity prompt cannot be blank." }

        val completion = CompletableDeferred<Unit>(currentCoroutineContext()[Job])
        val utteranceId = "identity-${UUID.randomUUID()}"

        mainHandler.post {
            if (!completion.isActive) return@post
            mainHandler.removeCallbacks(restartRunnable)
            bargeInDetector.stop()
            runCatching { speechRecognizer?.stopListening() }
            destroyRecognizer()
            _isListening.value = false

            pendingIdentityTts = completion
            pendingIdentityTtsId = utteranceId
            currentUtteranceId = utteranceId

            val result = tts?.speak(
                prompt,
                TextToSpeech.QUEUE_FLUSH,
                null,
                utteranceId
            ) ?: TextToSpeech.ERROR

            if (result == TextToSpeech.ERROR) {
                completion.completeExceptionally(
                    IllegalStateException("Identity prompt could not be spoken.")
                )
            }
        }

        try {
            withTimeout(30_000L) {
                completion.await()
            }
        } finally {
            mainHandler.post {
                if (pendingIdentityTtsId == utteranceId) {
                    pendingIdentityTts = null
                    pendingIdentityTtsId = null
                }
                if (currentUtteranceId == utteranceId) {
                    currentUtteranceId = null
                    bargeInDetector.stop()
                    runCatching { tts?.stop() }
                    _isSpeaking.value = false
                }
            }
        }
    }

    fun stopSpeaking() {
        awaitingBrainTurn = false
        bargeInDetector.stop()
        currentUtteranceId = null
        _isSpeaking.value = false
        mainHandler.post {
            tts?.stop()
        }
    }

    private fun handleBargeIn() {
        if (identityVerificationInProgress || identityEnrollmentInProgress) return
        mainHandler.post {
            if (identityVerificationInProgress || identityEnrollmentInProgress) return@post
            stopSpeaking()
            activeConversationUntilMs = System.currentTimeMillis() + CONVERSATION_WINDOW_MS
            onBargeInInterrupt?.invoke()
            mainHandler.postDelayed({
                startListening()
            }, 90)
        }
    }

    fun startListening() {
        if (identityVerificationInProgress || identityEnrollmentInProgress || awaitingBrainTurn) return
        if (!hasMicPermission()) {
            _isBackgroundLoopActive.value = false
            onVoiceError?.invoke("Microphone permission is required for voice commands.")
            return
        }
        mainHandler.post {
            if (identityVerificationInProgress || identityEnrollmentInProgress || awaitingBrainTurn) return@post
            mainHandler.removeCallbacks(restartRunnable)
            if (_isSpeaking.value) {
                stopSpeaking()
            }
            if (_isListening.value) return@post

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onVoiceError?.invoke("Speech recognition service is unavailable on this device.")
                return@post
            }

            destroyRecognizer()
            val preferOnDevice = !forceStandardRecognizer &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

            val recognizer = try {
                if (preferOnDevice) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                }
            } catch (e: RuntimeException) {
                forceStandardRecognizer = true
                try {
                    SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                } catch (fallbackError: RuntimeException) {
                    onVoiceError?.invoke("Speech recognizer could not start: ${fallbackError.message ?: "unknown error"}")
                    return@post
                }
            }
            speechRecognizer = recognizer

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _isListening.value = true
                    _partialTranscript.value = ""
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _isListening.value = false
                }

                override fun onError(error: Int) {
                    _isListening.value = false
                    _partialTranscript.value = ""
                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            _isBackgroundLoopActive.value = false
                            onVoiceError?.invoke("Microphone permission denied.")
                        }
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            if (shouldContinueListening() && !_isSpeaking.value) {
                                scheduleRestart(350L)
                            }
                        }
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                        SpeechRecognizer.ERROR_AUDIO,
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                        SpeechRecognizer.ERROR_SERVER -> {
                            if (shouldContinueListening() && !_isSpeaking.value) {
                                scheduleRestart(1100L)
                            }
                        }
                        SpeechRecognizer.ERROR_CLIENT -> {
                            // Intentional stop/cancel
                        }
                        else -> {
                            if (shouldContinueListening() && !_isSpeaking.value) {
                                scheduleRestart(1200L)
                            } else {
                                onVoiceError?.invoke("Speech recognizer error ($error)")
                            }
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    _isListening.value = false
                    _partialTranscript.value = ""
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isNotBlank()) {
                        processRecognizedText(spoken)
                    } else if (shouldContinueListening()) {
                        scheduleRestart(300L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotBlank()) {
                        _partialTranscript.value = partial
                        if (isEmergencyStopPhrase(partial)) {
                            stopSpeaking()
                            stopListening()
                            cancelIdentityVerification()
                            onEmergencyStop?.invoke()
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val localeTag = when (configStore.preferredLanguage) {
                "hi-IN" -> "hi-IN"
                "en-IN" -> "en-IN"
                else -> "en-IN" // en-IN supports English + Hinglish + Hindi words naturally
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            try {
                recognizer.startListening(intent)
            } catch (e: RuntimeException) {
                _isListening.value = false
                _partialTranscript.value = ""
                if (preferOnDevice) {
                    forceStandardRecognizer = true
                }
                destroyRecognizer()
                if (shouldContinueListening() && !_isSpeaking.value) {
                    scheduleRestart(500L)
                } else {
                    onVoiceError?.invoke("Speech recognition failed to start: ${e.message ?: "unknown error"}")
                }
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            mainHandler.removeCallbacks(restartRunnable)
            _isListening.value = false
            _partialTranscript.value = ""
            runCatching { speechRecognizer?.stopListening() }
            destroyRecognizer()
        }
    }

    private fun destroyRecognizer() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun processRecognizedText(spoken: String) {
        val now = System.currentTimeMillis()
        // Prevent duplicate command firing within 1.5s
        if (spoken.equals(lastCommandText, ignoreCase = true) && (now - lastCommandTimeMs) < 1500) {
            if (shouldContinueListening()) scheduleRestart(300L)
            return
        }
        lastCommandText = spoken
        lastCommandTimeMs = now

        if (isEmergencyStopPhrase(spoken)) {
            stopSpeaking()
            stopListening()
            _isBackgroundLoopActive.value = false
            cancelIdentityVerification()
            onEmergencyStop?.invoke()
            return
        }

        val inBackgroundStandby = !isAppInForeground &&
            configStore.wakeWordStandbyInBackground &&
            now > activeConversationUntilMs

        if (inBackgroundStandby && !containsWakeWord(spoken)) {
            // Ignore ambient speech in background until "Hey Jarvis" / "Jarvis" is spoken
            if (shouldContinueListening()) {
                scheduleRestart(300L)
            }
            return
        }

        activeConversationUntilMs = now + CONVERSATION_WINDOW_MS
        val cleaned = stripWakeWord(spoken)
        if (configStore.wakeWordEnabled && isWakeWordOnly(spoken)) {
            speak("Yes sir, I am listening.")
            return
        }

        val command = cleaned.ifBlank { spoken }

        if (System.currentTimeMillis() < identitySessionUntilMs) {
            identitySessionUntilMs =
                System.currentTimeMillis() + CONVERSATION_WINDOW_MS
            val callback = onUserSpeechResult
            if (callback != null) {
                awaitingBrainTurn = true
                callback(command)
            }
            return
        }

        if (identityVerificationInProgress) return

        identityVerificationInProgress = true
        identitySessionUntilMs = 0L
        stopListening()
        stopSpeaking()

        val verificationGeneration = identityVerificationGeneration + 1L
        identityVerificationGeneration = verificationGeneration

        identityVerificationJob = scope.launch {
            try {
                val result = speakerIdentityManager.authenticate { prompt ->
                    speakIdentityPromptAndWait(prompt)
                }

                currentCoroutineContext().ensureActive()
                if (verificationGeneration != identityVerificationGeneration ||
                    !identityVerificationInProgress
                ) return@launch

                if (!result.accepted) {
                    throw SecurityException(
                        "Voice verification rejected (similarity: ${"%.2f".format(Locale.US, result.similarity)})."
                    )
                }

                currentCoroutineContext().ensureActive()
                if (verificationGeneration != identityVerificationGeneration) {
                    return@launch
                }

                identitySessionUntilMs =
                    System.currentTimeMillis() + CONVERSATION_WINDOW_MS

                val callback = onUserSpeechResult
                if (callback != null) {
                    awaitingBrainTurn = true
                    callback(command)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (verificationGeneration == identityVerificationGeneration) {
                    identitySessionUntilMs = 0L
                    onVoiceError?.invoke(
                        "Voice verification failed: ${e.message ?: "identity not confirmed"}"
                    )
                }
            } finally {
                if (verificationGeneration == identityVerificationGeneration) {
                    identityVerificationInProgress = false
                    identityVerificationJob = null
                    if (!identityEnrollmentInProgress && !awaitingBrainTurn && shouldContinueListening()) {
                        scheduleRestart(500L)
                    }
                }
            }
        }
    }

    private fun cancelIdentityVerification() {
        identityVerificationGeneration += 1L
        identityVerificationJob?.cancel()
        identityVerificationJob = null
        identityVerificationInProgress = false
        identitySessionUntilMs = 0L
        awaitingBrainTurn = false
        mainHandler.removeCallbacks(restartRunnable)
    }

    fun resetIdentitySession() {
        identitySessionUntilMs = 0L
    }

    fun beginVoiceEnrollment() {
        cancelIdentityVerification()
        identitySessionUntilMs = 0L
        identityEnrollmentInProgress = true
        mainHandler.removeCallbacks(restartRunnable)
        bargeInDetector.stop()
        stopListening()
        stopSpeaking()
    }

    fun endVoiceEnrollment() {
        identityEnrollmentInProgress = false
        if (shouldContinueListening()) {
            scheduleRestart(500L)
        }
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun shutdown() {
        _isBackgroundLoopActive.value = false
        cancelIdentityVerification()
        identityEnrollmentInProgress = false
        mainHandler.removeCallbacks(restartRunnable)
        bargeInDetector.stop()
        stopListening()
        mainHandler.post {
            tts?.stop()
            tts?.shutdown()
            tts = null
        }
    }

    companion object {
        const val CONVERSATION_WINDOW_MS = 30_000L

        fun isEmergencyStopPhrase(text: String): Boolean {
            val lower = text.lowercase(Locale.ROOT).trim().trimEnd('.', '!', '?')
            return lower == "jarvis stop" ||
                lower == "hey jarvis stop" ||
                lower == "stop jarvis" ||
                lower == "jarvis ruk jao"
        }

        fun containsWakeWord(text: String): Boolean {
            val lower = text.lowercase(Locale.ROOT)
            return Regex("\\b(hey\\s+jarvis|ok\\s+jarvis|hi\\s+jarvis|jarvis)\\b").containsMatchIn(lower)
        }

        fun isWakeWordOnly(text: String): Boolean {
            val lower = text.lowercase(Locale.ROOT).trim().trimEnd('.', '!', '?')
            return lower == "hey jarvis" || lower == "jarvis" || lower == "ok jarvis" || lower == "hi jarvis"
        }

        fun stripWakeWord(text: String): String {
            return text.replace(Regex("^(hey|ok|hi)\\s+jarvis[,:\\s]*", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^jarvis[,:\\s]*", RegexOption.IGNORE_CASE), "")
                .trim()
        }
    }
}
