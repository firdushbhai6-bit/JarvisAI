package com.jarvis.ai.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.speech.SpeechRecognizer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.jarvis.ai.data.security.AiBackend
import com.jarvis.ai.shizuku.ShizukuStatus
import com.jarvis.ai.shizuku.userMessage
import com.jarvis.ai.persona.MayaVoiceSelector
import com.jarvis.ai.ui.JarvisViewModel
import com.jarvis.ai.ui.theme.JarvisAmber
import com.jarvis.ai.ui.theme.JarvisBg
import com.jarvis.ai.ui.theme.JarvisCard
import com.jarvis.ai.ui.theme.JarvisCyan
import com.jarvis.ai.ui.theme.JarvisGreen
import com.jarvis.ai.ui.theme.JarvisMuted
import com.jarvis.ai.ui.theme.JarvisText
import com.jarvis.ai.ui.theme.MayaCard
import com.jarvis.ai.ui.theme.MayaRose

@Composable
fun SettingsScreen(
    vm: JarvisViewModel,
    onRequestRuntimePermissions: () -> Unit
) {
    val context = LocalContext.current
    val models by vm.availableModels.collectAsState()
    val apiStatus by vm.apiTestStatus.collectAsState()
    val voices by vm.availableVoices.collectAsState()
    val mayaVoices by vm.mayaVoices.collectAsState()
    val mayaVoiceWarning by vm.mayaVoiceWarning.collectAsState()
    val ttsReady by vm.isTtsReady.collectAsState()
    val isAccessibility by vm.isAccessibilityConnected.collectAsState()
    val ollamaModels by vm.ollamaModels.collectAsState()
    val ollamaStatus by vm.ollamaStatus.collectAsState()
    val shizukuStatus by vm.shizukuStatus.collectAsState()
    val shizukuUid by vm.shizukuPrivilegeUid.collectAsState()
    val shizukuMessage by vm.shizukuMessage.collectAsState()
    val permissionSnapshot by vm.permissionSnapshot.collectAsState()

    var apiKey by remember { mutableStateOf(vm.config.geminiApiKey) }
    var showKey by remember { mutableStateOf(false) }
    var selectedModel by remember { mutableStateOf(vm.config.selectedModel) }
    var modelDropdownOpen by remember { mutableStateOf(false) }
    var voiceDropdownOpen by remember { mutableStateOf(false) }

    var systemPrompt by remember { mutableStateOf(vm.config.customSystemPrompt) }
    var temperature by remember { mutableFloatStateOf(vm.config.temperature) }
    var speechSpeed by remember { mutableFloatStateOf(vm.config.speechSpeed) }
    var speechPitch by remember { mutableFloatStateOf(vm.config.speechPitch) }
    var mayaName by remember { mutableStateOf(vm.config.mayaAssistantName) }
    var mayaPrompt by remember { mutableStateOf(vm.config.mayaCustomSystemPrompt) }
    var mayaSpeechSpeed by remember { mutableFloatStateOf(vm.config.mayaSpeechSpeed) }
    var mayaSpeechPitch by remember { mutableFloatStateOf(vm.config.mayaSpeechPitch) }
    var mayaEnDropdownOpen by remember { mutableStateOf(false) }
    var mayaHiDropdownOpen by remember { mutableStateOf(false) }
    var continuousListen by remember { mutableStateOf(vm.config.continuousListening) }
    var wakeWord by remember { mutableStateOf(vm.config.wakeWordEnabled) }
    var bargeIn by remember { mutableStateOf(vm.config.bargeInEnabled) }
    var grounding by remember { mutableStateOf(vm.config.googleSearchGrounding) }
    var language by remember { mutableStateOf(vm.config.preferredLanguage) }
    var aiBackend by remember { mutableStateOf(vm.config.aiBackend) }
    var ollamaUrl by remember { mutableStateOf(vm.config.ollamaServerUrl) }
    var ollamaModel by remember { mutableStateOf(vm.config.ollamaModel) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisBg)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "GEMINI BRAIN & SETTINGS",
            color = JarvisCyan,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.4.sp
        )
        if (!vm.config.isSecureStorageAvailable) {
            Text(
                text = "⚠ " + (vm.config.secureStorageError ?: "Secure encrypted storage is unavailable. Settings will not persist."),
                color = JarvisAmber,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(JarvisAmber.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                    .border(1.dp, JarvisAmber.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .padding(10.dp)
            )
        }


        // Gemini API Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("GOOGLE GEMINI API (ENCRYPTED STORAGE)", color = JarvisCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)

            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("Gemini API Key") },
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    OutlinedButton(onClick = { showKey = !showKey }) {
                        Text(if (showKey) "Hide" else "Show", fontSize = 11.sp)
                    }
                },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = JarvisCyan,
                    unfocusedBorderColor = JarvisCyan.copy(alpha = 0.35f),
                    focusedTextColor = JarvisText,
                    unfocusedTextColor = JarvisText
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Box {
                OutlinedButton(
                    onClick = { modelDropdownOpen = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Model: $selectedModel")
                }
                DropdownMenu(
                    expanded = modelDropdownOpen,
                    onDismissRequest = { modelDropdownOpen = false }
                ) {
                    models.forEach { m ->
                        DropdownMenuItem(
                            text = { Text("${m.displayName} (${m.name})") },
                            onClick = {
                                selectedModel = m.name
                                vm.config.selectedModel = m.name
                                modelDropdownOpen = false
                            }
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.saveAndTestApiKey(apiKey, selectedModel) },
                    colors = ButtonDefaults.buttonColors(containerColor = JarvisCyan, contentColor = JarvisBg),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save & Test Key", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = {
                        vm.config.geminiApiKey = apiKey
                        vm.fetchModels()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Fetch Live Models", fontSize = 12.sp)
                }
            }

            if (apiStatus.isNotBlank()) {
                Text(apiStatus, color = JarvisAmber, fontSize = 12.sp)
            }

            Text("Temperature: ${String.format("%.2f", temperature)}", color = JarvisText, fontSize = 12.sp)
            Slider(
                value = temperature,
                onValueChange = {
                    temperature = it
                    vm.config.temperature = it
                },
                valueRange = 0f..1.5f
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Google Search Grounding (Research)", color = JarvisText, fontSize = 13.sp)
                Switch(checked = grounding, onCheckedChange = {
                    grounding = it
                    vm.config.googleSearchGrounding = it
                })
            }

            OutlinedTextField(
                value = systemPrompt,
                onValueChange = {
                    systemPrompt = it
                    vm.config.customSystemPrompt = it
                },
                label = { Text("JARVIS Behavior / System Prompt") },
                minLines = 3,
                maxLines = 5,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = JarvisCyan,
                    unfocusedBorderColor = JarvisCyan.copy(alpha = 0.35f),
                    focusedTextColor = JarvisText,
                    unfocusedTextColor = JarvisText
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        // AI Backend (Gemini default / Ollama local) — Ollama is a separate
        // service module; choosing it never changes Gemini settings above.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("AI BACKEND — GEMINI OR LOCAL OLLAMA", color = JarvisCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(
                "Gemini (default) runs the full assistant: tools, Gmail, the payments confirmation gate and research. " +
                    "Ollama runs on YOUR computer/server and is conversation-only in this app — phone actions need Gemini. " +
                    "No model is hard-coded: you pick the server and the model.",
                color = JarvisMuted, fontSize = 12.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        aiBackend = AiBackend.GEMINI
                        vm.setAiBackend(AiBackend.GEMINI)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = JarvisCyan, contentColor = JarvisBg
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (aiBackend == AiBackend.GEMINI) "✓ Gemini (default)" else "Gemini (default)",
                        fontSize = 11.sp
                    )
                }
                OutlinedButton(
                    onClick = {
                        aiBackend = AiBackend.OLLAMA
                        vm.setAiBackend(AiBackend.OLLAMA)
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (aiBackend == AiBackend.OLLAMA) "✓ Ollama (local)" else "Ollama (local)",
                        fontSize = 11.sp
                    )
                }
            }
            OutlinedTextField(
                value = ollamaUrl,
                onValueChange = { ollamaUrl = it },
                label = { Text("Ollama server URL") },
                placeholder = { Text("http://192.168.1.10:11434") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = JarvisCyan,
                    unfocusedBorderColor = JarvisCyan.copy(alpha = 0.35f),
                    focusedTextColor = JarvisText,
                    unfocusedTextColor = JarvisText
                ),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = ollamaModel,
                onValueChange = { ollamaModel = it },
                label = { Text("Ollama model name") },
                placeholder = { Text("e.g. llama3.2 — tap Fetch models to list yours") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = JarvisCyan,
                    unfocusedBorderColor = JarvisCyan.copy(alpha = 0.35f),
                    focusedTextColor = JarvisText,
                    unfocusedTextColor = JarvisText
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.fetchOllamaModels(ollamaUrl) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Fetch models", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { vm.testOllamaConnection(ollamaUrl) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Test connection", fontSize = 12.sp)
                }
            }
            if (ollamaModels.isNotEmpty()) {
                Text("Models on your server (tap to select):", color = JarvisMuted, fontSize = 11.sp)
                ollamaModels.take(12).forEach { name ->
                    OutlinedButton(
                        onClick = { ollamaModel = name },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (name == ollamaModel.trim()) "✓ $name" else name, fontSize = 11.sp)
                    }
                }
            }
            Button(
                onClick = { vm.saveOllamaSettings(ollamaUrl, ollamaModel) },
                colors = ButtonDefaults.buttonColors(containerColor = JarvisCyan, contentColor = JarvisBg),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save Ollama settings", fontSize = 12.sp)
            }
            if (ollamaStatus.isNotBlank()) {
                Text(ollamaStatus, color = JarvisAmber, fontSize = 12.sp)
            }
            Text(
                "Setup: install Ollama on your PC, pull a model (ollama pull <name>), " +
                    "allow network access (OLLAMA_HOST=0.0.0.0:11434), then enter the PC's " +
                    "Wi-Fi address above. Full steps: docs/OLLAMA_SETUP.md in the project repo. " +
                    "Use only on a trusted home network — a local server address is plain HTTP.",
                color = JarvisMuted, fontSize = 11.sp
            )
        }

        // Shizuku (optional) -- official connection status + permission only.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("SHIZUKU (OPTIONAL, ADVANCED)", color = JarvisCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(
                shizukuStatus.userMessage() +
                    (if (shizukuStatus == ShizukuStatus.READY && shizukuUid != null) {
                        " Privilege uid: $shizukuUid (0=root, 2000=ADB)."
                    } else {
                        ""
                    }),
                color = JarvisText, fontSize = 12.sp
            )
            if (shizukuMessage.isNotBlank()) {
                Text(shizukuMessage, color = JarvisAmber, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.refreshShizukuStatus() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Refresh status", fontSize = 12.sp)
                }
                Button(
                    onClick = { vm.requestShizukuPermission() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Grant permission", fontSize = 12.sp)
                }
            }
            Text(
                "Shizuku now powers a small allowlist of verified privileged actions (Wi-Fi/Bluetooth/airplane/" +
                    "mobile-data/location/dark-mode/battery-saver/screen-timeout toggles, force-stop, " +
                    "clear-data) with fixed templates only \u2014 no arbitrary shell commands, ever. " +
                    "Shizuku must be started manually by you in its own app and JARVIS granted " +
                    "permission; JARVIS works fully without it. Setup: docs/SHIZUKU_SETUP.md and " +
                    "docs/PHONE_CONTROL.md in the project repo.",
                color = JarvisMuted, fontSize = 11.sp
            )
        }

        // Phone control & permissions -- live snapshot + official settings guides.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("PHONE CONTROL & PERMISSIONS", color = JarvisCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(
                com.jarvis.ai.automation.PermissionStatusManager.summaryText(permissionSnapshot),
                color = JarvisText,
                fontSize = 11.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.refreshPermissionStatus() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Refresh", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { vm.openPermissionGuide("app_permissions") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("App permissions", fontSize = 12.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.openPermissionGuide("accessibility") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Accessibility", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { vm.openPermissionGuide("notification_access") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Notifications", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { vm.openPermissionGuide("all_files") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("All files", fontSize = 12.sp)
                }
            }
            Text(
                "Voice works hands-free for every granted capability. Missing items above open " +
                    "their exact Android settings screen \u2014 nothing is granted silently. " +
                    "Details: docs/PHONE_CONTROL.md in the project repo.",
                color = JarvisMuted,
                fontSize = 11.sp
            )
        }

        // Gmail Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("GMAIL", color = JarvisCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            val gmailState by vm.gmailState.collectAsState()
            Text(
                when (gmailState.connection) {
                    com.jarvis.ai.gmail.GmailConnectionState.NOT_CONFIGURED ->
                        "Gmail OAuth client ID इस build में configured नहीं है — connect के लिए developer को google_oauth_client_id सेट करना होगा।"
                    com.jarvis.ai.gmail.GmailConnectionState.DISCONNECTED ->
                        "Gmail connected नहीं है। Connect दबाकर Google login करें।"
                    com.jarvis.ai.gmail.GmailConnectionState.CONNECTED ->
                        "Connected: ${gmailState.accountEmail ?: "account"}"
                },
                color = JarvisText, fontSize = 13.sp
            )
            gmailState.message?.let {
                Text(it, color = JarvisAmber, fontSize = 12.sp)
            }
            Text(
                "JARVIS/MAYA emails पढ़ सकते हैं और reply draft तैयार कर सकते हैं — लेकिन reply तभी भेजा जाएगा जब आप बोलकर approval देंगे। Gmail password ऐप में कभी store नहीं होता; tokens encrypted रहते हैं।",
                color = JarvisMuted, fontSize = 12.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.connectGmail(context) }) {
                    Text("Connect Gmail", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { vm.disconnectGmail() }) {
                    Text("Disconnect", fontSize = 12.sp)
                }
            }
        }

        // Voice & Barge-in Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("VOICE, HINDI/HINGLISH & BARGE-IN", color = JarvisCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("auto" to "Auto/Hinglish", "en-IN" to "English", "hi-IN" to "Hindi").forEach { (code, label) ->
                    OutlinedButton(
                        onClick = {
                            language = code
                            vm.config.preferredLanguage = code
                            vm.applyTtsSettings()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            label,
                            color = if (language == code) JarvisCyan else JarvisMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Real-Time Voice Interruption (Barge-In)", color = JarvisText, fontSize = 13.sp)
                Switch(checked = bargeIn, onCheckedChange = {
                    bargeIn = it
                    vm.config.bargeInEnabled = it
                })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Continuous Listening Loop", color = JarvisText, fontSize = 13.sp)
                Switch(checked = continuousListen, onCheckedChange = {
                    continuousListen = it
                    vm.config.continuousListening = it
                })
            }

            var bgVoice by remember { mutableStateOf(vm.config.backgroundVoiceEnabled) }
            var wakeStandby by remember { mutableStateOf(vm.config.wakeWordStandbyInBackground) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Background Voice Service (Foreground Mic)", color = JarvisText, fontSize = 13.sp)
                Switch(checked = bgVoice, onCheckedChange = {
                    bgVoice = it
                    vm.setBackgroundVoiceEnabled(it)
                })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Require 'Hey Jarvis' in Background", color = JarvisText, fontSize = 13.sp)
                Switch(checked = wakeStandby, onCheckedChange = {
                    wakeStandby = it
                    vm.config.wakeWordStandbyInBackground = it
                })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Wake Word ('Hey Jarvis')", color = JarvisText, fontSize = 13.sp)
                Switch(checked = wakeWord, onCheckedChange = {
                    wakeWord = it
                    vm.config.wakeWordEnabled = it
                })
            }

            Text("Speech Speed: ${String.format("%.2fx", speechSpeed)}", color = JarvisText, fontSize = 12.sp)
            Slider(
                value = speechSpeed,
                onValueChange = {
                    speechSpeed = it
                    vm.config.speechSpeed = it
                    vm.applyTtsSettings()
                },
                valueRange = 0.6f..1.8f
            )

            Text("Voice Pitch: ${String.format("%.2f", speechPitch)}", color = JarvisText, fontSize = 12.sp)
            Slider(
                value = speechPitch,
                onValueChange = {
                    speechPitch = it
                    vm.config.speechPitch = it
                    vm.applyTtsSettings()
                },
                valueRange = 0.6f..1.4f
            )

            if (voices.isNotEmpty()) {
                Box {
                    OutlinedButton(
                        onClick = { voiceDropdownOpen = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("TTS Voice: ${vm.config.selectedVoiceName.ifBlank { "System Default" }}")
                    }
                    DropdownMenu(
                        expanded = voiceDropdownOpen,
                        onDismissRequest = { voiceDropdownOpen = false }
                    ) {
                        voices.take(15).forEach { v ->
                            DropdownMenuItem(
                                text = { Text("${v.locale} • ${v.name}") },
                                onClick = {
                                    vm.config.selectedVoiceName = v.name
                                    vm.applyTtsSettings()
                                    voiceDropdownOpen = false
                                }
                            )
                        }
                    }
                }
            }
        }

        // MAYA Voice & Identity Card (additive — JARVIS voice settings above are untouched)
        val mayaEnVoices = MayaVoiceSelector.candidatesForLanguage(mayaVoices, "en")
        val mayaHiVoices = MayaVoiceSelector.candidatesForLanguage(mayaVoices, "hi")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MayaCard, RoundedCornerShape(12.dp))
                .border(1.dp, MayaRose.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "MAYA — VOICE & IDENTITY",
                color = MayaRose,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )
            Text(
                text = "Pick MAYA's own female voice and tap it to hear a preview. " +
                    "Android does not label voice gender, so audition each one — MAYA never " +
                    "speaks in JARVIS's voice, and her pitch control is only for naturalness, " +
                    "never to fake a female voice.",
                color = JarvisMuted,
                fontSize = 11.sp
            )

            if (mayaVoices.isEmpty()) {
                Text(
                    text = "⚠ No installed English/Hindi voices detected yet. Install a voice pack " +
                        "in Android Settings → Accessibility → Text-to-speech output, then tap Refresh.",
                    color = JarvisAmber,
                    fontSize = 12.sp
                )
            }
            if (!mayaVoiceWarning.isNullOrBlank()) {
                Text(
                    text = "⚠ $mayaVoiceWarning",
                    color = JarvisAmber,
                    fontSize = 12.sp
                )
            }

            OutlinedButton(onClick = { vm.refreshMayaVoices() }, modifier = Modifier.fillMaxWidth()) {
                Text("Refresh installed voices")
            }

            // English voice picker
            if (mayaEnVoices.isEmpty()) {
                Text("English voice: none installed", color = JarvisMuted, fontSize = 12.sp)
            } else {
                Box {
                    OutlinedButton(
                        onClick = { mayaEnDropdownOpen = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "MAYA English voice: " +
                                vm.config.mayaSelectedVoiceNameEn.ifBlank { "Tap to audition & pick" },
                            color = MayaRose,
                            fontSize = 12.sp
                        )
                    }
                    DropdownMenu(
                        expanded = mayaEnDropdownOpen,
                        onDismissRequest = { mayaEnDropdownOpen = false }
                    ) {
                        mayaEnVoices.forEach { v ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "${v.name} (${v.languageTag})" +
                                            if (v.requiresNetwork) " • 🌐 Network required" else " • Offline ✓" +
                                            if (v.nameHint.isNotBlank()) " • hint: ${v.nameHint}" else ""
                                    )
                                },
                                onClick = {
                                    vm.selectMayaVoice("en", v.name)
                                    vm.previewMayaVoice(v.name, "en")
                                    mayaEnDropdownOpen = false
                                }
                            )
                        }
                    }
                }
            }

            // Hindi voice picker
            if (mayaHiVoices.isEmpty()) {
                Text("Hindi voice: none installed", color = JarvisMuted, fontSize = 12.sp)
            } else {
                Box {
                    OutlinedButton(
                        onClick = { mayaHiDropdownOpen = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "MAYA हिन्दी आवाज़: " +
                                vm.config.mayaSelectedVoiceNameHi.ifBlank { "सुनने के लिए टैप करें" },
                            color = MayaRose,
                            fontSize = 12.sp
                        )
                    }
                    DropdownMenu(
                        expanded = mayaHiDropdownOpen,
                        onDismissRequest = { mayaHiDropdownOpen = false }
                    ) {
                        mayaHiVoices.forEach { v ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "${v.name} (${v.languageTag})" +
                                            if (v.requiresNetwork) " • 🌐 Network required" else " • Offline ✓" +
                                            if (v.nameHint.isNotBlank()) " • hint: ${v.nameHint}" else ""
                                    )
                                },
                                onClick = {
                                    vm.selectMayaVoice("hi", v.name)
                                    vm.previewMayaVoice(v.name, "hi")
                                    mayaHiDropdownOpen = false
                                }
                            )
                        }
                    }
                }
            }

            Text("MAYA Speech Speed: ${String.format("%.2fx", mayaSpeechSpeed)}", color = JarvisText, fontSize = 12.sp)
            Slider(
                value = mayaSpeechSpeed,
                onValueChange = {
                    mayaSpeechSpeed = it
                    vm.config.mayaSpeechSpeed = it
                },
                valueRange = 0.6f..1.8f
            )

            Text("MAYA Voice Pitch: ${String.format("%.2f", mayaSpeechPitch)}", color = JarvisText, fontSize = 12.sp)
            Slider(
                value = mayaSpeechPitch,
                onValueChange = {
                    mayaSpeechPitch = it
                    vm.config.mayaSpeechPitch = it
                },
                valueRange = 0.6f..1.4f
            )

            OutlinedTextField(
                value = mayaName,
                onValueChange = {
                    mayaName = it
                    vm.config.mayaAssistantName = it
                },
                label = { Text("MAYA display name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MayaRose,
                    unfocusedBorderColor = MayaRose.copy(alpha = 0.4f),
                    focusedTextColor = JarvisText,
                    unfocusedTextColor = JarvisText
                )
            )

            OutlinedTextField(
                value = mayaPrompt,
                onValueChange = {
                    mayaPrompt = it
                    vm.config.mayaCustomSystemPrompt = it
                },
                label = { Text("MAYA custom system prompt (blank = default warm persona)") },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MayaRose,
                    unfocusedBorderColor = MayaRose.copy(alpha = 0.4f),
                    focusedTextColor = JarvisText,
                    unfocusedTextColor = JarvisText
                )
            )
        }

        // Permissions Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("PERMISSIONS & SECURITY", color = JarvisCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)

            val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val contactsOk = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
            val callOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val overlayOk = Settings.canDrawOverlays(context)
            val writeOk = Settings.System.canWrite(context)

            PermRow("Microphone (Voice & Barge-In)", micOk)
            PermRow("Speech Recognition Service", SpeechRecognizer.isRecognitionAvailable(context))
            PermRow("Text-to-Speech Engine Ready", ttsReady)
            PermRow("Contacts & Direct Calling", contactsOk && callOk)
            PermRow("Display Over Other Apps (Floating HUD)", overlayOk)
            PermRow("Accessibility Service (Screen & App Control)", isAccessibility)
            PermRow("Modify System Settings (Brightness)", writeOk)
            PermRow("Battery Optimization Exempt (Background)", vm.isIgnoringBatteryOptimizations())

            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onRequestRuntimePermissions,
                colors = ButtonDefaults.buttonColors(containerColor = JarvisCyan, contentColor = JarvisBg),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Grant Runtime Permissions", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = { vm.requestIgnoreBatteryOptimizations() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Disable Battery Optimization (Recommended)", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open Overlay Permission", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun PermRow(label: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = JarvisText, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(
            if (granted) "GRANTED" else "MISSING",
            color = if (granted) JarvisGreen else JarvisAmber,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
