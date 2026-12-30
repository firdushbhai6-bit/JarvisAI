package com.jarvis.ai.automation

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Base64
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
        if (trimmed.length > MAX_COMMAND_LENGTH) {
            return false to "Command exceeds the maximum allowed length."
        }

        if (trimmed.any { it.isISOControl() }) {
            return false to "Control characters and multiline commands are not allowed."
        }

        if (trimmed.any { it in SHELL_OPERATORS }) {
            return false to "Shell chaining, redirection and command substitution are not allowed."
        }

        val tokens = trimmed.split(Regex("\\s+"))
        val executable = tokens.firstOrNull()
            ?.substringAfterLast('/')
            ?.lowercase()
            ?: return false to "Invalid command."

        if (executable in BLOCKED_COMMANDS ||
            executable.startsWith("mkfs") ||
            executable.startsWith("termux-reset")
        ) {
            return false to "Blocked potentially destructive command: '$executable'."
        }

        val lower = trimmed.lowercase()
        if (lower.contains("git reset --hard") ||
            lower.contains("git clean -") ||
            Regex("""\bfind\b.*\s-delete\b""").containsMatchIn(lower)
        ) {
            return false to "Blocked destructive command pattern."
        }

        return true to "OK"
    }

    private fun validateWorkdir(workdir: String?): Pair<Boolean, String> {
        if (workdir.isNullOrBlank()) return true to TERMUX_HOME

        val path = workdir.trim()

        if (path.any { it.isISOControl() } ||
            !SAFE_PATH.matches(path)
        ) {
            return false to "Invalid Termux working directory."
        }

        val absolute = if (path.startsWith("/")) {
            path
        } else {
            "$TERMUX_HOME/$path"
        }

        if (absolute != TERMUX_HOME &&
            !absolute.startsWith("$TERMUX_HOME/")
        ) {
            return false to "Working directory must remain inside Termux home."
        }

        val relative = absolute.removePrefix("$TERMUX_HOME/")
        if (relative.split('/').any { it == ".." || it == "." }) {
            return false to "Path traversal is not allowed."
        }

        return true to absolute
    }

    fun runCommand(
        command: String,
        workdir: String? = null,
        background: Boolean = false
    ): ToolExecutionResult {
        val (valid, reason) = validateCommand(command)
        if (!valid) return ToolExecutionResult(false, reason)

        val (workdirValid, safeWorkdir) = validateWorkdir(workdir)
        if (!workdirValid) return ToolExecutionResult(false, safeWorkdir)

        return dispatchCommand(command.trim(), safeWorkdir, background)
    }

    private fun dispatchCommand(
        command: String,
        workdir: String,
        background: Boolean
    ): ToolExecutionResult {
        if (!isTermuxInstalled()) {
            return ToolExecutionResult(
                success = false,
                message = "Termux (com.termux) is not installed on this device."
            )
        }

        return try {
            val intent = Intent(ACTION_RUN_COMMAND).apply {
                setClassName(TERMUX_PACKAGE, TERMUX_RUN_COMMAND_SERVICE)
                putExtra(EXTRA_COMMAND_PATH, "$TERMUX_PREFIX/bin/bash")
                putExtra(EXTRA_ARGUMENTS, arrayOf("-lc", command))
                putExtra(EXTRA_WORKDIR, workdir)
                putExtra(EXTRA_BACKGROUND, background)
            }

            context.startService(intent)

            ToolExecutionResult(
                success = true,
                message = "Command dispatched to Termux. Execution completion is not yet verified. Ensure allow-external-apps=true is configured in ~/.termux/termux.properties."
            )
        } catch (_: SecurityException) {
            ToolExecutionResult(
                success = false,
                message = "Termux RUN_COMMAND permission denied. Enable external app command access in Termux settings."
            )
        } catch (e: Exception) {
            ToolExecutionResult(
                success = false,
                message = "Failed to invoke Termux: ${e.message ?: "Unknown error"}"
            )
        }
    }

    fun writeFile(relativePath: String, content: String): ToolExecutionResult {
        val path = relativePath.trim()

        if (path.isBlank() ||
            path.startsWith("/") ||
            !SAFE_PATH.matches(path) ||
            path.split('/').any { it.isBlank() || it == "." || it == ".." }
        ) {
            return ToolExecutionResult(
                false,
                "Invalid file path. Use a safe relative path inside Termux home."
            )
        }

        if (content.length > MAX_FILE_LENGTH) {
            return ToolExecutionResult(false, "File content exceeds the maximum allowed size.")
        }

        val fullPath = "$TERMUX_HOME/$path"
        val parentDir = fullPath.substringBeforeLast('/')
        val encoded = Base64.encodeToString(
            content.toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )

        // Paths are restricted to safe characters before being inserted into the shell command.
        val command = "mkdir -p -- '$parentDir' && printf '%s' '$encoded' | base64 -d > '$fullPath'"

        // Internal file-write command is constructed from validated paths and Base64 content.
        return dispatchCommand(command, TERMUX_HOME, true)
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
        private const val TERMUX_PREFIX = "/data/data/com.termux/files/usr"
        private const val MAX_COMMAND_LENGTH = 8192
        private const val MAX_FILE_LENGTH = 1_048_576

        private const val SHELL_OPERATORS = ";|&><`\\" + "$" + "(){}"

        private val SAFE_PATH = Regex("""[A-Za-z0-9._/-]+""")

        private val BLOCKED_COMMANDS = setOf(
            "rm", "rmdir", "dd", "shred", "wipe",
            "chmod", "chown", "reboot", "shutdown",
            "halt", "poweroff", "su", "sudo", "doas",
            "chroot", "mount", "umount"
        )
    }
}
