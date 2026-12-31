package com.jarvis.ai.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.ai.data.db.MemoryFactEntity
import com.jarvis.ai.persona.MemoryScope
import com.jarvis.ai.persona.PersonaId
import com.jarvis.ai.ui.JarvisViewModel
import com.jarvis.ai.ui.theme.JarvisAmber
import com.jarvis.ai.ui.theme.JarvisBg
import com.jarvis.ai.ui.theme.JarvisCard
import com.jarvis.ai.ui.theme.JarvisCrimson
import com.jarvis.ai.ui.theme.JarvisCyan
import com.jarvis.ai.ui.theme.JarvisMuted
import com.jarvis.ai.ui.theme.JarvisText
import com.jarvis.ai.ui.theme.MayaRose

@Composable
fun MemoryScreen(vm: JarvisViewModel) {
    val jarvisMemories by vm.jarvisMemories.collectAsState()
    val mayaMemories by vm.mayaMemories.collectAsState()
    val commonMemories by vm.commonMemories.collectAsState()
    val activePersona by vm.activePersona.collectAsState()

    var newFact by remember { mutableStateOf("") }
    // New memories go to the active persona by default; COMMON only when explicitly chosen.
    var saveAsShared by remember { mutableStateOf(false) }

    val accent = if (activePersona == PersonaId.MAYA) MayaRose else JarvisCyan

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisBg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "MEMORY CORE",
                color = accent,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp
            )
            OutlinedButton(onClick = { vm.clearChatHistory() }) {
                Text("Clear Chat (${activePersona.displayName})", color = JarvisCrimson, fontSize = 12.sp)
            }
        }

        Text(
            text = "JARVIS and MAYA keep separate private memories. Only memories marked " +
                "Shared (COMMON) are visible to both. New memories save to the active " +
                "persona (${activePersona.displayName}) unless you choose Shared.",
            color = JarvisMuted,
            fontSize = 12.sp
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = !saveAsShared,
                onClick = { saveAsShared = false },
                label = { Text("${activePersona.displayName} only", fontSize = 11.sp) }
            )
            FilterChip(
                selected = saveAsShared,
                onClick = { saveAsShared = true },
                label = { Text("Shared (COMMON)", fontSize = 11.sp) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = newFact,
                onValueChange = { newFact = it },
                placeholder = { Text("Add preference or fact...", color = JarvisMuted, fontSize = 13.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = accent.copy(alpha = 0.35f),
                    focusedTextColor = JarvisText,
                    unfocusedTextColor = JarvisText
                ),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    val scope = if (saveAsShared) MemoryScope.COMMON
                    else MemoryScope.ofPersona(activePersona)
                    vm.addMemory(newFact, scope = scope)
                    newFact = ""
                },
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = JarvisBg)
            ) {
                Text("Save", fontSize = 12.sp)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            memorySection(
                title = "JARVIS memories",
                color = JarvisCyan,
                memories = jarvisMemories,
                emptyText = "No JARVIS memories yet. JARVIS remembers your preferences automatically or when you add them here.",
                onDelete = { vm.deleteMemory(it) }
            )
            memorySection(
                title = "MAYA memories",
                color = MayaRose,
                memories = mayaMemories,
                emptyText = "माया ने अभी कोई याद नहीं रखी है। MAYA memories are private to MAYA.",
                onDelete = { vm.deleteMemory(it) }
            )
            memorySection(
                title = "Shared (COMMON) memories",
                color = JarvisAmber,
                memories = commonMemories,
                emptyText = "No shared memories yet. Mark a memory as Shared to make it visible to both JARVIS and MAYA.",
                onDelete = { vm.deleteMemory(it) }
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.memorySection(
    title: String,
    color: androidx.compose.ui.graphics.Color,
    memories: List<MemoryFactEntity>,
    emptyText: String,
    onDelete: (Long) -> Unit
) {
    item(key = "header-$title") {
        Text(
            text = title.uppercase(),
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
    if (memories.isEmpty()) {
        item(key = "empty-$title") {
            Text(emptyText, color = JarvisMuted, fontSize = 13.sp)
        }
    }
    items(memories, key = { it.id }) { mem ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(10.dp))
                .border(1.dp, color.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(mem.category.uppercase(), color = JarvisAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(mem.fact, color = JarvisText, fontSize = 13.sp)
            }
            IconButton(onClick = { onDelete(mem.id) }) {
                Icon(Icons.Default.Delete, contentDescription = "Delete memory", tint = JarvisCrimson)
            }
        }
    }
}
