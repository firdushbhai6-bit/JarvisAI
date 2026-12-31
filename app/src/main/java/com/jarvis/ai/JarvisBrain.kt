package com.jarvis.ai

import com.jarvis.ai.accessibility.JarvisAccessibilityService
import com.jarvis.ai.accessibility.ScreenContextHolder
import com.jarvis.ai.automation.JarvisActionEngine
import com.jarvis.ai.data.db.ChatMessageEntity
import com.jarvis.ai.data.db.JarvisDao
import com.jarvis.ai.data.security.ScreenAwarenessMode
import com.jarvis.ai.data.security.SecureConfigStore
import com.jarvis.ai.gemini.GeminiChatTurn
import com.jarvis.ai.gemini.GeminiClient
import com.jarvis.ai.intelligence.JarvisIntelligenceEngine
import com.jarvis.ai.gemini.JarvisUiState
import com.jarvis.ai.persona.MemoryScope
import com.jarvis.ai.persona.PersonaId
import com.jarvis.ai.persona.PersonaManager
import com.jarvis.ai.persona.PersonaPrompts
import com.jarvis.ai.persona.PersonaSwitchParser
import com.jarvis.ai.voice.JarvisVoiceEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class JarvisBrain(
    private val configStore: SecureConfigStore,
    private val dao: JarvisDao,
    private val geminiClient: GeminiClient,
    private val actionEngine: JarvisActionEngine,
    val voiceEngine: JarvisVoiceEngine,
    private val scope: CoroutineScope,
    private val personaManager: PersonaManager
) {
    private val _uiState = MutableStateFlow<JarvisUiState>(JarvisUiState.Idle)
    val uiState: StateFlow<JarvisUiState> = _uiState.asStateFlow()

    private val _lastResponse = MutableStateFlow("JARVIS AI standing by, sir.")
    val lastResponse: StateFlow<String> = _lastResponse.asStateFlow()

    private val intelligenceEngine = JarvisIntelligenceEngine()

    private var activeRequestJob: Job? = null
    @Volatile
    private var requestCancelled = false

    init {
        ScreenContextHolder.setAwarenessMode(configStore.screenAwarenessMode)

        voiceEngine.onUserSpeechResult = { spoken ->
            submitUserQuery(spoken, speakReply = true)
        }
        voiceEngine.onEmergencyStop = {
            cancelActiveTurn()
            _lastResponse.value = "Stopped, sir."
            _uiState.value = JarvisUiState.Idle
        }
        voiceEngine.onBargeInInterrupt = {
            cancelActiveTurn()
            _uiState.value = JarvisUiState.Listening
        }
        voiceEngine.onVoiceError = { err ->
            _uiState.value = JarvisUiState.Error(err)
        }
    }

    fun cancelActiveTurn() {
        requestCancelled = true
        activeRequestJob?.cancel()
        activeRequestJob = null
        voiceEngine.stopSpeaking()
    }

    fun submitUserQuery(rawText: String, speakReply: Boolean = true) {
        val initialText = rawText.trim()
        if (initialText.isBlank()) return

        // Capture the persona for THIS turn before doing anything async, so a
        // mid-turn switch can never mix prompt/history/memory/voice.
        val capturedPersona = personaManager.current

        cancelActiveTurn()
        requestCancelled = false

        activeRequestJob = scope.launch {
            // ---- Persona switch commands (anchored EN/HI/Hinglish) ----
            val switch = PersonaSwitchParser.parse(initialText, capturedPersona)
            var persona = capturedPersona
            var text = initialText
            if (switch != null && switch.target != capturedPersona) {
                personaManager.switchTo(switch.target)
                persona = switch.target
                if (switch.remainder.isBlank()) {
                    // Pure switch: not stored in either persona's history.
                    val greeting = greetingForSwitch(switch.target)
                    _lastResponse.value = greeting
                    if (speakReply) {
                        _uiState.value = JarvisUiState.Speaking(greeting)
                        voiceEngine.speakAsPersona(greeting, switch.target)
                    } else {
                        _uiState.value = JarvisUiState.Idle
                        voiceEngine.resumeListeningAfterTurn()
                    }
                    return@launch
                }
                text = switch.remainder
            }

            dao.insertMessage(
                ChatMessageEntity(role = "user", content = text, persona = persona.name)
            )
            _uiState.value = JarvisUiState.Thinking("Thinking...")

            val lower = text.lowercase()
            if (lower.contains("stop watching my screen") || lower.contains("stop screen")) {
                configStore.screenAwarenessMode = ScreenAwarenessMode.OFF
                ScreenContextHolder.setAwarenessMode(ScreenAwarenessMode.OFF)
            }

            // Refresh screen snapshot if Screen Awareness is active or user asks to look at screen
            val wantsOneShotLook = lower.contains("look at my screen") ||
                lower.contains("on my screen") ||
                lower.contains("read my screen")
            val awareness = ScreenContextHolder.awarenessMode.value
            val acc = JarvisAccessibilityService.getInstance()
            if ((awareness != ScreenAwarenessMode.OFF || wantsOneShotLook) && acc != null) {
                acc.captureSnapshot()
            }

            // Memories visible to this persona only: own scope + explicitly shared COMMON.
            val recentMemories = dao.getMemoriesForScope(MemoryScope.ofPersona(persona).storageName, 12)
            val memoryBlock = if (recentMemories.isNotEmpty()) {
                "\nUser Persistent Memories:\n" + recentMemories.joinToString("\n") {
                    val tag = if (it.scope == MemoryScope.COMMON.storageName) "shared" else it.scope
                    "- [$tag/${it.category}] ${it.fact}"
                }
            } else ""

            val screenBlock = if (awareness != ScreenAwarenessMode.OFF) {
                "\nCurrent Screen Awareness (${awareness.label}):\n${ScreenContextHolder.currentSnapshot.value.toPromptContext()}"
            } else ""

            val langPref = when (configStore.preferredLanguage) {
                "hi-IN" -> "Preferred language: Hindi."
                "en-IN" -> "Preferred language: English."
                else -> "Language: Match user's language (English, Hindi, or Hinglish)."
            }

            val systemPrompt = if (persona == PersonaId.JARVIS) {
                buildString {
                    appendLine("Your name is ${configStore.assistantName}.")
                    appendLine(configStore.customSystemPrompt)
                    appendLine(intelligenceEngine.buildInstructions(text))
                    appendLine("REMINDERS AND ALARMS: When the user asks to set a reminder or alarm, first call get_current_time to obtain the device-local date, time and timezone. Resolve relative dates and times against that result, convert the intended instant to Unix epoch milliseconds, and call schedule_reminder or schedule_alarm. Never guess an ambiguous date or time; ask one concise clarification. Never schedule a time in the past. For listing or cancellation, use list_scheduled_items or cancel_scheduled_item. Report whether scheduling is exact or approximate exactly as the tool reports.")
                    appendLine(langPref)
                    appendLine("WhatsApp: use find_contact first, then send_whatsapp_message only for an explicit user request. Do not ask for an extra confirmation for each message. Never claim delivery is confirmed without evidence.")
                    if (memoryBlock.isNotBlank()) appendLine(memoryBlock)
                    if (screenBlock.isNotBlank()) appendLine(screenBlock)
                }
            } else {
                buildString {
                    appendLine("Your name is ${configStore.mayaAssistantName}.")
                    appendLine(
                        configStore.mayaCustomSystemPrompt.ifBlank {
                            PersonaPrompts.MAYA_DEFAULT_BASE
                        }
                    )
                    appendLine(intelligenceEngine.buildInstructions(text))
                    appendLine(PersonaPrompts.MAYA_OPERATIONAL_SUFFIX)
                    appendLine(langPref)
                    if (memoryBlock.isNotBlank()) appendLine(memoryBlock)
                    if (screenBlock.isNotBlank()) appendLine(screenBlock)
                }
            }

            // Newest-first from DAO; reverse to chronological, drop the current query.
            val historyTurns = dao.getRecentMessages(persona.name, 14)
                .reversed()
                .dropLast(1) // exclude current message just inserted
                .map {
                    GeminiChatTurn(
                        role = if (it.role == "user") "user" else "model",
                        text = it.content
                    )
                }

            val screenshotB64 = if (awareness != ScreenAwarenessMode.OFF) {
                ScreenContextHolder.latestScreenshotBase64.value
            } else null

            val result = geminiClient.generateWithTools(
                apiKey = configStore.geminiApiKey,
                model = configStore.selectedModel,
                systemInstruction = systemPrompt,
                history = historyTurns,
                userMessage = text,
                temperature = configStore.temperature,
                screenSnapshotBase64 = screenshotB64,
                isCancelled = { requestCancelled },
                onStatus = { status ->
                    if (!requestCancelled) {
                        _uiState.value = JarvisUiState.Thinking(status)
                    }
                },
                executeTool = { toolCall ->
                    val res = actionEngine.execute(toolCall)
                    dao.insertMessage(
                        ChatMessageEntity(
                            role = "tool",
                            content = res.message,
                            toolName = toolCall.name,
                            persona = persona.name
                        )
                    )
                    res
                }
            )

            if (requestCancelled) return@launch

            result.fold(
                onSuccess = { reply ->
                    dao.insertMessage(
                        ChatMessageEntity(role = "assistant", content = reply, persona = persona.name)
                    )
                    _lastResponse.value = reply
                    if (speakReply) {
                        _uiState.value = JarvisUiState.Speaking(reply)
                        voiceEngine.speakAsPersona(reply, persona)
                    } else {
                        _uiState.value = JarvisUiState.Idle
                        voiceEngine.resumeListeningAfterTurn()
                    }
                },
                onFailure = { err ->
                    if (err is InterruptedException) return@launch
                    val msg = err.message ?: "Unknown error communicating with Gemini."
                    dao.insertMessage(
                        ChatMessageEntity(role = "assistant", content = "Error: $msg", persona = persona.name)
                    )
                    _lastResponse.value = msg
                    _uiState.value = JarvisUiState.Error(msg)
                    if (speakReply) {
                        voiceEngine.speakAsPersona(msg, persona)
                    } else {
                        voiceEngine.resumeListeningAfterTurn()
                    }
                }
            )
        }
    }

    private fun greetingForSwitch(target: PersonaId): String {
        return if (target == PersonaId.MAYA) {
            val rotation = configStore.mayaGreetingRotation
            configStore.mayaGreetingRotation = rotation + 1
            PersonaManager.greetingFor(target, rotation)
        } else {
            PersonaManager.greetingFor(target, 0)
        }
    }
}
