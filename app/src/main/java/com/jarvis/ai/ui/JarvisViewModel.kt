package com.jarvis.ai.ui

import android.app.Application
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jarvis.ai.JarvisApplication
import com.jarvis.ai.accessibility.ScreenContextHolder
import com.jarvis.ai.data.db.AppUsageEntity
import com.jarvis.ai.data.db.ChatMessageEntity
import com.jarvis.ai.data.db.MemoryFactEntity
import com.jarvis.ai.data.db.ResearchReportEntity
import com.jarvis.ai.data.security.AiBackend
import com.jarvis.ai.data.security.ScreenAwarenessMode
import com.jarvis.ai.gemini.GeminiModelInfo
import com.jarvis.ai.gemini.JarvisUiState
import com.jarvis.ai.service.JarvisFloatingService
import com.jarvis.ai.service.ScreenCaptureConsentActivity
import com.jarvis.ai.service.ScreenCaptureService
import com.jarvis.ai.persona.MayaVoiceCandidate
import com.jarvis.ai.persona.MemoryScope
import com.jarvis.ai.persona.PersonaId
import com.jarvis.ai.ollama.OllamaErrorKind
import com.jarvis.ai.ollama.OllamaException
import com.jarvis.ai.ollama.OllamaUrls
import com.jarvis.ai.automation.PermissionSnapshot
import com.jarvis.ai.automation.PermissionStatusManager
import com.jarvis.ai.shizuku.ShizukuPermissionOutcome
import com.jarvis.ai.shizuku.ShizukuStatus
import com.jarvis.ai.shizuku.userMessage
import com.jarvis.ai.voice.VoiceInfoItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class JarvisViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as JarvisApplication
    private val dao = app.database.jarvisDao()
    val config = app.configStore

    val uiState: StateFlow<JarvisUiState> = app.brain.uiState
    val isListening: StateFlow<Boolean> = app.voiceEngine.isListening
    val isSpeaking: StateFlow<Boolean> = app.voiceEngine.isSpeaking
    val isBackgroundLoopActive: StateFlow<Boolean> = app.voiceEngine.isBackgroundLoopActive
    /** Official Shizuku connection state (READY only after user grant). */
    val shizukuStatus: StateFlow<ShizukuStatus> = app.shizukuManager.status
    val shizukuPrivilegeUid: StateFlow<Int?> = app.shizukuManager.privilegeUid
    private val _shizukuMessage = MutableStateFlow("")
    val shizukuMessage: StateFlow<String> = _shizukuMessage.asStateFlow()

    /** Live permission snapshot for the Phone Control settings card. */
    private val _permissionSnapshot = MutableStateFlow(
        PermissionStatusManager.snapshot(app, app.shizukuManager.status.value)
    )
    val permissionSnapshot: StateFlow<PermissionSnapshot> = _permissionSnapshot.asStateFlow()

    fun refreshPermissionStatus() {
        app.shizukuManager.refresh()
        _permissionSnapshot.value =
            PermissionStatusManager.snapshot(app, app.shizukuManager.status.value)
    }

    fun openPermissionGuide(kind: String) {
        PermissionStatusManager.openGuide(app, kind)
    }
    val partialTranscript: StateFlow<String> = app.voiceEngine.partialTranscript
    val availableVoices: StateFlow<List<VoiceInfoItem>> = app.voiceEngine.availableVoices
    val isFloatingActive: StateFlow<Boolean> = JarvisFloatingService.isRunning
    val isAccessibilityConnected: StateFlow<Boolean> = ScreenContextHolder.isAccessibilityConnected
    val awarenessMode: StateFlow<ScreenAwarenessMode> = ScreenContextHolder.awarenessMode
    val isMediaProjectionActive: StateFlow<Boolean> = ScreenContextHolder.isMediaProjectionActive

    /** Active persona (persisted; defaults to JARVIS). */
    val activePersona: StateFlow<PersonaId> = app.personaManager.activePersona

    /** MAYA voice catalogue + availability warning (from the voice engine). */
    val mayaVoices: StateFlow<List<MayaVoiceCandidate>> = app.voiceEngine.mayaVoices
    val mayaVoiceWarning: StateFlow<String?> = app.voiceEngine.mayaVoiceWarning

    /** Real TTS engine readiness (false until TextToSpeech onInit succeeds). */
    val isTtsReady: StateFlow<Boolean> = app.voiceEngine.isTtsReady

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<ChatMessageEntity>> = activePersona
        .flatMapLatest { persona -> dao.observeMessages(persona.name) }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    /** Memories visible to the active persona: own scope + explicitly shared COMMON. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val memories: StateFlow<List<MemoryFactEntity>> = activePersona
        .flatMapLatest { persona ->
            combine(
                dao.observeMemories(persona.name),
                dao.observeCommonMemories()
            ) { own, common -> (own + common).sortedByDescending { it.createdAt } }
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val jarvisMemories: StateFlow<List<MemoryFactEntity>> = dao.observeMemories(PersonaId.JARVIS.name)
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val mayaMemories: StateFlow<List<MemoryFactEntity>> = dao.observeMemories(PersonaId.MAYA.name)
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val commonMemories: StateFlow<List<MemoryFactEntity>> = dao.observeCommonMemories()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val topApps: StateFlow<List<AppUsageEntity>> = activePersona
        .flatMapLatest { persona -> dao.observeTopApps(persona.name) }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val researchReports: StateFlow<List<ResearchReportEntity>> = activePersona
        .flatMapLatest { persona -> dao.observeResearchReports(persona.name) }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    /** Pending sensitive-action confirmation (P0-1 gate; null when none). */
    val pendingConfirmation = app.brain.pendingConfirmation

    fun confirmPendingAction() = app.brain.confirmPendingAction()
    fun cancelPendingAction() = app.brain.cancelPendingAction()

    val gmailState: StateFlow<com.jarvis.ai.gmail.GmailUiState> = app.gmailManager.state

    fun connectGmail(context: android.content.Context) {
        app.gmailManager.startConnect(context)
    }

    fun disconnectGmail() {
        app.gmailManager.disconnect()
    }

    private val _skillStatuses =
        MutableStateFlow<List<Pair<com.jarvis.ai.skills.SkillDefinition, com.jarvis.ai.skills.SkillStatus>>>(emptyList())
    val skillStatuses: StateFlow<List<Pair<com.jarvis.ai.skills.SkillDefinition, com.jarvis.ai.skills.SkillStatus>>> =
        _skillStatuses.asStateFlow()

    init {
        refreshSkills()
    }

    /** Re-resolves live skill statuses (permissions, services, roles). */
    fun refreshSkills() {
        _skillStatuses.value =
            com.jarvis.ai.skills.SkillStatusResolver.resolve(app, app.gmailManager.state.value)
    }

    /** Opens the official Android settings page a skill needs (if any). */
    fun openSkillSettings(skill: com.jarvis.ai.skills.SkillDefinition) {
        val intent = com.jarvis.ai.skills.SkillStatusResolver.permissionIntent(app, skill)
        if (intent != null) {
            runCatching { app.startActivity(intent) }
        }
    }

    /** Tap-switch from the UI: silent (no greeting), per UX spec. */
    fun switchPersona(persona: PersonaId) {
        app.personaManager.switchTo(persona)
    }

    fun selectMayaVoice(language: String, voiceName: String) {
        if (language == "hi") config.mayaSelectedVoiceNameHi = voiceName
        else config.mayaSelectedVoiceNameEn = voiceName
    }

    fun previewMayaVoice(voiceName: String, language: String) {
        val sample = if (language == "hi") {
            "हाँ बाबू, मैं माया हूँ। बताओ, क्या हुआ?"
        } else {
            "Hello, I am Maya. Tell me, how can I help you today?"
        }
        app.voiceEngine.speakMayaPreview(voiceName, sample)
    }

    fun refreshMayaVoices() {
        app.voiceEngine.refreshMayaVoices()
    }

    private val _availableModels = MutableStateFlow<List<GeminiModelInfo>>(
        listOf(
            GeminiModelInfo("gemini-2.5-flash", "Gemini 2.5 Flash"),
            GeminiModelInfo("gemini-2.5-pro", "Gemini 2.5 Pro"),
            GeminiModelInfo("gemini-2.0-flash", "Gemini 2.0 Flash")
        )
    )
    val availableModels: StateFlow<List<GeminiModelInfo>> = _availableModels.asStateFlow()

    private val _apiTestStatus = MutableStateFlow("")
    val apiTestStatus: StateFlow<String> = _apiTestStatus.asStateFlow()

    private val _researchStep = MutableStateFlow("")
    val researchStep: StateFlow<String> = _researchStep.asStateFlow()

    private val _isResearching = MutableStateFlow(false)
    val isResearching: StateFlow<Boolean> = _isResearching.asStateFlow()

    // ---- Optional Ollama backend (local; Gemini stays the default) ----
    private val _ollamaModels = MutableStateFlow<List<String>>(emptyList())
    val ollamaModels: StateFlow<List<String>> = _ollamaModels.asStateFlow()

    private val _ollamaStatus = MutableStateFlow(initialOllamaStatusText())
    val ollamaStatus: StateFlow<String> = _ollamaStatus.asStateFlow()

    // Short honest server line for the HUD SYSTEM STATUS panel; refreshed
    // only by explicit user actions (save/test/fetch/chat), never polled.
    private val _serverStatus = MutableStateFlow(serverStatusText())
    val serverStatus: StateFlow<String> = _serverStatus.asStateFlow()

    private val _serverStatusOk = MutableStateFlow(serverStatusOk())
    val serverStatusOk: StateFlow<Boolean> = _serverStatusOk.asStateFlow()

    fun sendTextMessage(text: String) {
        app.brain.submitUserQuery(text, speakReply = true)
    }

    fun toggleListening() {
        // Toggling off must also disarm the background loop: stopListening()
        // alone removes pending restarts but leaves the loop flag "on",
        // which made the HUD claim Background-on while nothing listened.
        if (isListening.value || isBackgroundLoopActive.value) {
            app.voiceEngine.setBackgroundLoop(false)
        } else {
            app.voiceEngine.startListening()
        }
    }

    fun emergencyStop() {
        app.brain.cancelActiveTurn()
        app.voiceEngine.stopListening()
    }

    fun setScreenAwarenessMode(mode: ScreenAwarenessMode) {
        config.screenAwarenessMode = mode
        ScreenContextHolder.setAwarenessMode(mode)
        if (mode == ScreenAwarenessMode.OFF) {
            val stopIntent = Intent(app, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_STOP
            }
            app.startService(stopIntent)
        } else if (!ScreenContextHolder.isMediaProjectionActive.value) {
            val intent = Intent(app, ScreenCaptureConsentActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
        }
    }

    fun toggleFloatingAssistant(): Boolean {
        if (!Settings.canDrawOverlays(app)) {
            return false
        }
        val intent = Intent(app, JarvisFloatingService::class.java)
        if (isFloatingActive.value) {
            intent.action = JarvisFloatingService.ACTION_STOP
            app.startService(intent)
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.startForegroundService(intent)
            } else {
                app.startService(intent)
            }
        }
        return true
    }

    fun setBackgroundVoiceEnabled(enabled: Boolean) {
        config.backgroundVoiceEnabled = enabled
        val intent = Intent(app, JarvisFloatingService::class.java)
        if (enabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.startForegroundService(intent)
            } else {
                app.startService(intent)
            }
            app.voiceEngine.setBackgroundLoop(true)
        } else {
            app.voiceEngine.setBackgroundLoop(false)
        }
    }

    fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        return pm.isIgnoringBatteryOptimizations(app.packageName)
    }

    fun requestIgnoreBatteryOptimizations() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            android.net.Uri.parse("package:${app.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }.onFailure {
            app.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun saveAndTestApiKey(apiKey: String, model: String) {
        config.geminiApiKey = apiKey
        config.selectedModel = model
        refreshServerStatus()
        _apiTestStatus.value = "Testing Gemini API connection..."
        viewModelScope.launch {
            app.geminiClient.testConnection(apiKey, model).fold(
                onSuccess = { reply ->
                    _apiTestStatus.value = "Connected! ($reply)"
                    fetchModels()
                },
                onFailure = { err ->
                    _apiTestStatus.value = "Failed: ${err.message}"
                }
            )
        }
    }

    fun fetchModels() {
        val key = config.geminiApiKey
        if (key.isBlank()) {
            _apiTestStatus.value = "Enter your Gemini API key first."
            return
        }
        viewModelScope.launch {
            app.geminiClient.fetchAvailableModels(key).fold(
                onSuccess = { list ->
                    if (list.isNotEmpty()) {
                        _availableModels.value = list
                        _apiTestStatus.value = "Fetched ${list.size} live Gemini models."
                    }
                },
                onFailure = { err ->
                    _apiTestStatus.value = "Model fetch error: ${err.message}"
                }
            )
        }
    }

    private fun initialOllamaStatusText(): String {
        val last = config.ollamaLastStatus
        return when {
            config.ollamaServerUrl.isBlank() ->
                "No Ollama server address saved yet — enter one below, then Fetch models."
            config.ollamaModel.isBlank() ->
                "Server saved (${config.ollamaServerUrl}). Fetch models and pick one."
            last.isBlank() -> "Not tested yet — tap Test connection."
            last == "Connected" -> "Last check: connected to ${config.ollamaServerUrl}."
            else -> "Last check: $last (${config.ollamaServerUrl})."
        }
    }

    private fun serverStatusText(): String = when (config.aiBackend) {
        AiBackend.GEMINI ->
            if (config.geminiApiKey.isNotBlank()) "Gemini • ready" else "Gemini • no key"
        AiBackend.OLLAMA -> {
            val last = config.ollamaLastStatus
            when {
                config.ollamaServerUrl.isBlank() || config.ollamaModel.isBlank() ->
                    "Ollama • not set up"
                last == "Connected" -> "Ollama • connected"
                last.isNotBlank() -> "Ollama • ${last.lowercase()}"
                else -> "Ollama • not tested"
            }
        }
    }

    private fun serverStatusOk(): Boolean = when (config.aiBackend) {
        AiBackend.GEMINI -> config.geminiApiKey.isNotBlank()
        AiBackend.OLLAMA -> config.ollamaLastStatus == "Connected" &&
            config.ollamaServerUrl.isNotBlank() && config.ollamaModel.isNotBlank()
    }

    private fun refreshServerStatus() {
        _serverStatus.value = serverStatusText()
        _serverStatusOk.value = serverStatusOk()
    }

    fun setAiBackend(backend: AiBackend) {
        config.aiBackend = backend
        refreshServerStatus()
    }

    fun refreshShizukuStatus() {
        app.shizukuManager.refresh()
        _shizukuMessage.value = app.shizukuManager.status.value.userMessage()
    }

    fun requestShizukuPermission() {
        _shizukuMessage.value = when (app.shizukuManager.requestPermission()) {
            ShizukuPermissionOutcome.ALREADY_GRANTED ->
                "Shizuku permission already granted."
            ShizukuPermissionOutcome.REQUEST_SENT ->
                "Permission request sent \u2014 approve it in the Shizuku dialog."
            ShizukuPermissionOutcome.DENIED_DONT_ASK_AGAIN ->
                "Permission was denied with 'don\u2019t ask again'. Re-enable JARVIS in the Shizuku app, then Refresh."
            ShizukuPermissionOutcome.SERVICE_NOT_RUNNING ->
                "Shizuku service is not running. Start it in the Shizuku app, then try again."
            ShizukuPermissionOutcome.PRE_V11_UNSUPPORTED ->
                "Installed Shizuku is too old (pre-v11). Update Shizuku, then Refresh."
            ShizukuPermissionOutcome.NOT_INSTALLED ->
                "Shizuku app is not installed. JARVIS works normally without it."
        }
    }

    fun saveOllamaSettings(serverUrl: String, model: String) {
        val normalized = OllamaUrls.normalize(serverUrl)
        if (normalized == null) {
            _ollamaStatus.value = OllamaUrls.describeProblem(serverUrl)
            return
        }
        config.ollamaServerUrl = normalized
        config.ollamaModel = model.trim()
        refreshServerStatus()
        _ollamaStatus.value = if (model.isBlank()) {
            "Saved Ollama server ($normalized). Now Fetch models and pick one."
        } else {
            "Saved Ollama settings ($normalized • ${model.trim()})."
        }
    }

    fun fetchOllamaModels(serverUrl: String) {
        val target = serverUrl.ifBlank { config.ollamaServerUrl }
        val normalized = OllamaUrls.normalize(target)
        if (normalized == null) {
            _ollamaStatus.value = OllamaUrls.describeProblem(target)
            return
        }
        _ollamaStatus.value = "Connecting to Ollama at $normalized …"
        viewModelScope.launch {
            app.ollamaClient.listModels(normalized).fold(
                onSuccess = { list ->
                    _ollamaModels.value = list
                    config.ollamaServerUrl = normalized
                    config.ollamaLastStatus = "Connected"
                    config.ollamaLastStatusAtMillis = System.currentTimeMillis()
                    refreshServerStatus()
                    _ollamaStatus.value = if (list.isEmpty()) {
                        "Connected to $normalized, but no models are pulled yet. " +
                            "On your PC run: ollama pull llama3.2 (or any model), then fetch again."
                    } else {
                        "Connected — ${list.size} model(s) on this server. Tap one to select it."
                    }
                },
                onFailure = { err -> markOllamaFailure(err) }
            )
        }
    }

    fun testOllamaConnection(serverUrl: String) {
        val target = serverUrl.ifBlank { config.ollamaServerUrl }
        val normalized = OllamaUrls.normalize(target)
        if (normalized == null) {
            _ollamaStatus.value = OllamaUrls.describeProblem(target)
            return
        }
        _ollamaStatus.value = "Testing Ollama connection at $normalized …"
        viewModelScope.launch {
            app.ollamaClient.ping(normalized).fold(
                onSuccess = { count ->
                    config.ollamaServerUrl = normalized
                    config.ollamaLastStatus = "Connected"
                    config.ollamaLastStatusAtMillis = System.currentTimeMillis()
                    refreshServerStatus()
                    _ollamaStatus.value =
                        "Connected to Ollama at $normalized — $count model(s) installed."
                },
                onFailure = { err -> markOllamaFailure(err) }
            )
        }
    }

    private fun markOllamaFailure(err: Throwable) {
        val kind = (err as? OllamaException)?.kind
        config.ollamaLastStatus = when (kind) {
            OllamaErrorKind.NOT_CONFIGURED, OllamaErrorKind.INVALID_URL -> "Not configured"
            OllamaErrorKind.TIMEOUT -> "Timed out"
            else -> "Unreachable"
        }
        config.ollamaLastStatusAtMillis = System.currentTimeMillis()
        refreshServerStatus()
        _ollamaStatus.value = err.message ?: "Ollama connection failed."
    }

    fun applyTtsSettings() {
        app.voiceEngine.applyTtsSettings()
    }

    fun startResearch(topic: String) {
        if (topic.isBlank() || _isResearching.value) return
        viewModelScope.launch {
            _isResearching.value = true
            _researchStep.value = "Initializing multi-step research..."
            app.researchEngine.conductMultiStepResearch(topic) { step ->
                _researchStep.value = step
            }.fold(
                onSuccess = { _researchStep.value = "Research complete." },
                onFailure = { _researchStep.value = "Research failed: ${it.message}" }
            )
            _isResearching.value = false
        }
    }

    fun deleteResearchReport(id: Long) {
        viewModelScope.launch { dao.deleteResearchReport(id) }
    }

    fun addMemory(fact: String, category: String = "preference", scope: MemoryScope? = null) {
        if (fact.isBlank()) return
        val targetScope = scope ?: MemoryScope.ofPersona(activePersona.value)
        viewModelScope.launch {
            dao.insertMemory(
                MemoryFactEntity(category = category, fact = fact.trim(), scope = targetScope.storageName)
            )
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch { dao.deleteMemoryById(id) }
    }

    /** Clears only the active persona's chat (the other persona is untouched). */
    fun clearChatHistory() {
        val persona = activePersona.value
        viewModelScope.launch { dao.clearMessages(persona.name) }
    }

    /** Explicit nuclear option: clears both personas' chats. */
    fun clearAllChatHistory() {
        viewModelScope.launch { dao.clearAllMessages() }
    }

    fun clearMemories(scope: MemoryScope) {
        viewModelScope.launch { dao.clearMemories(scope.storageName) }
    }

    fun runQuickTool(name: String, argsMap: Map<String, Any> = emptyMap()) {
        viewModelScope.launch {
            val json = org.json.JSONObject(argsMap)
            app.actionEngine.execute(com.jarvis.ai.gemini.GeminiToolCall(name, json))
        }
    }

    fun isTermuxInstalled(): Boolean = app.termuxController.isTermuxInstalled()
}
