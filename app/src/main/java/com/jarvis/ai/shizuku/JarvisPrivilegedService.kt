package com.jarvis.ai.shizuku

import android.system.Os
import java.util.concurrent.TimeUnit

/**
 * Shizuku user service: runs inside the privileged Shizuku process
 * (root uid 0 or shell uid 2000) with this app's classes loaded by the
 * Shizuku server. See IJarvisPrivilegedService for the security model.
 *
 * Each method executes ONE fixed command template (plus, for a few
 * toggles, one fixed fallback template). The only variable parts are
 * booleans mapped to fixed words and a package name / timeout integer
 * that are re-validated here with the same rules as the app-side
 * [ShizukuAction] types (defense in depth: this process must never trust
 * its caller either). No method accepts or passes through arbitrary
 * shell text.
 *
 * Return contract: 0 = command exited successfully, >0 = that exit
 * code, -1 = timed out / could not start, -2 = argument rejected.
 * Callers must still verify the visible end state where Android lets
 * them read it back; an exit code alone is never dressed up as proof.
 *
 * The public no-arg constructor is required by the Shizuku server
 * (it instantiates this class reflectively) and must stay argument-free.
 */
class JarvisPrivilegedService : IJarvisPrivilegedService.Stub() {

    /** Reserved by the Shizuku server; ends this user-service process. */
    override fun destroy() {
        try {
            System.exit(0)
        } catch (_: Exception) {
            // Nothing sensible left to do; the server reaps us anyway.
        }
    }

    override fun ping(): String = "uid=${Os.getuid()}, pid=${Os.getpid()}"

    override fun forceStopPackage(packageName: String): Int {
        if (!ShizukuAction.isValidPackageName(packageName)) return EXIT_INVALID_ARG
        return execFirst(listOf(arrayOf("am", "force-stop", packageName)))
    }

    override fun clearPackageData(packageName: String): Int {
        if (!ShizukuAction.isValidPackageName(packageName)) return EXIT_INVALID_ARG
        return execFirst(listOf(arrayOf("pm", "clear", packageName)))
    }

    override fun setWifiEnabled(enabled: Boolean): Int = execFirst(
        listOf(
            arrayOf("cmd", "wifi", "set-wifi-enabled", if (enabled) "enabled" else "disabled"),
            arrayOf("svc", "wifi", if (enabled) "enable" else "disable")
        )
    )

    override fun setBluetoothEnabled(enabled: Boolean): Int = execFirst(
        listOf(
            arrayOf("cmd", "bluetooth_manager", if (enabled) "enable" else "disable"),
            arrayOf("svc", "bluetooth", if (enabled) "enable" else "disable")
        )
    )

    override fun setAirplaneModeEnabled(enabled: Boolean): Int = execFirst(
        listOf(
            arrayOf("cmd", "connectivity", "airplane-mode", if (enabled) "enable" else "disable"),
            arrayOf("settings", "put", "global", "airplane_mode_on", if (enabled) "1" else "0")
        )
    )

    override fun setMobileDataEnabled(enabled: Boolean): Int = execFirst(
        listOf(arrayOf("svc", "data", if (enabled) "enable" else "disable"))
    )

    override fun setLocationEnabled(enabled: Boolean): Int = execFirst(
        listOf(
            arrayOf(
                "cmd", "location", "set-location-mode-enabled",
                if (enabled) "true" else "false"
            )
        )
    )

    override fun setNightModeEnabled(enabled: Boolean): Int = execFirst(
        listOf(arrayOf("cmd", "uimode", "night", if (enabled) "yes" else "no"))
    )

    override fun setBatterySaverEnabled(enabled: Boolean): Int = execFirst(
        listOf(
            arrayOf("cmd", "power", "set-battery-saver-state", if (enabled) "on" else "off"),
            arrayOf("settings", "put", "global", "low_power", if (enabled) "1" else "0")
        )
    )

    override fun setScreenTimeoutMs(timeoutMs: Int): Int {
        if (timeoutMs !in ShizukuAction.MIN_SCREEN_TIMEOUT_MS..ShizukuAction.MAX_SCREEN_TIMEOUT_MS) {
            return EXIT_INVALID_ARG
        }
        return execFirst(
            listOf(arrayOf("settings", "put", "system", "screen_off_timeout", timeoutMs.toString()))
        )
    }

    /** Runs each fixed template in order; 0 from the first success wins. */
    private fun execFirst(commands: List<Array<String>>): Int {
        var lastExit = EXIT_START_FAILED
        for (command in commands) {
            lastExit = runOnce(command)
            if (lastExit == 0) return 0
        }
        return lastExit
    }

    private fun runOnce(command: Array<String>): Int {
        return try {
            val process = ProcessBuilder(*command)
                .redirectErrorStream(true)
                .start()
            // Drain output so a chatty command cannot block on a full pipe.
            process.inputStream.use { it.readBytes() }
            if (process.waitFor(30, TimeUnit.SECONDS)) {
                process.exitValue()
            } else {
                process.destroy()
                EXIT_TIMED_OUT
            }
        } catch (_: Exception) {
            EXIT_START_FAILED
        }
    }

    private companion object {
        const val EXIT_TIMED_OUT = -1
        const val EXIT_INVALID_ARG = -2
        const val EXIT_START_FAILED = -3
    }
}
