package com.jarvis.ai.assistant

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.jarvis.ai.service.JarvisFloatingService

/**
 * Entry point for the Android Default Digital Assistant role
 * (ACTION_ASSIST), e.g. the power-button assistant shortcut.
 *
 * Deliberately transparent and UI-less: it ensures the ONE existing
 * floating service is running, asks it to show/restore its existing
 * popup, and finishes immediately. The full MainActivity/chat screen
 * never opens from the assistant gesture, no second bubble/service is
 * created, and normal power-button behaviour (screen lock, power menu,
 * emergency) is untouched -- this activity only responds to the system
 * assistant invocation intent.
 */
class AssistantEntryActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        routeToFloatingAssistant()
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        routeToFloatingAssistant()
        finish()
    }

    private fun routeToFloatingAssistant() {
        // Single decision point (see AssistantRoute): start the service
        // only when it is not already running; either way the existing
        // popup is shown/restored by the service itself.
        when (AssistantRoute.decide(JarvisFloatingService.isRunning.value)) {
            AssistantRoute.Decision.START_SERVICE_AND_SHOW,
            AssistantRoute.Decision.SHOW_EXISTING_POPUP -> {
                JarvisFloatingService.showAssistantPopup(this)
            }
        }
    }
}
