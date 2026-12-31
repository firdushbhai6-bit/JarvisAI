package com.jarvis.ai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import com.jarvis.ai.ui.JarvisViewModel
import com.jarvis.ai.ui.screens.AutomationScreen
import com.jarvis.ai.ui.screens.HudScreen
import com.jarvis.ai.ui.screens.MemoryScreen
import com.jarvis.ai.ui.screens.ResearchScreen
import com.jarvis.ai.ui.screens.SettingsScreen
import com.jarvis.ai.ui.theme.JarvisBg
import com.jarvis.ai.ui.theme.JarvisSurface
import com.jarvis.ai.ui.theme.JarvisTheme

class MainActivity : ComponentActivity() {

    private val vm: JarvisViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestCorePermissions()

        setContent {
            val activePersona by vm.activePersona.collectAsState()
            JarvisTheme(mayaActive = activePersona == com.jarvis.ai.persona.PersonaId.MAYA) {
                var selectedTab by remember { mutableIntStateOf(0) }
                val tabs = listOf(
                    "HUD" to Icons.Default.RadioButtonChecked,
                    "Control" to Icons.Default.Build,
                    "Research" to Icons.Default.Search,
                    "Memory" to Icons.Default.Memory,
                    "Settings" to Icons.Default.Settings
                )

                Scaffold(
                    containerColor = JarvisBg,
                    bottomBar = {
                        NavigationBar(containerColor = JarvisSurface) {
                            tabs.forEachIndexed { index, (label, icon) ->
                                NavigationBarItem(
                                    selected = selectedTab == index,
                                    onClick = { selectedTab = index },
                                    icon = { Icon(icon, contentDescription = label) },
                                    label = { Text(label, fontSize = 10.sp) }
                                )
                            }
                        }
                    }
                ) { padding ->
                    androidx.compose.foundation.layout.Box(Modifier.padding(padding)) {
                        when (selectedTab) {
                            0 -> HudScreen(vm)
                            1 -> AutomationScreen(vm)
                            2 -> ResearchScreen(vm)
                            3 -> MemoryScreen(vm)
                            4 -> SettingsScreen(vm, onRequestRuntimePermissions = { requestCorePermissions() })
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as JarvisApplication).voiceEngine.setAppInForeground(true)
    }

    override fun onStop() {
        super.onStop()
        (application as JarvisApplication).voiceEngine.setAppInForeground(false)
    }

    private fun requestCorePermissions() {
        val wanted = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Never re-request already-granted permissions (and never launch at
        // all when nothing is missing); Android prompts only on first need.
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }
}
