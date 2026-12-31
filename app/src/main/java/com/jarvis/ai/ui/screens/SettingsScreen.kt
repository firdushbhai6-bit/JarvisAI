package com.jarvis.ai.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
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
import com.jarvis.ai.ui.JarvisViewModel
import com.jarvis.ai.ui.theme.JarvisAmber
import com.jarvis.ai.ui.theme.JarvisBg
import com.jarvis.ai.ui.theme.JarvisCard
import com.jarvis.ai.ui.theme.JarvisCyan
import com.jarvis.ai.ui.theme.JarvisGreen
import com.jarvis.ai.ui.theme.JarvisMuted
import com.jarvis.ai.ui.theme.JarvisText

@Composable
fun SettingsScreen(
    vm: JarvisViewModel,
    onRequestRuntimePermissions: () -> Unit
) {
    val context = LocalContext.current
    val models by vm.availableModels.collectAsState()
    val apiStatus by vm.apiTestStatus.collectAsState()
    val voices by vm.availableVoices.collectAsState()
    val isAccessibility by vm.isAccessibilityConnected.collectAsState()
    val voiceProfileExists by vm.voiceProfileExists.collectAsState()
    val voiceEnrollmentBusy by vm.voiceEnrollmentBusy.collectAsState()
    val voiceEnrollmentPrompt by vm.voiceEnrollmentPrompt.collectAsState()
    val voiceEnrollmentWaiting by vm.voiceEnrollmentWaiting.collectAsState()
    val voiceEnrollmentRecording by vm.voiceEnrollmentRecording.collectAsState()
    val voiceEnrollmentProgress by vm.voiceEnrollmentProgress.collectAsState()
    val voiceEnrollmentStatus by vm.voiceEnrollmentStatus.collectAsState()

    var apiKey by remember { mutableStateOf(vm.config.geminiApiKey) }
    var showKey by remember { mutableStateOf(false) }
    var selectedModel by remember { mutableStateOf(vm.config.selectedModel) }
    var modelDropdownOpen by remember { mutableStateOf(false) }
    var voiceDropdownOpen by remember { mutableStateOf(false) }

    var systemPrompt by remember { mutableStateOf(vm.config.customSystemPrompt) }
    var temperature by remember { mutableFloatStateOf(vm.config.temperature) }
    var speechSpeed by remember { mutableFloatStateOf(vm.config.speechSpeed) }
    var speechPitch by remember { mutableFloatStateOf(vm.config.speechPitch) }
    var continuousListen by remember { mutableStateOf(vm.config.continuousListening) }
    var wakeWord by remember { mutableStateOf(vm.config.wakeWordEnabled) }
    var bargeIn by remember { mutableStateOf(vm.config.bargeInEnabled) }
    var grounding by remember { mutableStateOf(vm.config.googleSearchGrounding) }
    var language by remember { mutableStateOf(vm.config.preferredLanguage) }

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

        // Voice Identity Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "VOICE IDENTITY & ENROLLMENT",
                color = JarvisCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                if (voiceProfileExists) "Personal voice profile: ENROLLED"
                else "Personal voice profile: NOT ENROLLED",
                color = if (voiceProfileExists) JarvisGreen else JarvisAmber,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                "Enroll your natural voice once. JARVIS stores encrypted speaker embeddings, not your raw enrollment recordings.",
                color = JarvisMuted,
                fontSize = 12.sp
            )

            if (voiceEnrollmentBusy) {
                Text(
                    "Enrollment progress: $voiceEnrollmentProgress / 6",
                    color = JarvisCyan,
                    fontSize = 12.sp
                )
                androidx.compose.material3.LinearProgressIndicator(
                    progress = (voiceEnrollmentProgress / 6f).coerceIn(0f, 1f),
                    modifier = Modifier.fillMaxWidth(),
                    color = JarvisCyan
                )
            }

            if (voiceEnrollmentPrompt.isNotBlank()) {
                Text(
                    "SAMPLE ${voiceEnrollmentProgress + 1} OF 6",
                    color = JarvisAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    voiceEnrollmentPrompt,
                    color = JarvisText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    if (voiceEnrollmentWaiting) "पहले START RECORDING दबाएँ, फिर ऊपर दिया गया वाक्य सामान्य आवाज़ में बोलें।"
                    else if (voiceEnrollmentRecording) "Recording चल रही है — अभी पूरा वाक्य बोलें।"
                    else "अगला sample तैयार हो रहा है।",
                    color = JarvisMuted,
                    fontSize = 12.sp
                )
                if (voiceEnrollmentWaiting) {
                    Button(
                        onClick = { vm.confirmVoiceEnrollmentSample() },
                        enabled = voiceEnrollmentBusy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = JarvisCyan,
                            contentColor = JarvisBg
                        )
                    ) {
                        Text("START RECORDING")
                    }
                } else if (voiceEnrollmentRecording) {
                    Text(
                        "● RECORDING — SPEAK NOW",
                        color = JarvisGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            } else if (!voiceEnrollmentBusy) {
                Button(
                    onClick = { vm.startVoiceEnrollment() },
                    enabled = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = JarvisCyan,
                        contentColor = JarvisBg
                    )
                ) {
                    Text(if (voiceProfileExists) "RE-ENROLL VOICE" else "ENROLL MY VOICE")
                }

                if (ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    Text(
                        "पहले Microphone permission दें।",
                        color = JarvisAmber,
                        fontSize = 12.sp
                    )
                }
            }

            if (voiceEnrollmentStatus.isNotBlank()) {
                Text(
                    voiceEnrollmentStatus,
                    color = JarvisMuted,
                    fontSize = 12.sp
                )
            }

            if (voiceProfileExists && !voiceEnrollmentBusy) {
                OutlinedButton(
                    onClick = { vm.resetVoiceProfile() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("RESET SAVED VOICE PROFILE", color = JarvisAmber)
                }
            }

            Text(
                "Note: Voice similarity is not reliable liveness detection. Keep explicit confirmation for sensitive actions.",
                color = JarvisMuted,
                fontSize = 11.sp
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
