package com.jarvis.ai.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import com.jarvis.ai.R
import com.jarvis.ai.data.db.ChatMessageEntity
import com.jarvis.ai.data.security.ScreenAwarenessMode
import com.jarvis.ai.gemini.JarvisUiState
import com.jarvis.ai.persona.PersonaId
import com.jarvis.ai.ui.JarvisViewModel
import com.jarvis.ai.ui.components.AiAvatar
import com.jarvis.ai.ui.components.EnergyCoreBackdrop
import com.jarvis.ai.ui.components.AvatarState
import com.jarvis.ai.ui.components.avatarStateFor
import com.jarvis.ai.ui.components.avatarStateLabel
import com.jarvis.ai.ui.components.useTwoColumnLayout
import com.jarvis.ai.ui.theme.JarvisAmber
import com.jarvis.ai.ui.theme.JarvisBg
import com.jarvis.ai.ui.theme.JarvisCard
import com.jarvis.ai.ui.theme.JarvisCrimson
import com.jarvis.ai.ui.theme.JarvisCyan
import com.jarvis.ai.ui.theme.JarvisGreen
import com.jarvis.ai.ui.theme.JarvisMuted
import com.jarvis.ai.ui.theme.JarvisSurface
import com.jarvis.ai.ui.theme.JarvisText
import com.jarvis.ai.ui.theme.MayaBg
import com.jarvis.ai.ui.theme.MayaCard
import com.jarvis.ai.ui.theme.MayaRose
import com.jarvis.ai.ui.theme.MayaSurface

/**
 * JARVIS + MAYA operator dashboard.
 *
 * Portrait phones: stacked panels (avatar → activity → system strip →
 * conversation → input). Wide/landscape screens: two columns (AI + system
 * on the left; activity, conversation and input on the right). All existing
 * controls (mic toggle, emergency stop, screen-awareness modes, text input,
 * persona switcher) are preserved and wired to the same ViewModel calls.
 */
@Composable
fun HudScreen(vm: JarvisViewModel) {
    val uiState by vm.uiState.collectAsState()
    val isListening by vm.isListening.collectAsState()
    val isSpeaking by vm.isSpeaking.collectAsState()
    val isListeningWanted by vm.isListeningWanted.collectAsState()
    val isUserSpeaking by vm.isUserSpeaking.collectAsState()
    val partial by vm.partialTranscript.collectAsState()
    val awarenessMode by vm.awarenessMode.collectAsState()
    val messages by vm.messages.collectAsState()
    val activePersona by vm.activePersona.collectAsState()
    val mayaVoiceWarning by vm.mayaVoiceWarning.collectAsState()
    val isAccessibility by vm.isAccessibilityConnected.collectAsState()
    val isFloating by vm.isFloatingActive.collectAsState()
    val isBackgroundLoop by vm.isBackgroundLoopActive.collectAsState()
    val pendingConfirmation by vm.pendingConfirmation.collectAsState()
    val jarvisMemories by vm.jarvisMemories.collectAsState()
    val mayaMemories by vm.mayaMemories.collectAsState()
    val gmailState by vm.gmailState.collectAsState()
    val skillStatuses by vm.skillStatuses.collectAsState()
    val serverStatus by vm.serverStatus.collectAsState()
    val serverStatusOk by vm.serverStatusOk.collectAsState()
    // Skill statuses depend on live device state (permissions/services);
    // re-resolve whenever the lobby becomes visible.
    LaunchedEffect(Unit) { vm.refreshSkills() }

    val isMaya = activePersona == PersonaId.MAYA
    val personaName = if (isMaya) vm.config.mayaAssistantName else vm.config.assistantName
    val accent = if (isMaya) MayaRose else JarvisCyan
    val bg = if (isMaya) MayaBg else JarvisBg
    // Session rotations (silence timeouts) keep the armed state: the
    // avatar stays in LISTENING while the one shared pipeline is armed.
    val avatarState = avatarStateFor(isListening || isListeningWanted, isSpeaking, uiState)

    // DAO feed is newest-first (fixes the v1 oldest-200 freeze); display oldest -> newest.
    // Remembered: messages is the full unbounded history and this body
    // recomposes on every partial-transcript tick; reversing/scanning the
    // whole list per recomposition caused visible open/scroll lag.
    val displayMessages = remember(messages) { messages.reversed() }
    val lastTool = remember(displayMessages) { displayMessages.lastOrNull { it.role == "tool" } }

    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    var prevMessageCount by remember { mutableStateOf(0) }
    LaunchedEffect(messages.size) {
        val prev = prevMessageCount
        prevMessageCount = messages.size
        if (messages.isNotEmpty()) {
            // Initial load / persona switch: jump instantly. Animating
            // across a long history on open caused visible lag/jank.
            if (prev == 0 || kotlin.math.abs(messages.size - prev) > 3) {
                listState.scrollToItem(messages.size - 1)
            } else {
                listState.animateScrollToItem(messages.size - 1)
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        val twoColumn = useTwoColumnLayout(maxWidth.value, maxHeight.value)

        @Composable
        fun header() {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(if (isMaya) MayaCard else JarvisCard)
                            .border(1.5.dp, accent, CircleShape)
                    ) {
                        Image(
                            painter = painterResource(
                                if (isMaya) R.drawable.ic_maya_logo else R.drawable.ic_jarvis_logo
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "JARVIS AI",
                            color = accent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp,
                            style = androidx.compose.ui.text.TextStyle(
                                shadow = androidx.compose.ui.graphics.Shadow(
                                    color = accent,
                                    blurRadius = 14f
                                )
                            )
                        )
                        Text(
                            text = "$personaName • ${avatarStateLabel(avatarState)}",
                            color = JarvisMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                }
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
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.85f),
                            selectedLabelColor = Color.White
                        ),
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
        }

        @Composable
        fun awarenessRow() {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("SCREEN", color = JarvisMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                ScreenAwarenessMode.entries.forEach { mode ->
                    FilterChip(
                        selected = awarenessMode == mode,
                        onClick = { vm.setScreenAwarenessMode(mode) },
                        label = { Text("Screen: ${mode.label}", fontSize = 10.sp) }
                    )
                }
            }
        }

        @Composable
        fun skillsStrip() {
            DashboardPanel(title = "SKILLS", accent = accent, isMaya = isMaya, compact = true) {
                if (skillStatuses.isEmpty()) {
                    Text("Checking device capabilities…", color = JarvisMuted, fontSize = 11.sp)
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(skillStatuses, key = { it.first.id }) { (skill, status) ->
                            val ready = status == com.jarvis.ai.skills.SkillStatus.READY
                            val statusColor = when (status) {
                                com.jarvis.ai.skills.SkillStatus.READY -> JarvisGreen
                                com.jarvis.ai.skills.SkillStatus.UNAVAILABLE -> JarvisMuted
                                else -> JarvisAmber
                            }
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isMaya) MayaCard else JarvisCard)
                                    .border(1.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                                    .clickable(enabled = !ready) { vm.openSkillSettings(skill) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusDot(on = ready)
                                Spacer(Modifier.width(4.dp))
                                Text(skill.title, color = JarvisText, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Spacer(Modifier.width(4.dp))
                                Text(status.label, color = statusColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        @Composable
        fun avatarPanel(compact: Boolean, mini: Boolean = false) {
            // Responsive core sizing: the visualization derives from the
            // panel's ACTUAL available width/height -- never a fixed dp
            // larger than the column it sits in (the old zoom/overflow bug).
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val byWidth = maxWidth.value * 0.44f
                val byHeight =
                    if (maxHeight != androidx.compose.ui.unit.Dp.Infinity) maxHeight.value * 0.62f else byWidth
                val avatarDp =
                    minOf(byWidth, byHeight, if (mini) 150f else 176f).coerceIn(88f, 176f)
                val backdropDp = avatarDp * 1.32f
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Persona switching visual: the active persona's logo
                // cross-fades/scales in above the core whenever the active
                // persona changes (voice handoff or chip tap).
                AnimatedContent(
                    targetState = activePersona,
                    transitionSpec = {
                        (fadeIn() + scaleIn(initialScale = 0.85f)) togetherWith fadeOut()
                    },
                    label = "persona_logo"
                ) { persona ->
                    Image(
                        painter = painterResource(
                            if (persona == PersonaId.MAYA) R.drawable.ic_maya_logo
                            else R.drawable.ic_jarvis_logo
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(if (mini) 26.dp else 34.dp)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Box(contentAlignment = Alignment.Center) {
                    EnergyCoreBackdrop(
                        state = avatarState,
                        accent = accent,
                        modifier = Modifier.size(backdropDp.dp)
                    )
                    AiAvatar(
                        persona = activePersona,
                        state = avatarState,
                        onClick = { vm.toggleListening() },
                        size = avatarDp.dp
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        partial.isNotBlank() -> "\"$partial\""
                        uiState is JarvisUiState.Thinking -> (uiState as JarvisUiState.Thinking).status
                        avatarState == AvatarState.SPEAKING -> "Speaking — just talk to interrupt"
                        avatarState == AvatarState.ERROR -> (uiState as JarvisUiState.Error).message
                        isMaya -> "माया तैयार है • Maya is ready — tap the avatar to talk"
                        else -> "Tap the avatar to talk"
                    },
                    color = when (avatarState) {
                        AvatarState.ERROR -> JarvisCrimson
                        AvatarState.SPEAKING, AvatarState.LISTENING -> JarvisAmber
                        else -> accent
                    },
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
            }
        }

        @Composable
        fun activityPanel() {
            DashboardPanel(title = "LIVE ACTIVITY", accent = accent, isMaya = isMaya, compact = true) {
                // Voice-first: pending actions ask by VOICE only -- this is a
                // passive status banner, deliberately without buttons.
                pendingConfirmation?.let { pending ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .background(JarvisAmber.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                            .border(1.dp, JarvisAmber.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = "बोलकर पुष्टि करें — अभी कुछ नहीं चला है:",
                            color = JarvisAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = pending.summary,
                            color = JarvisText,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                        Text(
                            text = if (pending.kind.name.startsWith("FINANCIAL")) {
                                "पैसों वाला काम है — दो बार “हाँ” बोलना होगा।"
                            } else {
                                "“हाँ” कहें तो होगा, “नहीं” कहें तो रद्द।"
                            },
                            color = JarvisMuted,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
                val (headline, detail, headlineColor) = activityTexts(
                    avatarState = avatarState,
                    uiState = uiState,
                    partial = partial,
                    lastTool = lastTool,
                    personaName = personaName,
                    isUserSpeaking = isUserSpeaking
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(headlineColor)
                    )
                    Text(
                        text = headline,
                        color = headlineColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
                if (detail.isNotBlank()) {
                    Text(
                        text = detail,
                        color = JarvisText,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        @Composable
        fun systemPanel(vertical: Boolean) {
            val items = listOf(
                // Green only while the recognizer is actually live; an armed
                // background loop between sessions is standby, not listening.
                Triple(
                    "MIC",
                    when {
                        isSpeaking -> "Assistant speaking"
                        isUserSpeaking -> "Hearing you"
                        isListeningWanted -> "Listening"
                        else -> "Off"
                    },
                    isListeningWanted && !isSpeaking
                ),
                Triple("SCREEN", awarenessMode.label, awarenessMode != ScreenAwarenessMode.OFF),
                Triple("ACCESS", if (isAccessibility) "Connected" else "Off", isAccessibility),
                Triple("FLOAT", if (isFloating) "Active" else "Off", isFloating),
                Triple("SERVER", serverStatus, serverStatusOk)
            )
            if (vertical) {
                DashboardPanel(title = "SYSTEM STATUS", accent = accent, isMaya = isMaya) {
                    items.forEach { (label, value, on) ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusDot(on = on)
                                Spacer(Modifier.width(8.dp))
                                Text(label, color = JarvisMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                value,
                                color = if (on) JarvisGreen else JarvisMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items.forEach { (label, value, on) ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .background(if (isMaya) MayaCard else JarvisCard, RoundedCornerShape(10.dp))
                                .border(1.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                                .padding(7.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusDot(on = on)
                                Spacer(Modifier.width(4.dp))
                                Text(label, color = JarvisMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                text = value,
                                color = if (on) JarvisGreen else JarvisMuted,
                                fontSize = 10.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        @Composable
        fun memoryStatusRow() {
            val defaultAssistantReady = skillStatuses.firstOrNull {
                it.first.id == "default_assistant"
            }?.second == com.jarvis.ai.skills.SkillStatus.READY
            val gmailConnected =
                gmailState.connection == com.jarvis.ai.gmail.GmailConnectionState.CONNECTED
            @Composable
            fun miniCard(label: String, value: String, on: Boolean, modifier: Modifier) {
                Column(
                    modifier = modifier
                        .background(if (isMaya) MayaCard else JarvisCard, RoundedCornerShape(10.dp))
                        .border(1.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                        .padding(7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(on = on)
                        Spacer(Modifier.width(4.dp))
                        Text(label, color = JarvisMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Text(
                        text = value,
                        color = if (on) JarvisGreen else JarvisMuted,
                        fontSize = 10.sp,
                        maxLines = 1
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
            miniCard("JARVIS MEMORY", "${jarvisMemories.size} facts", jarvisMemories.isNotEmpty(), Modifier.weight(1f))
            miniCard("MAYA MEMORY", "${mayaMemories.size} facts", mayaMemories.isNotEmpty(), Modifier.weight(1f))
            miniCard("GMAIL", if (gmailConnected) "Connected" else "Off", gmailConnected, Modifier.weight(1f))
            miniCard("ASSISTANT", if (defaultAssistantReady) "Default" else "Check skills", defaultAssistantReady, Modifier.weight(1f))
            }
        }

        @Composable
        fun aiControlsRow() {
            val aiOn = isListening || isBackgroundLoop || isListeningWanted
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { vm.toggleListening() },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (aiOn) JarvisCrimson else accent,
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        if (aiOn) "Stop AI" else "Start AI",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = {
                        vm.toggleFloatingAssistant()
                        vm.refreshSkills()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isFloating) "Stop floating" else "Show floating", fontSize = 12.sp)
                }
            }
        }

        @Composable
        fun skillsPanel(modifier: Modifier) {
            DashboardPanel(title = "SKILLS & PERMISSIONS", accent = accent, isMaya = isMaya) {
                if (skillStatuses.isEmpty()) {
                    Text("Checking device capabilities…", color = JarvisMuted, fontSize = 11.sp)
                } else {
                    LazyColumn(modifier = modifier.fillMaxWidth()) {
                        items(skillStatuses, key = { it.first.id }) { (skill, status) ->
                            val ready = status == com.jarvis.ai.skills.SkillStatus.READY
                            val statusColor = when (status) {
                                com.jarvis.ai.skills.SkillStatus.READY -> JarvisGreen
                                com.jarvis.ai.skills.SkillStatus.UNAVAILABLE -> JarvisMuted
                                else -> JarvisAmber
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !ready) { vm.openSkillSettings(skill) }
                                    .padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusDot(on = ready)
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(skill.title, color = JarvisText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        skill.description +
                                            (skill.permissionLabel?.let { " • $it" } ?: "") +
                                            " • ${skill.confirmation.label}",
                                        color = JarvisMuted, fontSize = 9.sp
                                    )
                                }
                                Text(status.label, color = statusColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        @Composable
        fun conversationPanel(modifier: Modifier) {
            LazyColumn(
                state = listState,
                modifier = modifier
                    .fillMaxWidth()
                    .background(if (isMaya) MayaSurface else JarvisSurface, RoundedCornerShape(14.dp))
                    .border(1.dp, accent.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (displayMessages.isEmpty()) {
                    item {
                        Text(
                            text = "Tap the avatar or type below to speak with $personaName in English, Hindi, or Hinglish. Say \"माया, मेरी बात सुनो\" or \"Jarvis, switch to Maya\" anytime.",
                            color = JarvisMuted,
                            fontSize = 13.sp
                        )
                    }
                }
                items(displayMessages, key = { it.id }) { msg ->
                    val isUser = msg.role == "user"
                    val isTool = msg.role == "tool"
                    val msgIsMaya = msg.persona == PersonaId.MAYA.name
                    val personaAccent = if (msgIsMaya) MayaRose else JarvisCyan
                    val bgColor = when {
                        isUser -> accent.copy(alpha = 0.16f)
                        isTool -> JarvisAmber.copy(alpha = 0.10f)
                        else -> if (msgIsMaya) MayaCard else JarvisCard
                    }
                    val labelColor = when {
                        isUser -> accent
                        isTool -> JarvisAmber
                        else -> personaAccent
                    }
                    val label = when {
                        isUser -> "YOU"
                        isTool -> "TOOL: ${msg.toolName ?: "action"}"
                        else -> if (msgIsMaya) vm.config.mayaAssistantName else vm.config.assistantName
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bgColor, RoundedCornerShape(10.dp))
                            .padding(10.dp)
                    ) {
                        Column {
                            Text(
                                text = label,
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
        }

        @Composable
        fun inputRow() {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            "Ask or command $personaName...",
                            color = JarvisMuted,
                            fontSize = 13.sp
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accent,
                        unfocusedBorderColor = accent.copy(alpha = 0.35f),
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
                    Icon(Icons.Default.Send, contentDescription = "Send", tint = accent)
                }
                IconButton(onClick = { vm.toggleListening() }) {
                    Icon(
                        Icons.Default.Mic,
                        contentDescription = "Voice",
                        tint = if (isListening) JarvisAmber else accent
                    )
                }
                IconButton(onClick = { vm.emergencyStop() }) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop", tint = JarvisCrimson)
                }
            }
        }

        if (twoColumn) {
            Column(Modifier.fillMaxSize()) {
                header()
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(0.85f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        DashboardPanel(title = "$personaName CORE", accent = accent, isMaya = isMaya) {
                            avatarPanel(compact = false)
                            Spacer(Modifier.height(6.dp))
                            awarenessRow()
                        }
                        systemPanel(vertical = true)
                        memoryStatusRow()
                        aiControlsRow()
                        skillsPanel(modifier = Modifier.weight(1f))
                    }
                    Column(
                        modifier = Modifier.weight(1.15f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        activityPanel()
                        conversationPanel(modifier = Modifier.weight(1f))
                        inputRow()
                    }
                }
            }
        } else {
            // Mobile command center (desktop multi-panel composition adapted
            // to a phone): compact status strip on top, full-width AI CORE,
            // LIVE ACTIVITY below it, then memory/skills -- inside a
            // SCROLLABLE dashboard zone. Start/Stop controls, conversation
            // and the input row sit OUTSIDE the scroll zone (pinned), so no
            // button can ever be pushed off-screen on short phones. The old
            // three-narrow-column row is gone: it broke text vertically and
            // overflowed the fixed-size avatar past its panel.
            val conversationHeight =
                (maxHeight.value * 0.30f).coerceIn(120f, 280f).dp
            Column(Modifier.fillMaxSize()) {
                header()
                aiControlsRow()
                Spacer(Modifier.height(6.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    systemPanel(vertical = false)
                    DashboardPanel(
                        title = "$personaName CORE",
                        accent = accent,
                        isMaya = isMaya,
                        compact = true
                    ) {
                        avatarPanel(compact = true, mini = true)
                        Spacer(Modifier.height(4.dp))
                        awarenessRow()
                    }
                    activityPanel()
                    memoryStatusRow()
                    skillsStrip()
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(conversationHeight)
                ) {
                    conversationPanel(modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.height(6.dp))
                inputRow()
            }
        }
    }
}

@Composable
private fun DashboardPanel(
    title: String,
    accent: Color,
    isMaya: Boolean,
    modifier: Modifier = Modifier,
    /** Phone density: tighter padding/corner/title gap (default = roomier panels). */
    compact: Boolean = false,
    content: @Composable () -> Unit
) {
    val corner = if (compact) 12.dp else 14.dp
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    if (isMaya) listOf(MayaSurface, MayaCard) else listOf(JarvisSurface, JarvisCard)
                ),
                RoundedCornerShape(corner)
            )
            .border(1.2.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(corner))
            .padding(if (compact) 8.dp else 12.dp)
    ) {
        Text(
            text = title,
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.6.sp,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(if (compact) 5.dp else 8.dp))
        content()
    }
}

@Composable
private fun StatusDot(on: Boolean) {
    Box(
        modifier = Modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(if (on) JarvisGreen else JarvisMuted.copy(alpha = 0.5f))
    )
}

/**
 * Honest live-activity text derived only from real state:
 * current avatar state, thinking/tool status, errors, partial transcript,
 * and the latest real tool result row. Nothing is fabricated.
 */
private fun activityTexts(
    avatarState: AvatarState,
    uiState: JarvisUiState,
    partial: String,
    lastTool: ChatMessageEntity?,
    personaName: String,
    isUserSpeaking: Boolean = false
): Triple<String, String, Color> {
    return when (avatarState) {
        AvatarState.ERROR -> Triple(
            "ERROR",
            (uiState as? JarvisUiState.Error)?.message.orEmpty(),
            JarvisCrimson
        )
        AvatarState.EXECUTING -> Triple(
            "EXECUTING TOOL",
            (uiState as? JarvisUiState.Thinking)?.status.orEmpty(),
            JarvisAmber
        )
        AvatarState.THINKING -> Triple(
            "THINKING",
            (uiState as? JarvisUiState.Thinking)?.status.orEmpty(),
            JarvisCyan
        )
        AvatarState.SPEAKING -> Triple(
            "SPEAKING",
            "$personaName is speaking — just talk to interrupt.",
            JarvisAmber
        )
        AvatarState.LISTENING -> if (isUserSpeaking) {
            Triple(
                "USER SPEAKING",
                if (partial.isNotBlank()) "\"$partial\"" else "Listening to you…",
                JarvisGreen
            )
        } else {
            Triple(
                "LISTENING",
                if (partial.isNotBlank()) "\"$partial\"" else "Waiting for your voice — silence keeps listening on.",
                JarvisGreen
            )
        }
        AvatarState.IDLE -> Triple(
            "STANDBY",
            if (lastTool != null) {
                "Last action — ${lastTool.toolName ?: "tool"}: ${lastTool.content.take(140)}"
            } else {
                "$personaName is standing by."
            },
            JarvisMuted
        )
    }
}
