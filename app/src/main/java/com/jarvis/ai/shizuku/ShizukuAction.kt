package com.jarvis.ai.shizuku

/**
 * Explicitly-defined Shizuku actions — the ONLY way anything privileged
 * may be executed through Shizuku.
 *
 * Security model (by construction): there is deliberately **no**
 * arbitrary-command entry point anywhere in this integration — no
 * `runCommand(String)`, nothing that accepts AI/model-generated shell
 * text. Each action here is a named, validated, allowlisted operation;
 * [ShizukuManager] maps it to exactly one typed method of the Shizuku
 * user service (see IJarvisPrivilegedService), which itself runs a
 * fixed command template and re-validates the arguments. Untrusted text
 * (model output, web pages, emails, screen content) can never become
 * shell input: at most it can select one of these entries with
 * arguments that must pass the validators below, and the app's
 * ConfirmationGate still applies to destructive ones before execution.
 */
sealed interface ShizukuAction {

    /** Binder health probe: reports uid/API version, executes nothing. */
    data object PingService : ShizukuAction

    /** Force-stop a package (`am force-stop <validated package>`). */
    data class ForceStopPackage(val packageName: String) : ShizukuAction {
        init {
            require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        }
    }

    /** Clear a package's data (`pm clear <validated package>`); destructive. */
    data class ClearPackageData(val packageName: String) : ShizukuAction {
        init {
            require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        }
    }

    /** Toggle Wi-Fi via fixed shell templates; caller verifies state. */
    data class SetWifiEnabled(val enabled: Boolean) : ShizukuAction

    /** Toggle Bluetooth via fixed shell templates; caller verifies state. */
    data class SetBluetoothEnabled(val enabled: Boolean) : ShizukuAction

    /** Toggle airplane mode via fixed shell templates; caller verifies. */
    data class SetAirplaneModeEnabled(val enabled: Boolean) : ShizukuAction

    /** Toggle mobile data (`svc data enable|disable`); caller verifies. */
    data class SetMobileDataEnabled(val enabled: Boolean) : ShizukuAction

    /** Toggle device location mode; caller verifies. */
    data class SetLocationEnabled(val enabled: Boolean) : ShizukuAction

    /** Toggle dark mode (night mode yes/no); caller verifies. */
    data class SetNightModeEnabled(val enabled: Boolean) : ShizukuAction

    /** Toggle battery saver; caller verifies read-back where possible. */
    data class SetBatterySaverEnabled(val enabled: Boolean) : ShizukuAction

    /** Set screen-off timeout; range-checked here and in the service. */
    data class SetScreenTimeout(val timeoutMs: Int) : ShizukuAction {
        init {
            require(timeoutMs in MIN_SCREEN_TIMEOUT_MS..MAX_SCREEN_TIMEOUT_MS) {
                "Screen timeout out of range: $timeoutMs ms"
            }
        }
    }

    companion object {
        const val MIN_SCREEN_TIMEOUT_MS = 10_000
        const val MAX_SCREEN_TIMEOUT_MS = 1_800_000

        private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

        /**
         * Android package-name shape (at least one dot, total length
         * bounded). Shared by the app side and the privileged service so
         * both enforce identical rules. Pure — unit-tested.
         */
        fun isValidPackageName(name: String): Boolean =
            name.length in 3..255 && PACKAGE_REGEX.matches(name)
    }
}
