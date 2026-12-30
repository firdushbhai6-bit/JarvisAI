package com.jarvis.ai.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.ai.ui.JarvisViewModel
import com.jarvis.ai.ui.theme.JarvisAmber
import com.jarvis.ai.ui.theme.JarvisBg
import com.jarvis.ai.ui.theme.JarvisCard
import com.jarvis.ai.ui.theme.JarvisCyan
import com.jarvis.ai.ui.theme.JarvisGreen
import com.jarvis.ai.ui.theme.JarvisMuted
import com.jarvis.ai.ui.theme.JarvisText

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val isFloating by vm.isFloatingActive.collectAsState()
    val isAccessibility by vm.isAccessibilityConnected.collectAsState()
    val isProjection by vm.isMediaProjectionActive.collectAsState()
    val topApps by vm.topApps.collectAsState()
    var torchOn by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisBg)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "OPERATOR & DEVICE CONTROL",
            color = JarvisCyan,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.4.sp
        )

        // Floating HUD & Operator Services
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Floating JARVIS Bubble", color = JarvisText, fontWeight = FontWeight.SemiBold)
                    Text("Always-available HUD over other apps", color = JarvisMuted, fontSize = 12.sp)
                }
                Switch(
                    checked = isFloating,
                    onCheckedChange = {
                        if (!vm.toggleFloatingAssistant()) {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Accessibility Operator", color = JarvisText, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (isAccessibility) "Connected — UI control & voice typing active"
                        else "Not enabled — tap to enable in Android Settings",
                        color = if (isAccessibility) JarvisGreen else JarvisAmber,
                        fontSize = 12.sp
                    )
                }
                OutlinedButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }) {
                    Text("Open", fontSize = 12.sp)
                }
            }

            Text(
                text = "Visual Screen Capture: ${if (isProjection) "Active" else "Standby"}",
                color = if (isProjection) JarvisGreen else JarvisMuted,
                fontSize = 12.sp
            )
            Text(
                text = "Termux App: ${if (vm.isTermuxInstalled()) "Installed (RUN_COMMAND ready)" else "Not installed"}",
                color = if (vm.isTermuxInstalled()) JarvisGreen else JarvisMuted,
                fontSize = 12.sp
            )
        }

        // Quick Hardware & Settings Actions
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(JarvisCard, RoundedCornerShape(12.dp))
                .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(12.dp)
        ) {
            Text("QUICK HARDWARE & PANELS", color = JarvisCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        torchOn = !torchOn
                        vm.runQuickTool("flashlight_control", mapOf("state" to torchOn))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = JarvisCyan, contentColor = JarvisBg)
                ) {
                    Text(if (torchOn) "Flashlight OFF" else "Flashlight ON", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { vm.runQuickTool("open_system_settings", mapOf("panel" to "wifi")) }) {
                    Text("Wi-Fi", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { vm.runQuickTool("open_system_settings", mapOf("panel" to "bluetooth")) }) {
                    Text("Bluetooth", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { vm.runQuickTool("open_system_settings", mapOf("panel" to "location")) }) {
                    Text("Location", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { vm.runQuickTool("open_system_settings", mapOf("panel" to "battery_saver")) }) {
                    Text("Battery Saver", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { vm.runQuickTool("take_screenshot") }) {
                    Text("Screenshot", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { vm.runQuickTool("navigate_system", mapOf("action" to "quick_settings")) }) {
                    Text("Quick Settings", fontSize = 12.sp)
                }
            }
        }

        // Frequently Used Apps
        if (topApps.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(JarvisCard, RoundedCornerShape(12.dp))
                    .border(1.dp, JarvisCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Text("FREQUENT APPS", color = JarvisCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    topApps.forEach { app ->
                        OutlinedButton(onClick = {
                            vm.runQuickTool("open_app", mapOf("app_name" to app.appName))
                        }) {
                            Text("${app.appName} (${app.launchCount})", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
