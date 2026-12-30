package com.jarvis.ai.automation

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.jarvis.ai.gemini.ToolExecutionResult

class TermuxController(private val context: Context) {

    fun isTermuxInstalled(): Boolean {
        return try {
            context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun validateCommand(command: String): Pair<Boolean, String> {
        val trimmed = command.trim()
        if (trimmed.isBlank()) return false to "Command cannot be empty."
        val lower = trimmed.lowercase()
        val blockedPatterns = listOf(
            "rm -rf /",
            "rm -rf /*",
            "mkfs",
            "dd if=",
            ":(){ :|:& };:",
            "chmod -r 777 /",
            "shutdown",
            "reboot",
            "su -c"
        )
        for (pattern in blockedPatterns) {
            if (lower.contains(pattern)) {
                return false to "Blocked potentially destructive command pattern: '$pattern'."
            }
        }
        return true to "OK"
    }

    fun runCommand(command: String, workdir: String? = null, background: Boolean = false): ToolExecutionResult {
        if (!isTermuxInstalled()) {
            return ToolExecutionResult(
                success = false,
                message = "Termux (com.termux) is not installed on this device."
            )
        }
        val (valid, reason) = validateCommand(command)
        if (!valid) {
            return ToolExecutionResult(success = false, message = reason)
        }

        return try {
            val intent = Intent(ACTION_RUN_COMMAND).apply {
                setClassName(TERMUX_PACKAGE, TERMUX_RUN_COMMAND_SERVICE)
                putExtra(EXTRA_COMMAND_PATH, "/data/data/com.termux/files/usr/bin/bash")
                putExtra(EXTRA_ARGUMENTS, arrayOf("-lc", command))
                putExtra(EXTRA_WORKDIR, workdir ?: TERMUX_HOME)
                putExtra(EXTRA_BACKGROUND, background)
            }
            context.startService(intent)
            ToolExecutionResult(
                success = true,
                message = "Dispatched command to Termux: '$command'. Note: Termux requires 'allow-external-apps=true' in ~/.termux/termux.properties."
            )
        } catch (e: SecurityException) {
            ToolExecutionResult(
                success = false,
                message = "Termux RUN_COMMAND permission denied. Grant 'Run commands in Termux environment' in Android App Permissions and set allow-external-apps=true in ~/.termux/termux.properties."
            )
        } catch (e: Exception) {
            ToolExecutionResult(
                success = false,
                message = "Failed to invoke Termux: ${e.message}"
            )
        }
    }

    fun writeFile(relativePath: String, content: String): ToolExecutionResult {
        val cleanPath = relativePath.trim().removePrefix("/")
        if (cleanPath.contains("..")) {
            return ToolExecutionResult(false, "Invalid relative path (cannot contain '..').")
        }
        val fullPath = "$TERMUX_HOME/$cleanPath"
        val parentDir = fullPath.substringBeforeLast('/')
        val b64 = android.util.Base64.encodeToString(content.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        val cmd = "mkdir -p '$parentDir' && echo '$b64' | base64 -d > '$fullPath'"
        return runCommand(cmd, background = true)
    }

    companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
        const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
        const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
        const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
        const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
        const val TERMUX_HOME = "/data/data/com.termux/files/home"
    }
}
