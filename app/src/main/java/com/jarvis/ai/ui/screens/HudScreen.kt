package com.jarvis.ai.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.ai.data.security.ScreenAwarenessMode
import com.jarvis.ai.gemini.JarvisUiState
import com.jarvis.ai.ui.JarvisViewModel
import com.jarvis.ai.ui.components.ArcReactorCore
import com.jarvis.ai.ui.theme.JarvisAmber
import com.jarvis.ai.ui.theme.JarvisBg
import com.jarvis.ai.ui.theme.JarvisCard
import com.jarvis.ai.ui.theme.JarvisCrimson
import com.jarvis.ai.ui.theme.JarvisCyan
import com.jarvis.ai.ui.theme.JarvisMuted
import com.jarvis.ai.ui.theme.JarvisSurface
import com.jarvis.ai.persona.PersonaId
import com.jarvis.ai.ui.theme.JarvisText
import com.jarvis.ai.ui.theme.MayaRose

@Composable
fun HudScreen(vm: JarvisViewModel) {
    val uiState by vm.uiState.collectAsState()
    val isListening by vm.isListening.collectAsState()
    val isSpeaking by vm.isSpeaking.collectAsState()
    val partial by vm.partialTranscript.collectAsState()
    val awarenessMode by vm.awarenessMode.collectAsState()
    val messages by vm.messages.collectAsState()
    val activePersona by vm.activePersona.collectAsState()
    val mayaVoiceWarning by vm.mayaVoiceWarning.collectAsState()
    val isMaya = activePersona == PersonaId.MAYA
    val accent = if (isMaya) MayaRose else JarvisCyan
    // DAO feed is newest-first (fixes the v1 oldest-200 freeze); display oldest -> newest.
    val displayMessages = messages.reversed()

    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisBg)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Top Status Bar + Screen Awareness Indicator
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${if (isMaya) vm.config.mayaAssistantName else vm.config.assistantName} // OPERATOR",
                color = accent,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )
            if (awarenessMode != ScreenAwarenessMode.OFF) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .background(JarvisCrimson.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                        .border(1.dp, JarvisCrimson, RoundedCornerShape(12.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Icon(Icons.Default.Visibility, contentDescription = null, tint = JarvisCrimson)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "SCREEN: ${awarenessMode.label.uppercase()}",
                        color = JarvisCrimson,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Persona switcher (tap = silent switch; voice switch via speech still greets)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PersonaId.entries.forEach { persona ->
                FilterChip(
                    selected = activePersona == persona,
                    onClick = { vm.switchPersona(persona) },
                    label = {
                        Text(
                            text = if (persona == PersonaId.MAYA) vm.config.mayaAssistantName else vm.config.assistantName,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                )
            }
            if (isMaya) {
                Text(
                    text = "माया सुन रही हैं • Maya is listening",
                    color = MayaRose.copy(alpha = 0.85f),
                    fontSize = 10.sp
                )
            }
        }

        if (isMaya && !mayaVoiceWarning.isNullOrBlank()) {
            Text(
                text = mayaVoiceWarning ?: "",
                color = JarvisAmber,
                fontSize = 11.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .background(JarvisAmber.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                    .border(1.dp, JarvisAmber.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .padding(8.dp)
            )
        }

        // Central Arc Reactor + Quick Screen Awareness Chips
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ArcReactorCore(
                isListening = isListening,
                isSpeaking = isSpeaking,
                isThinking = uiState is JarvisUiState.Thinking,
                isScreenWatching = awarenessMode != ScreenAwarenessMode.OFF,
                onClick = { vm.toggleListening() }
            )

            if (partial.isNotBlank()) {
                Text(
                    text = "\"$partial\"",
                    color = JarvisAmber,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            } else if (uiState is JarvisUiState.Thinking) {
                Text(
                    text = (uiState as JarvisUiState.Thinking).status,
                    color = JarvisCyan,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            } else if (isSpeaking) {
                Text(
                    text = "Speaking — just talk to interrupt",
                    color = JarvisAmber,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ScreenAwarenessMode.entries.forEach { mode ->
                    FilterChip(
                        selected = awarenessMode == mode,
                        onClick = { vm.setScreenAwarenessMode(mode) },
                        label = { Text("Screen: ${mode.label}", fontSize = 10.sp) }
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Conversation Feed
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(JarvisSurface, RoundedCornerShape(14.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.2f), RoundedCornerShape(14.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (displayMessages.isEmpty()) {
                item {
                    Text(
                        text = "Tap the Arc Reactor or type below to speak with ${if (isMaya) vm.config.mayaAssistantName else vm.config.assistantName} in English, Hindi, or Hinglish. Say \"माया, मेरी बात सुनो\" or \"Jarvis, switch to Maya\" anytime.",
                        color = JarvisMuted,
                        fontSize = 13.sp
                    )
                }
            }
            items(displayMessages, key = { it.id }) { msg ->
                val isUser = msg.role == "user"
                val isTool = msg.role == "tool"
                val bgColor = when {
                    isUser -> JarvisCyan.copy(alpha = 0.16f)
                    isTool -> JarvisAmber.copy(alpha = 0.10f)
                    else -> JarvisCard
                }
                val labelColor = when {
                    isUser -> JarvisCyan
                    isTool -> JarvisAmber
                    else -> Color(0xFF80D8FF)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bgColor, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Column {
                        Text(
                            text = when {
                                isUser -> "YOU"
                                isTool -> "TOOL: ${msg.toolName ?: "action"}"
                                else -> vm.config.assistantName
                            },
                            color = labelColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(text = msg.content, color = JarvisText, fontSize = 13.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Input Row + Emergency Stop
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = { Text("Ask or command JARVIS...", color = JarvisMuted, fontSize = 13.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = JarvisCyan,
                    unfocusedBorderColor = JarvisCyan.copy(alpha = 0.35f),
                    focusedTextColor = JarvisText,
                    unfocusedTextColor = JarvisText
                ),
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    if (inputText.isNotBlank()) {
                        vm.sendTextMessage(inputText)
                        inputText = ""
                    }
                }
            ) {
                Icon(Icons.Default.Send, contentDescription = "Send", tint = JarvisCyan)
            }
            IconButton(onClick = { vm.toggleListening() }) {
                Icon(
                    Icons.Default.Mic,
                    contentDescription = "Voice",
                    tint = if (isListening) JarvisAmber else JarvisCyan
                )
            }
            IconButton(onClick = { vm.emergencyStop() }) {
                Icon(Icons.Default.Stop, contentDescription = "Jarvis Stop", tint = JarvisCrimson)
            }
        }
    }
}
