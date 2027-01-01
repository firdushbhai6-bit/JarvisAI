package com.jarvis.ai.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.content.ContextCompat
import com.jarvis.ai.data.security.SecureConfigStore
import com.jarvis.ai.persona.MayaVoiceCandidate
import com.jarvis.ai.persona.MayaVoiceSelector
import com.jarvis.ai.persona.PersonaId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withTimeoutOrNull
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
    /**
     * Active persona provider. JARVIS behaviour is the default and is
     * byte-for-byte the original path; MAYA only alters which voice is
     * selected when she speaks (see speakAsPersona).
     */
    private val personaProvider: () -> PersonaId = { PersonaId.JARVIS }
) : TextToSpeech.OnInitListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bargeInDetector = BargeInDetector(scope)

    /**
     * Completion signal for the currently awaited utterance (persona
     * handoff). Completed by the TTS onDone/onError callbacks, by
     * stopSpeaking(), or by the caller's timeout -- whichever comes first.
     * Additive only: normal speaks never touch it.
     */
    @Volatile
    private var pendingSpeechCompletion: CompletableDeferred<Unit>? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var forceStandardRecognizer = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    /** True only after TTS onInit(SUCCESS); drives honest Settings status. */
    private val _isTtsReady = MutableStateFlow(false)
    val isTtsReady: StateFlow<Boolean> = _isTtsReady.asStateFlow()

    private val _isBackgroundLoopActive = MutableStateFlow(false)
    val isBackgroundLoopActive: StateFlow<Boolean> = _isBackgroundLoopActive.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    /**
     * User-facing "mic pipeline armed" state, DISTINCT from the platform
     * recognizer session: SpeechRecognizer is one-shot, so sessions rotate
     * under the hood (silence timeout -> next session) while this stays
     * true. HUD/avatar state derives from it, so silence never reads as
     * "mic off". An explicit Stop latches it false until Start re-arms.
     */
    @Volatile private var listeningWantedFlag = false
    @Volatile private var userStoppedListening = false
    private val _isListeningWanted = MutableStateFlow(false)
    val isListeningWanted: StateFlow<Boolean> = _isListeningWanted.asStateFlow()

    /** True between platform VAD onBeginningOfSpeech and its end signals. */
    private val _isUserSpeaking = MutableStateFlow(false)
    val isUserSpeaking: StateFlow<Boolean> = _isUserSpeaking.asStateFlow()

    // Capture-session diagnostics: prove at most one active session.
    private val sessionGuard = CaptureSessionGuard()
    private val _activeCaptureSession = MutableStateFlow(0)
    val activeCaptureSession: StateFlow<Int> = _activeCaptureSession.asStateFlow()
    private val _captureSessionsStarted = MutableStateFlow(0L)
    val captureSessionsStarted: StateFlow<Long> = _captureSessionsStarted.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<VoiceInfoItem>>(emptyList())
    val availableVoices: StateFlow<List<VoiceInfoItem>> = _availableVoices.asStateFlow()

    /** All installed en/hi voices for the MAYA picker (including network voices, flagged as such). */
    private val _mayaVoices = MutableStateFlow<List<MayaVoiceCandidate>>(emptyList())
    val mayaVoices: StateFlow<List<MayaVoiceCandidate>> = _mayaVoices.asStateFlow()

    /** Visible warning when MAYA has no usable installed voice; never silently falls back to JARVIS. */
    private val _mayaVoiceWarning = MutableStateFlow<String?>(null)
    val mayaVoiceWarning: StateFlow<String?> = _mayaVoiceWarning.asStateFlow()

    /** Invoked (main thread) when a MAYA reply could not be voiced. */
    var onMayaVoiceUnavailable: ((String) -> Unit)? = null

    private var currentUtteranceId: String? = null
    private var lastCommandText: String = ""
    private var lastCommandTimeMs: Long = 0L

    @Volatile
    private var isAppInForeground: Boolean = true
    @Volatile
    private var activeConversationUntilMs: Long = 0L

    @Volatile
    private var lastIntentionalStopMs: Long = 0L

    private val restartRunnable = Runnable {
        // Permission revoked while armed: stop honestly (latched) instead
        // of silently spinning or claiming to still listen.
        if ((listeningWantedFlag || _isBackgroundLoopActive.value) && !hasMicPermission()) {
            disarmForPermissionLoss()
            return@Runnable
        }
        if (shouldContinueListening() && !_isSpeaking.value && !_isListening.value) {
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
        if (enabled) {
            userStoppedListening = false
            setListeningWanted(true)
        } else {
            latchUserStop()
        }
        mainHandler.removeCallbacks(restartRunnable)
        if (enabled) {
            if (hasMicPermission() && !_isSpeaking.value && !_isListening.value) {
                startListening()
            }
        } else {
            stopListening()
        }
    }

    fun resumeListeningAfterTurn() {
        activeConversationUntilMs = System.currentTimeMillis() + CONVERSATION_WINDOW_MS
        if (shouldContinueListening()) {
            scheduleRestart(250L)
        }
    }

    private fun setListeningWanted(wanted: Boolean) {
        listeningWantedFlag = wanted
        _isListeningWanted.value = wanted
    }

    /** Explicit user stop: latch off until an explicit start re-arms. */
    private fun latchUserStop() {
        userStoppedListening = true
        setListeningWanted(false)
    }

    /** Permission gone/revoked: disarm latched, loop off, honest error. */
    private fun disarmForPermissionLoss() {
        latchUserStop()
        _isBackgroundLoopActive.value = false
        onVoiceError?.invoke(
            "Microphone permission is not available — listening stopped. " +
                "Grant mic permission, then press Start AI to resume."
        )
    }

    private fun shouldContinueListening(): Boolean {
        // The user-stop latch wins over every restart trigger (silence
        // timeouts, TTS completion callbacks, barge-in): after an explicit
        // Stop nothing may resurrect the mic until Start is pressed again.
        if (userStoppedListening) return false
        return (listeningWantedFlag || _isBackgroundLoopActive.value ||
            configStore.continuousListening) && hasMicPermission()
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            _isTtsReady.value = true
            applyTtsSettings()
            loadAvailableVoices()
            loadMayaVoices()
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    if (utteranceId != currentUtteranceId) return
                    _isSpeaking.value = true
                    if (configStore.bargeInEnabled && hasMicPermission()) {
                        bargeInDetector.start {
                            handleBargeIn()
                        }
                    }
                }

                override fun onDone(utteranceId: String?) {
                    if (utteranceId != currentUtteranceId) return
                    pendingSpeechCompletion?.complete(Unit)
                    bargeInDetector.stop()
                    _isSpeaking.value = false
                    activeConversationUntilMs = System.currentTimeMillis() + CONVERSATION_WINDOW_MS
                    if (shouldContinueListening()) {
                        scheduleRestart(240L)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    pendingSpeechCompletion?.complete(Unit)
                    bargeInDetector.stop()
                    _isSpeaking.value = false
                    if (shouldContinueListening()) {
                        scheduleRestart(400L)
                    }
                }
            })
        } else {
            // Was silent before: TTS stayed dead with no visible reason.
            _isTtsReady.value = false
            onVoiceError?.invoke(
                "Text-to-speech engine failed to initialize. " +
                    "Please check Android TTS / voice data in system Settings."
            )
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

    /** Refreshes the MAYA voice catalogue (e.g. after installing a voice pack). */
    fun refreshMayaVoices() {
        loadMayaVoices()
    }

    private fun loadMayaVoices() {
        val voices = tts?.voices ?: return
        _mayaVoices.value = voices
            .filter { it.locale.language == "en" || it.locale.language == "hi" }
            .map { voice ->
                MayaVoiceCandidate(
                    name = voice.name,
                    languageTag = voice.locale.toLanguageTag(),
                    requiresNetwork = voice.isNetworkConnectionRequired,
                    isNetworkConnectionRequired = voice.isNetworkConnectionRequired,
                    qualityRank = voice.quality,
                    latencyRank = voice.latency,
                    nameHint = MayaVoiceSelector.nameGenderHint(voice.name)
                )
            }
            .distinctBy { it.name }
            .sortedWith(
                compareByDescending<MayaVoiceCandidate> { it.qualityRank }
                    .thenBy { it.latencyRank }
                    .thenBy { it.name }
            )
    }

    /**
     * MAYA-only TTS setup (additive; JARVIS keeps applyTtsSettings()).
     * Selects MAYA's own saved voice for [language] ("en"/"hi") at her own
     * rate/pitch. Pitch is never used to imply femaleness — MAYA's identity
     * comes from the installed female voice the user auditioned and picked.
     * Returns false (and does NOT touch JARVIS settings) when no usable
     * MAYA voice is installed for the language.
     */
    fun applyMayaTtsSettings(language: String): Boolean {
        val engine = tts ?: return false
        if (!ttsReady) return false
        // Voice lists can be empty at onInit on some engines (async load);
        // reload lazily so MAYA does not stay unavailable forever.
        if (_mayaVoices.value.isEmpty()) loadMayaVoices()
        val installed = _mayaVoices.value
        val saved = if (language == "hi") {
            configStore.mayaSelectedVoiceNameHi
        } else {
            configStore.mayaSelectedVoiceNameEn
        }
        val resolved = MayaVoiceSelector.resolveVoice(
            installed, language, saved.ifBlank { null },
            excludeVoiceName = configStore.selectedVoiceName
        )
        if (resolved == null) {
            val warning = "MAYA voice unavailable: no installed ${language.uppercase()} female voice was found. " +
                "Open Settings → MAYA Voice, install an English/Hindi voice pack, then pick and audition one. " +
                "MAYA will reply in text until a voice is available."
            _mayaVoiceWarning.value = warning
            return false
        }
        // Resolve the exact Android Voice BEFORE mutating any engine setting.
        // If it has vanished since the catalogue was loaded, report MAYA voice
        // as unavailable instead of speaking with whatever (possibly JARVIS's)
        // voice the engine currently holds. There is no silent fallback.
        val match = engine.voices?.firstOrNull { it.name == resolved.name }
        if (match == null) {
            val warning = "MAYA voice unavailable: the selected voice (${resolved.name}) is no longer installed. " +
                "Open Settings → MAYA Voice and pick another voice. MAYA will reply in text until a voice is available."
            _mayaVoiceWarning.value = warning
            return false
        }
        _mayaVoiceWarning.value = null
        engine.language = if (language == "hi") Locale("hi", "IN") else Locale("en", "IN")
        engine.setSpeechRate(configStore.mayaSpeechSpeed)
        engine.setPitch(configStore.mayaSpeechPitch)
        engine.voice = match
        return true
    }

    /**
     * Speaks [text] in the voice of [persona].
     * JARVIS → the original speak()/applyTtsSettings() path, untouched.
     * MAYA → her own voice settings; if unavailable, NO audio is produced
     * (never JARVIS's male voice) and onMayaVoiceUnavailable fires so the
     * UI can show a visible warning while the reply remains on screen.
     */
    fun speakAsPersona(text: String, persona: PersonaId) {
        when (persona) {
            PersonaId.JARVIS -> speak(text)
            PersonaId.MAYA -> speakMaya(text)
        }
    }

    /**
     * Speaks [text] in [persona]'s voice and suspends until the utterance
     * actually finishes (TTS onDone/onError), speech is stopped/interrupted,
     * or a generous timeout elapses -- whichever comes first. Used by the
     * persona handoff so the outgoing persona always completes its line
     * before the active persona flips. Synthesis/TTS settings are exactly
     * the existing speak()/speakMaya() paths; nothing about either voice
     * changes. If speech cannot start at all (TTS not ready, MAYA voice
     * unavailable), no callback fires and the timeout fallback returns.
     */
    suspend fun speakAsPersonaAndWait(text: String, persona: PersonaId) {
        val completion = CompletableDeferred<Unit>()
        pendingSpeechCompletion = completion
        try {
            speakAsPersona(text, persona)
            withTimeoutOrNull(speechTimeoutMs(text)) { completion.await() }
        } finally {
            if (pendingSpeechCompletion === completion) {
                pendingSpeechCompletion = null
            }
        }
    }

    /** Rough upper bound for one utterance at normal TTS rates, with margin. */
    private fun speechTimeoutMs(text: String): Long =
        (3500L + text.length * 110L).coerceIn(3500L, 12_000L)

    private fun speakMaya(text: String) {
        val clean = text.replace(Regex("[*#`_]"), "").trim()
        if (clean.isBlank()) {
            if (shouldContinueListening()) scheduleRestart(200L)
            return
        }
        mainHandler.post {
            mainHandler.removeCallbacks(restartRunnable)
            stopRecognizerSession()
            if (!ttsReady) {
                if (shouldContinueListening()) scheduleRestart(300L)
                return@post
            }
            val language = MayaVoiceSelector.replyLanguage(clean)
            if (!applyMayaTtsSettings(language)) {
                val warning = _mayaVoiceWarning.value ?: "MAYA voice unavailable."
                onMayaVoiceUnavailable?.invoke(warning)
                if (shouldContinueListening()) scheduleRestart(300L)
                return@post
            }
            val uttId = UUID.randomUUID().toString()
            currentUtteranceId = uttId
            val speakResult = tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uttId) ?: TextToSpeech.ERROR
            if (speakResult == TextToSpeech.ERROR) {
                currentUtteranceId = null
                _isSpeaking.value = false
                onVoiceError?.invoke("MAYA speech synthesis failed. Check her selected voice in Settings → MAYA Voice.")
                if (shouldContinueListening()) scheduleRestart(400L)
            }
        }
    }

    /**
     * Auditions one specific MAYA voice in Settings. Speaks [sample] using
     * exactly [voiceName] at MAYA's rate/pitch without changing JARVIS's
     * saved voice (the next JARVIS speak re-applies applyTtsSettings()).
     */
    fun speakMayaPreview(voiceName: String, sample: String) {
        val engine = tts ?: return
        if (!ttsReady) return
        val match = engine.voices?.firstOrNull { it.name == voiceName } ?: return
        mainHandler.post {
            mainHandler.removeCallbacks(restartRunnable)
            stopRecognizerSession()
            engine.voice = match
            engine.language = match.locale
            engine.setSpeechRate(configStore.mayaSpeechSpeed)
            engine.setPitch(configStore.mayaSpeechPitch)
            val uttId = UUID.randomUUID().toString()
            currentUtteranceId = uttId
            if (engine.speak(sample, TextToSpeech.QUEUE_FLUSH, null, uttId) == TextToSpeech.ERROR) {
                onVoiceError?.invoke("Voice preview failed: this voice could not synthesize speech.")
            }
        }
    }

    fun speak(text: String) {
        val clean = text
            .replace(Regex("[*#`_]"), "")
            .trim()
        if (clean.isBlank()) {
            if (shouldContinueListening()) scheduleRestart(200L)
            return
        }

        mainHandler.post {
            mainHandler.removeCallbacks(restartRunnable)
            stopRecognizerSession()
            if (!ttsReady) {
                if (shouldContinueListening()) scheduleRestart(300L)
                return@post
            }
            applyTtsSettings()
            // Voice restoration: in auto language mode, match the TTS
            // language to the reply script so Hindi (Devanagari) replies use
            // the Hindi voice instead of failing/garbling through en-IN.
            // Explicit hi-IN/en-IN settings still win via applyTtsSettings()
            // above; selected voice, pitch and rate are unchanged.
            if (configStore.preferredLanguage == "auto" &&
                MayaVoiceSelector.replyLanguage(clean) == "hi") {
                tts?.language = Locale("hi", "IN")
            }
            val uttId = UUID.randomUUID().toString()
            currentUtteranceId = uttId
            val speakResult = tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uttId) ?: TextToSpeech.ERROR
            if (speakResult == TextToSpeech.ERROR) {
                // No utterance callbacks will fire for a synchronous failure:
                // without this recovery the recognizer (stopped above) would
                // never restart and both listening and speaking stay dead.
                currentUtteranceId = null
                _isSpeaking.value = false
                onVoiceError?.invoke("Speech synthesis failed. Check the selected voice and language data in Settings.")
                if (shouldContinueListening()) scheduleRestart(400L)
            }
        }
    }

    fun stopSpeaking() {
        pendingSpeechCompletion?.complete(Unit)
        bargeInDetector.stop()
        currentUtteranceId = null
        _isSpeaking.value = false
        mainHandler.post {
            tts?.stop()
        }
    }

    private fun handleBargeIn() {
        mainHandler.post {
            // An explicit Stop during speech must not be undone by barge-in.
            if (userStoppedListening) return@post
            stopSpeaking()
            activeConversationUntilMs = System.currentTimeMillis() + CONVERSATION_WINDOW_MS
            onBargeInInterrupt?.invoke()
            mainHandler.postDelayed({
                startListening()
            }, 90)
        }
    }

    fun startListening() {
        if (!hasMicPermission()) {
            disarmForPermissionLoss()
            return
        }
        // Explicit start intent (Start AI button, barge-in resume, loop
        // restart): clear any previous user-stop latch so the loop may
        // continue across silence timeouts and replies.
        userStoppedListening = false
        setListeningWanted(true)
        mainHandler.post {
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
            val sessionId = sessionGuard.begin()
            _activeCaptureSession.value = sessionId
            _captureSessionsStarted.value = sessionGuard.startedCount
            Log.d("JarvisVoice", "capture session #$sessionId started (max 1 active)")
            val localeTag = effectiveRecognitionLanguage(configStore.preferredLanguage)
            val preferOnDevice = shouldPreferOnDeviceRecognizer(
                preferredLanguage = configStore.preferredLanguage,
                sdkInt = Build.VERSION.SDK_INT,
                onDeviceAvailable = SpeechRecognizer.isOnDeviceRecognitionAvailable(context),
                forceStandard = forceStandardRecognizer
            )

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
                    if (!sessionGuard.isCurrent(sessionId)) return
                    _isListening.value = true
                    _partialTranscript.value = ""
                }

                override fun onBeginningOfSpeech() {
                    if (!sessionGuard.isCurrent(sessionId)) return
                    _isUserSpeaking.value = true
                }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (!sessionGuard.isCurrent(sessionId)) return
                    _isListening.value = false
                    _isUserSpeaking.value = false
                }

                override fun onError(error: Int) {
                    if (!sessionGuard.isCurrent(sessionId)) return
                    _isListening.value = false
                    _isUserSpeaking.value = false
                    _partialTranscript.value = ""
                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            disarmForPermissionLoss()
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
                            // Recognizer died without a tagged reason. Restart
                            // only if continuous listening is wanted and this
                            // was not our own intentional stop (stopListening
                            // destroys the recognizer; its ERROR_CLIENT must
                            // not resurrect listening after Stop/Mute).
                            if (shouldRestartOnClientError(
                                    continueListening = shouldContinueListening(),
                                    isSpeaking = _isSpeaking.value,
                                    msSinceIntentionalStop = System.currentTimeMillis() - lastIntentionalStopMs
                                )
                            ) {
                                scheduleRestart(600L)
                            }
                        }
                        12, 13 -> {
                            // ERROR_LANGUAGE_NOT_SUPPORTED / _UNAVAILABLE: this
                            // (likely on-device) recognizer cannot handle the
                            // requested language. Without this branch it
                            // error-looped forever and Hindi was never heard.
                            forceStandardRecognizer = true
                            if (shouldContinueListening() && !_isSpeaking.value) {
                                scheduleRestart(350L)
                            }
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
                    if (!sessionGuard.isCurrent(sessionId)) return
                    _isListening.value = false
                    _isUserSpeaking.value = false
                    _partialTranscript.value = ""
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isNotBlank()) {
                        // Media-audio guard (same single recognizer, no new
                        // listener): while other media playback is active,
                        // drop only recognitions the platform itself scored
                        // very low -- likely Reel/dialogue/lyric leakage
                        // heard through device speakers. The user's own
                        // voice near the mic scores normally and proceeds;
                        // when no confidence is reported the guard never
                        // blocks (fail-open for the real user).
                        val confidence = results
                            ?.getFloatArray("confidence_scores")
                            ?.firstOrNull()
                        val mediaActive = runCatching {
                            (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                                ?.isMusicActive == true
                        }.getOrDefault(false)
                        if (MediaPlaybackGuard.shouldIgnore(mediaActive, confidence)) {
                            if (shouldContinueListening()) scheduleRestart(300L)
                            return
                        }
                        processRecognizedText(spoken)
                    } else if (shouldContinueListening()) {
                        scheduleRestart(300L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!sessionGuard.isCurrent(sessionId)) return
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
                            onEmergencyStop?.invoke()
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                // Bilingual preference (API 31+): Hindi-first by default with
                // English as code-switch fallback; English-first honours an
                // explicit en-IN setting with Hindi as the fallback.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,
                        if (localeTag.startsWith("hi")) "en-IN" else "hi-IN"
                    )
                }
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                // Offline only on the on-device English path; forcing offline
                // on the server recognizer breaks Hindi recognition.
                if (preferOnDevice) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                // Ask the platform recognizer for confidence scores where
                // supported; the media-playback guard uses them (when
                // present) to drop garbled recognitions of app audio.
                putExtra(RecognizerIntent.EXTRA_CONFIDENCE_SCORES, true)
            }
            try {
                recognizer.startListening(intent)
            } catch (e: RuntimeException) {
                _isListening.value = false
                _isUserSpeaking.value = false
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

    /**
     * User-initiated stop (HUD Stop AI, popup Stop/Mute, emergency-stop
     * phrase, VM emergency stop). Latches listening off: scheduled
     * restarts and late TTS callbacks check shouldContinueListening(),
     * which stays false until startListening() / setBackgroundLoop(true)
     * explicitly re-arms it. This is the ONLY path that latches.
     */
    fun stopListening() {
        latchUserStop()
        stopRecognizerSession()
    }

    /**
     * Internal session teardown (before TTS speaks, voice previews):
     * ends the current recognizer session WITHOUT latching the user-stop
     * state, so the normal resume-after-speech restart still happens.
     * Also invalidates the session generation so late callbacks from the
     * destroyed recognizer are ignored instead of corrupting state.
     */
    private fun stopRecognizerSession() {
        lastIntentionalStopMs = System.currentTimeMillis()
        mainHandler.post {
            mainHandler.removeCallbacks(restartRunnable)
            _isListening.value = false
            _isUserSpeaking.value = false
            _partialTranscript.value = ""
            sessionGuard.invalidate()
            _activeCaptureSession.value = 0
            Log.d("JarvisVoice", "capture session stopped (internal teardown)")
            runCatching { speechRecognizer?.stopListening() }
            destroyRecognizer()
        }
    }

    private fun destroyRecognizer() {
        sessionGuard.invalidate()
        _activeCaptureSession.value = 0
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
        var cleaned = stripWakeWord(spoken)
        // When MAYA is already active, a leading "माया/maya" is just her
        // address token — strip it like JARVIS's wake word. When JARVIS is
        // active the token is KEPT so JarvisBrain's switch parser can see
        // the anchored switch command ("माया, मेरी बात सुनो").
        if (runCatching { personaProvider() }.getOrDefault(PersonaId.JARVIS) == PersonaId.MAYA) {
            cleaned = stripMayaAddress(cleaned)
        }
        val jarvisWakeOnly = configStore.wakeWordEnabled && isWakeWordOnly(spoken)
        if (jarvisWakeOnly &&
            runCatching { personaProvider() }.getOrDefault(PersonaId.JARVIS) != PersonaId.MAYA
        ) {
            // Wake greeting follows the same Hindi-first default as replies;
            // an explicit en-IN setting still gets the English greeting.
            speak(
                if (configStore.preferredLanguage == "en-IN") "Yes sir, I am listening."
                else "हाँ सर, मैं सुन रहा हूँ।"
            )
            return
        }

        onUserSpeechResult?.invoke(cleaned.ifBlank { spoken })
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun shutdown() {
        _isTtsReady.value = false
        _isBackgroundLoopActive.value = false
        mainHandler.removeCallbacks(restartRunnable)
        bargeInDetector.stop()
        latchUserStop()
        stopRecognizerSession()
        mainHandler.post {
            tts?.stop()
            tts?.shutdown()
            tts = null
        }
    }

    companion object {
        // Background standby discards nameless follow-ups once this window
        // expires (name-addressed speech always passes). 30s was too short
        // for natural conversation -- especially MAYA's -- so speech in
        // other apps silently never reached the brain. 90s keeps the
        // ambient-speech privacy gate while covering normal reply pauses.
        const val CONVERSATION_WINDOW_MS = 90_000L

        /**
         * Effective recognition language for an intent. Hindi-first by
         * default (auto): recognizers handle English/Hinglish code-switching
         * under hi-IN far better than Hindi under en-IN, and the English
         * fallback is supplied via EXTRA_LANGUAGE_PREFERENCE.
         */
        fun effectiveRecognitionLanguage(preferredLanguage: String): String = when (preferredLanguage) {
            "hi-IN" -> "hi-IN"
            "en-IN" -> "en-IN"
            else -> "hi-IN"
        }

        /**
         * On-device recognizers typically ship English only; preferring one
         * for Hindi intents caused permanent ERROR_LANGUAGE_* loops. Prefer
         * on-device only for English (31 = Build.VERSION_CODES.S).
         */
        fun shouldPreferOnDeviceRecognizer(
            preferredLanguage: String,
            sdkInt: Int,
            onDeviceAvailable: Boolean,
            forceStandard: Boolean
        ): Boolean = !forceStandard &&
            sdkInt >= 31 &&
            onDeviceAvailable &&
            effectiveRecognitionLanguage(preferredLanguage).startsWith("en")

        /**
         * ERROR_CLIENT is ambiguous (our own destroy() echoes it, but a real
         * recognizer death looks the same). Restart only when continuous
         * listening is on, nothing is speaking, and the last intentional
         * stop was >1.5s ago (own-destroy echoes arrive asynchronously,
         * well within that window).
         */
        fun shouldRestartOnClientError(
            continueListening: Boolean,
            isSpeaking: Boolean,
            msSinceIntentionalStop: Long
        ): Boolean = continueListening && !isSpeaking && msSinceIntentionalStop > 1500L

        fun isEmergencyStopPhrase(text: String): Boolean {
            val lower = text.lowercase(Locale.ROOT).trim().trimEnd('.', '!', '?')
            return lower == "jarvis stop" ||
                lower == "hey jarvis stop" ||
                lower == "stop jarvis" ||
                lower == "jarvis ruk jao" ||
                lower == "maya stop" ||
                lower == "hey maya stop" ||
                lower == "stop maya" ||
                lower == "maya ruk jao" ||
                lower == "माया रुक जाओ" ||
                lower == "माया रुको"
        }

        fun containsWakeWord(text: String): Boolean {
            val lower = text.lowercase(Locale.ROOT)
            if (Regex("\\b(hey\\s+jarvis|ok\\s+jarvis|hi\\s+jarvis|jarvis)\\b").containsMatchIn(lower)) {
                return true
            }
            // Additive MAYA addressing: lets "माया, सुनो" pass the background
            // standby gate so the anchored switch parser can handle it.
            val tokens = lower
                .replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ")
                .split(Regex("\\s+"))
            return tokens.any { it == "maya" || it == "माया" }
        }

        /** Strips a leading MAYA address ("माया, ...", "hey maya ...") — used only while MAYA is active. */
        fun stripMayaAddress(text: String): String {
            return text.replace(
                Regex("^(hey|ok|hi|अरे)\\s+(maya|माया)[,:\\s]*", RegexOption.IGNORE_CASE), ""
            ).replace(
                Regex("^(maya|माया)[,:\\s]*", RegexOption.IGNORE_CASE), ""
            ).trim()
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
