package com.jarvis.ai.automation

import android.os.Build

/** How a radio toggle must be attempted on this Android version. */
enum class ToggleRoute {
    /** Legacy official API may work (pre-restriction Android versions). */
    TRY_OFFICIAL_API,

    /** Android forbids app toggles: open the system settings panel instead. */
    OPEN_SETTINGS
}

/**
 * Pure policy for Wi-Fi/Bluetooth toggles. Android 10 removed app access
 * to Wi-Fi toggling and Android 13 additionally blocked Bluetooth
 * enable/disable APIs for apps; on those versions the only supported
 * path is opening the OS settings panel and letting the user toggle.
 * Callers must never claim a toggle happened on the OPEN_SETTINGS route.
 */
object DeviceTogglePolicy {

    fun wifiRoute(sdkInt: Int): ToggleRoute =
        if (sdkInt >= Build.VERSION_CODES.Q) ToggleRoute.OPEN_SETTINGS else ToggleRoute.TRY_OFFICIAL_API

    fun bluetoothRoute(sdkInt: Int): ToggleRoute =
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) ToggleRoute.OPEN_SETTINGS else ToggleRoute.TRY_OFFICIAL_API
}
