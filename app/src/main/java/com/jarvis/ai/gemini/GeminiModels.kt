package com.jarvis.ai.gemini

import org.json.JSONObject

data class GeminiModelInfo(
    val name: String,        // e.g. "gemini-2.5-flash"
    val displayName: String, // e.g. "Gemini 2.5 Flash"
    val description: String = ""
)

data class GeminiToolCall(
    val name: String,
    val args: JSONObject
)

data class ToolExecutionResult(
    val success: Boolean,
    val message: String,
    val data: Map<String, Any?> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("success", success)
        put("message", message)
        if (data.isNotEmpty()) {
            put("data", JSONObject(data))
        }
    }
}

data class GeminiChatTurn(
    val role: String, // "user" or "model"
    val text: String
)

sealed class JarvisUiState {
    data object Idle : JarvisUiState()
    data object Listening : JarvisUiState()
    data class Thinking(val status: String = "Processing...") : JarvisUiState()
    data class Speaking(val text: String) : JarvisUiState()
    data class Error(val message: String) : JarvisUiState()
}
