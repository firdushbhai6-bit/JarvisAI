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
import com.jarvis.ai.data.security.ScreenAwarenessMode
import com.jarvis.ai.gemini.GeminiModelInfo
import com.jarvis.ai.gemini.JarvisUiState
import com.jarvis.ai.service.JarvisFloatingService
import com.jarvis.ai.service.ScreenCaptureConsentActivity
import com.jarvis.ai.service.ScreenCaptureService
import com.jarvis.ai.voice.VoiceInfoItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val partialTranscript: StateFlow<String> = app.voiceEngine.partialTranscript
    val availableVoices: StateFlow<List<VoiceInfoItem>> = app.voiceEngine.availableVoices
    val isFloatingActive: StateFlow<Boolean> = JarvisFloatingService.isRunning
    val isAccessibilityConnected: StateFlow<Boolean> = ScreenContextHolder.isAccessibilityConnected
    val awarenessMode: StateFlow<ScreenAwarenessMode> = ScreenContextHolder.awarenessMode
    val isMediaProjectionActive: StateFlow<Boolean> = ScreenContextHolder.isMediaProjectionActive

    val messages: StateFlow<List<ChatMessageEntity>> = dao.observeMessages()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val memories: StateFlow<List<MemoryFactEntity>> = dao.observeMemories()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val topApps: StateFlow<List<AppUsageEntity>> = dao.observeTopApps()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val researchReports: StateFlow<List<ResearchReportEntity>> = dao.observeResearchReports()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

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

    fun sendTextMessage(text: String) {
        app.brain.submitUserQuery(text, speakReply = true)
    }

    fun toggleListening() {
        if (isListening.value) {
            app.voiceEngine.stopListening()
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

    fun addMemory(fact: String, category: String = "preference") {
        if (fact.isBlank()) return
        viewModelScope.launch {
            dao.insertMemory(MemoryFactEntity(category = category, fact = fact.trim()))
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch { dao.deleteMemory(id) }
    }

    fun clearChatHistory() {
        viewModelScope.launch { dao.clearMessages() }
    }

    fun runQuickTool(name: String, argsMap: Map<String, Any> = emptyMap()) {
        viewModelScope.launch {
            val json = org.json.JSONObject(argsMap)
            app.actionEngine.execute(com.jarvis.ai.gemini.GeminiToolCall(name, json))
        }
    }

    fun isTermuxInstalled(): Boolean = app.termuxController.isTermuxInstalled()
}
