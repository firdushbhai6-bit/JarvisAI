package com.jarvis.ai.accessibility

import com.jarvis.ai.data.security.ScreenAwarenessMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ScreenUiElement(
    val text: String,
    val contentDescription: String,
    val className: String,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isFocused: Boolean
)

data class ScreenSnapshot(
    val packageName: String = "",
    val elements: List<ScreenUiElement> = emptyList(),
    val visibleTextSummary: String = "",
    val timestamp: Long = 0L
) {
    fun toPromptContext(): String {
        if (packageName.isBlank() && visibleTextSummary.isBlank()) {
            return "No active screen snapshot available."
        }
        val sb = StringBuilder()
        sb.appendLine("Active package: $packageName")
        val editables = elements.filter { it.isEditable }
        if (editables.isNotEmpty()) {
            sb.appendLine("Editable input fields: ${editables.size} (focused=${editables.any { it.isFocused }})")
        }
        val clickables = elements.filter { it.isClickable && (it.text.isNotBlank() || it.contentDescription.isNotBlank()) }
            .take(20)
            .map { it.text.ifBlank { it.contentDescription } }
        if (clickables.isNotEmpty()) {
            sb.appendLine("Clickable items: ${clickables.joinToString(" | ")}")
        }
        if (visibleTextSummary.isNotBlank()) {
            sb.appendLine("Visible screen text:\n${visibleTextSummary.take(2200)}")
        }
        return sb.toString().trim()
    }
}

object ScreenContextHolder {
    private val _isAccessibilityConnected = MutableStateFlow(false)
    val isAccessibilityConnected: StateFlow<Boolean> = _isAccessibilityConnected.asStateFlow()

    private val _awarenessMode = MutableStateFlow(ScreenAwarenessMode.OFF)
    val awarenessMode: StateFlow<ScreenAwarenessMode> = _awarenessMode.asStateFlow()

    private val _currentSnapshot = MutableStateFlow(ScreenSnapshot())
    val currentSnapshot: StateFlow<ScreenSnapshot> = _currentSnapshot.asStateFlow()

    private val _latestScreenshotBase64 = MutableStateFlow<String?>(null)
    val latestScreenshotBase64: StateFlow<String?> = _latestScreenshotBase64.asStateFlow()

    private val _isMediaProjectionActive = MutableStateFlow(false)
    val isMediaProjectionActive: StateFlow<Boolean> = _isMediaProjectionActive.asStateFlow()

    fun setAccessibilityConnected(connected: Boolean) {
        _isAccessibilityConnected.value = connected
    }

    fun setAwarenessMode(mode: ScreenAwarenessMode) {
        _awarenessMode.value = mode
        if (mode == ScreenAwarenessMode.OFF) {
            _latestScreenshotBase64.value = null
        }
    }

    fun updateSnapshot(snapshot: ScreenSnapshot) {
        _currentSnapshot.value = snapshot
    }

    fun updateScreenshotBase64(base64: String?) {
        _latestScreenshotBase64.value = base64
    }

    fun setMediaProjectionActive(active: Boolean) {
        _isMediaProjectionActive.value = active
        if (!active) {
            _latestScreenshotBase64.value = null
        }
    }
}
