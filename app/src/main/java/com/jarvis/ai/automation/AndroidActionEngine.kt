package com.jarvis.ai.automation

import android.Manifest
import android.app.ActivityManager
import android.app.UiModeManager
import android.app.usage.StorageStatsManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.os.UserHandle
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.jarvis.ai.accessibility.JarvisAccessibilityService
import com.jarvis.ai.gemini.GeminiToolCall
import com.jarvis.ai.gemini.ToolExecutionResult
import com.jarvis.ai.shizuku.ShizukuAction
import com.jarvis.ai.shizuku.ShizukuManager
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID

/**
 * Unified phone-control router (the "AndroidActionEngine" layer above
 * JarvisActionEngine). JarvisActionEngine owns the confirmation gate
 * and the long-standing tools; every tool in [OWNED_TOOLS] is routed
 * here after that gate. Both personas reach this identically through
 * the shared JarvisActionEngine — persona only scopes memory/history.
 *
 * Route per operation (never simulated):
 *  1. Official Android APIs where they exist (torch, volume, brightness
 *     with WRITE_SETTINGS, intents for settings/camera/contacts/dialer).
 *  2. Allowlisted Shizuku actions (fixed command templates in the
 *     privileged user service) for radios Android forbids apps to
 *     toggle, force-stop and clear-data — always with read-back
 *     verification where Android lets us read the resulting state.
 *  3. Accessibility gestures for swipe (tap/type/scroll/navigation
 *     stay in JarvisActionEngine).
 *  4. Honest settings-panel fallback when the platform forbids direct
 *     control: the panel opens and the result says plainly that
 *     nothing was toggled automatically.
 *
 * Returns null for tools it does not own so JarvisActionEngine's
 * existing branches (and its honest "Unknown tool") keep working.
 */
class AndroidActionEngine(
    private val context: Context,
    private val appLauncher: AppLauncher,
    private val contactsCaller: ContactsCaller,
    private val hardwareController: HardwareController,
    private val shizukuManager: ShizukuManager? = null
) {
    private val appContext: Context get() = context.applicationContext
    private val fileController: FileController = FileController(context)

    suspend fun execute(call: GeminiToolCall): ToolExecutionResult? {
        if (call.name !in OWNED_TOOLS) return null
        val args = call.args
        return when (call.name) {
            // ---- radios / system toggles ----
            "set_wifi" -> setWifi(args.optBoolean("enabled", false))
            "set_bluetooth" -> setBluetooth(args.optBoolean("enabled", false))
            "set_airplane_mode" -> setAirplaneMode(args.optBoolean("enabled", false))
            "set_mobile_data" -> setMobileData(args.optBoolean("enabled", false))
            "set_location" -> setLocation(args.optBoolean("enabled", false))
            "set_dark_mode" -> setDarkMode(args.optBoolean("enabled", false))
            "set_battery_saver" -> setBatterySaver(args.optBoolean("enabled", false))
            "set_screen_timeout" -> setScreenTimeout(args.optInt("timeout_minutes", 0))
            "get_volume_level" -> hardwareController.getVolumeLevel(args.optString("stream", "media"))

            // ---- apps / packages ----
            "list_installed_apps" -> listInstalledApps(args.optInt("limit", 25))
            "get_app_info" -> appInfo(args)
            "open_app_settings" -> openAppSettings(args)
            "uninstall_app" -> uninstallApp(args)
            "force_stop_app" -> forceStopApp(args)
            "clear_app_data" -> clearAppData(args)

            // ---- device reading ----
            "get_storage_info" -> storageInfo()
            "get_network_status" -> networkStatus()
            "get_system_diagnostics" -> systemDiagnostics()
            "get_system_status" -> systemStatus()

            // ---- entry points ----
            "open_camera" -> openCamera()
            "open_gallery" -> openGallery()
            "open_contacts" -> openSimpleIntent(
                Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI), "Contacts"
            )
            "open_dialer" -> openSimpleIntent(Intent(Intent.ACTION_DIAL), "Dialer")
            "open_messaging" -> openMessaging()
            "send_sms_message" -> sendSms(args)

            // ---- files ----
            "list_files" -> fileController.listFiles(args.optString("path", ""))
            "search_files" -> fileController.searchFiles(args.optString("query", ""))
            "create_folder" -> fileController.createFolder(
                args.optString("folder_name", ""), args.optString("parent_path", "")
            )
            "copy_file" -> fileController.copyFile(
                args.optString("source_path", ""), args.optString("dest_path", "")
            )
            "move_file" -> fileController.moveFile(
                args.optString("source_path", ""), args.optString("dest_path", "")
            )
            "rename_file" -> fileController.renameFile(
                args.optString("path", ""), args.optString("new_name", "")
            )
            "delete_file" -> fileController.deleteFile(args.optString("path", ""))
            "open_file" -> fileController.openFile(args.optString("path", ""))

            // ---- permissions ----
            "get_permission_status" -> {
                val snap = PermissionStatusManager.snapshot(
                    appContext, shizukuManager?.status?.value
                )
                ToolExecutionResult(
                    true,
                    PermissionStatusManager.summaryText(snap),
                    mapOf("missingCount" to PermissionStatusManager.missingLabels(snap).size)
                )
            }
            "open_permission_settings" -> {
                val kind = args.optString("kind", "app_permissions")
                if (PermissionStatusManager.openGuide(appContext, kind)) {
                    ToolExecutionResult(
                        true,
                        "Opened the Android settings screen for '$kind'. Grant it there, then JARVIS can use it."
                    )
                } else {
                    ToolExecutionResult(false, "Could not open a settings screen for '$kind'.")
                }
            }

            // ---- accessibility gestures ----
            "swipe_screen" -> {
                val direction = args.optString("direction", "up")
                val acc = JarvisAccessibilityService.getInstance()
                    ?: return ToolExecutionResult(false, "Accessibility Service is not enabled, so JARVIS cannot swipe the screen.")
                val ok = acc.swipeScreen(direction)
                ToolExecutionResult(ok, if (ok) "Swiped $direction." else "Swipe gesture was not accepted by the current screen.")
            }

            else -> null // unreachable: OWNED_TOOLS gate above
        }
    }

    // ================= radios / toggles =================

    private fun wifiState(): Boolean? = runCatching {
        (appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.isWifiEnabled
    }.getOrNull()

    private fun bluetoothState(): Boolean? = runCatching {
        when ((appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.state) {
            BluetoothAdapter.STATE_ON -> true
            BluetoothAdapter.STATE_OFF -> false
            else -> null
        }
    }.getOrNull()

    private fun airplaneState(): Boolean? = runCatching {
        when (Settings.Global.getInt(appContext.contentResolver, Settings.Global.AIRPLANE_MODE_ON, -1)) {
            1 -> true
            0 -> false
            else -> null
        }
    }.getOrNull()

    private fun mobileDataState(): Boolean? = runCatching {
        (appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager)?.isDataEnabled
    }.getOrNull()

    private fun locationState(): Boolean? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.isLocationEnabled
        } else {
            Settings.Secure.getInt(
                appContext.contentResolver, Settings.Secure.LOCATION_MODE,
                Settings.Secure.LOCATION_MODE_OFF
            ) != Settings.Secure.LOCATION_MODE_OFF
        }
    }.getOrNull()

    private fun darkModeState(): Boolean? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uiMode = (appContext.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
                ?: return null
            when (uiMode.nightMode) {
                UiModeManager.MODE_NIGHT_YES -> true
                UiModeManager.MODE_NIGHT_NO -> false
                else -> null // auto/undefined: depends on schedule, report unknown
            }
        } else {
            when (Settings.Secure.getInt(appContext.contentResolver, "ui_night_mode", 1)) {
                2 -> true
                1 -> false
                else -> null
            }
        }
    }.getOrNull()

    private fun batterySaverState(): Boolean? = runCatching {
        Settings.Global.getInt(appContext.contentResolver, Settings.Global.LOW_POWER, 0) != 0
    }.getOrNull()

    /** Polls [read] until it reports [expected], the deadline passes, or reads stay unknown. */
    private suspend fun awaitState(expected: Boolean, read: () -> Boolean?): Boolean? {
        var sawKnown = false
        val deadline = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < deadline) {
            val state = read()
            if (state != null) {
                sawKnown = true
                if (state == expected) return true
            }
            delay(400)
        }
        return if (sawKnown) false else null
    }

    /** True only if a Shizuku action actually ran successfully. */
    private suspend fun shizukuRan(action: ShizukuAction): Boolean {
        val manager = shizukuManager ?: return false
        if (!manager.isReady()) return false
        return runCatching { manager.execute(action).getOrThrow() }.isSuccess
    }

    private fun panelFallback(panel: String, what: String): ToolExecutionResult {
        hardwareController.openSettingsPanel(panel)
        return ToolExecutionResult(
            true,
            "Android does not let apps change $what directly on this version, and direct " +
                "control was unavailable or not verified, so nothing was changed automatically. " +
                "I opened the relevant settings panel — please toggle it there. " +
                "Do not claim it changed yet."
        )
    }

    private suspend fun setWifi(enabled: Boolean): ToolExecutionResult {
        wifiState()?.let { if (it == enabled) return ToolExecutionResult(true, "Wi-Fi is already ${onOff(enabled)} (verified).") }
        if (DeviceTogglePolicy.wifiRoute(Build.VERSION.SDK_INT) == ToggleRoute.TRY_OFFICIAL_API) {
            @Suppress("DEPRECATION")
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            runCatching { wm?.setWifiEnabled(enabled) }
            if (awaitState(enabled, ::wifiState) == true) {
                return ToolExecutionResult(true, "Wi-Fi turned ${onOff(enabled)} (verified).")
            }
        }
        if (shizukuRan(ShizukuAction.SetWifiEnabled(enabled))) {
            return when (awaitState(enabled, ::wifiState)) {
                true -> ToolExecutionResult(true, "Wi-Fi turned ${onOff(enabled)} (verified after the change).")
                false -> panelFallback("wifi", "Wi-Fi")
                null -> ToolExecutionResult(
                    true,
                    "The privileged Wi-Fi command succeeded, but Android would not let JARVIS read " +
                        "back the Wi-Fi state to verify it. Say 'Wi-Fi status' to check."
                )
            }
        }
        return panelFallback("wifi", "Wi-Fi")
    }

    private suspend fun setBluetooth(enabled: Boolean): ToolExecutionResult {
        bluetoothState()?.let { if (it == enabled) return ToolExecutionResult(true, "Bluetooth is already ${onOff(enabled)} (verified).") }
        if (DeviceTogglePolicy.bluetoothRoute(Build.VERSION.SDK_INT) == ToggleRoute.TRY_OFFICIAL_API) {
            @Suppress("DEPRECATION")
            val adapter = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            runCatching { if (enabled) adapter?.enable() else adapter?.disable() }
            if (awaitState(enabled, ::bluetoothState) == true) {
                return ToolExecutionResult(true, "Bluetooth turned ${onOff(enabled)} (verified).")
            }
        }
        if (shizukuRan(ShizukuAction.SetBluetoothEnabled(enabled))) {
            return when (awaitState(enabled, ::bluetoothState)) {
                true -> ToolExecutionResult(true, "Bluetooth turned ${onOff(enabled)} (verified after the change).")
                false -> panelFallback("bluetooth", "Bluetooth")
                null -> ToolExecutionResult(
                    true,
                    "The privileged Bluetooth command succeeded, but Android would not let JARVIS read " +
                        "back the Bluetooth state (Bluetooth-connect permission may be missing). " +
                        "Grant it via 'open permission settings for phone', then check status."
                )
            }
        }
        return panelFallback("bluetooth", "Bluetooth")
    }

    private suspend fun setAirplaneMode(enabled: Boolean): ToolExecutionResult {
        airplaneState()?.let { if (it == enabled) return ToolExecutionResult(true, "Airplane mode is already ${onOff(enabled)} (verified).") }
        if (shizukuRan(ShizukuAction.SetAirplaneModeEnabled(enabled))) {
            if (awaitState(enabled, ::airplaneState) == true) {
                return ToolExecutionResult(
                    true,
                    "Airplane mode turned ${onOff(enabled)} (verified). " +
                        "Mobile, Wi-Fi and Bluetooth radios follow airplane mode."
                )
            }
        }
        hardwareController.openSettingsPanel("airplane")
        return ToolExecutionResult(
            false,
            "Airplane mode was NOT changed: direct control needs Shizuku ready, and JARVIS could " +
                "not verify a change. I opened Airplane mode settings — toggle it there."
        )
    }

    private suspend fun setMobileData(enabled: Boolean): ToolExecutionResult {
        mobileDataState()?.let { if (it == enabled) return ToolExecutionResult(true, "Mobile data is already ${onOff(enabled)} (verified).") }
        if (shizukuRan(ShizukuAction.SetMobileDataEnabled(enabled))) {
            if (awaitState(enabled, ::mobileDataState) == true) {
                return ToolExecutionResult(true, "Mobile data turned ${onOff(enabled)} (verified).")
            }
        }
        hardwareController.openSettingsPanel("mobile_network")
        return ToolExecutionResult(
            false,
            "Mobile data was NOT changed: direct control needs Shizuku ready, and JARVIS could " +
                "not verify a change. I opened mobile network settings — toggle it there."
        )
    }

    private suspend fun setLocation(enabled: Boolean): ToolExecutionResult {
        locationState()?.let { if (it == enabled) return ToolExecutionResult(true, "Location is already ${onOff(enabled)} (verified).") }
        if (shizukuRan(ShizukuAction.SetLocationEnabled(enabled))) {
            if (awaitState(enabled, ::locationState) == true) {
                return ToolExecutionResult(true, "Location turned ${onOff(enabled)} (verified).")
            }
        }
        hardwareController.openSettingsPanel("location")
        return ToolExecutionResult(
            false,
            "Location was NOT changed: direct control needs Shizuku ready, and JARVIS could " +
                "not verify a change. I opened Location settings — toggle it there."
        )
    }

    private suspend fun setDarkMode(enabled: Boolean): ToolExecutionResult {
        darkModeState()?.let { if (it == enabled) return ToolExecutionResult(true, "Dark mode is already ${onOff(enabled)} (verified).") }
        // Public UiModeManager API first (works on some versions for the calling app).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val uiMode = appContext.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
                uiMode?.setNightMode(
                    if (enabled) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO
                )
            }
            if (awaitState(enabled, ::darkModeState) == true) {
                return ToolExecutionResult(true, "Dark mode turned ${onOff(enabled)} (verified).")
            }
        }
        if (shizukuRan(ShizukuAction.SetNightModeEnabled(enabled))) {
            if (awaitState(enabled, ::darkModeState) == true) {
                return ToolExecutionResult(true, "Dark mode turned ${onOff(enabled)} (verified after the change).")
            }
        }
        hardwareController.openSettingsPanel("display")
        return ToolExecutionResult(
            false,
            "Dark mode was NOT changed: Android restricted direct night-mode control and Shizuku " +
                "could not verify a change. I opened Display settings — set Dark theme there."
        )
    }

    private suspend fun setBatterySaver(enabled: Boolean): ToolExecutionResult {
        batterySaverState()?.let { if (it == enabled) return ToolExecutionResult(true, "Battery saver is already ${onOff(enabled)} (verified).") }
        if (shizukuRan(ShizukuAction.SetBatterySaverEnabled(enabled))) {
            delay(600)
            if (batterySaverState() == enabled) {
                return ToolExecutionResult(true, "Battery saver turned ${onOff(enabled)} (verified).")
            }
        }
        hardwareController.openSettingsPanel("battery_saver")
        return ToolExecutionResult(
            false,
            "Battery saver was NOT changed: direct control needs Shizuku ready, and JARVIS could " +
                "not verify a change. I opened Battery saver settings — toggle it there."
        )
    }

    private suspend fun setScreenTimeout(minutes: Int): ToolExecutionResult {
        if (minutes !in 1..60) {
            return ToolExecutionResult(false, "Screen-off timeout must be between 1 and 60 minutes. Nothing was changed.")
        }
        val timeoutMs = screenTimeoutMsForMinutes(minutes)
        fun readBack(): Int? = runCatching {
            Settings.System.getInt(appContext.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, -1)
        }.getOrNull()
        if (Settings.System.canWrite(appContext)) {
            val wrote = runCatching {
                Settings.System.putInt(appContext.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, timeoutMs)
            }.getOrDefault(false)
            if (wrote && readBack() == timeoutMs) {
                return ToolExecutionResult(true, "Screen will turn off after $minutes minute(s) (verified).")
            }
        }
        if (shizukuRan(ShizukuAction.SetScreenTimeout(timeoutMs))) {
            delay(400)
            if (readBack() == timeoutMs) {
                return ToolExecutionResult(true, "Screen will turn off after $minutes minute(s) (verified after the change).")
            }
        }
        hardwareController.openSettingsPanel("display")
        return ToolExecutionResult(
            false,
            "Screen timeout was NOT changed: it needs Modify-system-settings permission or Shizuku. " +
                "I opened Display settings (Screen timeout/Sleep section) — set it there."
        )
    }

    // ================= apps / packages =================

    private fun resolvePackage(args: JSONObject): String? {
        val pm = appContext.packageManager
        val pkgArg = args.optString("package_name", "").trim()
        if (pkgArg.isNotBlank() && ShizukuAction.isValidPackageName(pkgArg)) {
            try {
                pm.getPackageInfo(pkgArg, 0)
                return pkgArg
            } catch (_: PackageManager.NameNotFoundException) {
                // Fall through to name matching.
            }
        }
        val spoken = args.optString("app_name", "").trim().ifBlank { pkgArg }
        if (spoken.isBlank()) return null
        if (ShizukuAction.isValidPackageName(spoken)) {
            try {
                pm.getPackageInfo(spoken, 0)
                return spoken
            } catch (_: PackageManager.NameNotFoundException) {
                // Fall through to display-name matching.
            }
        }
        val apps = appLauncher.getInstalledLaunchableApps()
        val lower = spoken.lowercase()
        val match = apps.firstOrNull { it.appName.equals(lower, ignoreCase = true) }
            ?: apps.firstOrNull { it.appName.lowercase().startsWith(lower) }
            ?: apps.firstOrNull {
                it.appName.lowercase().contains(lower) ||
                    it.packageName.lowercase().contains(lower.replace(" ", ""))
            }
        return match?.packageName
    }

    private fun appLabel(packageName: String): String = runCatching {
        val pm = appContext.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)

    private fun listInstalledApps(limit: Int): ToolExecutionResult {
        val capped = limit.coerceIn(1, 50)
        val apps = appLauncher.getInstalledLaunchableApps()
        if (apps.isEmpty()) return ToolExecutionResult(false, "No launchable apps were found.")
        val shown = apps.take(capped)
        return ToolExecutionResult(
            true,
            "Installed apps (${apps.size} total, showing ${shown.size}): " +
                shown.joinToString(", ") { it.appName } + "."
        )
    }

    private fun appInfo(args: JSONObject): ToolExecutionResult {
        val pkg = resolvePackage(args) ?: return ToolExecutionResult(
            false, "No installed app matches that name or package."
        )
        val pm = appContext.packageManager
        val info = try {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (_: PackageManager.NameNotFoundException) {
            return ToolExecutionResult(false, "Package $pkg is not installed.")
        }
        val appInfo = info.applicationInfo
        val dateFormat = SimpleDateFormat("dd MMM yyyy", Locale.US)
        @Suppress("DEPRECATION")
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
        val grantedPermissions = mutableListOf<String>()
        val requested = info.requestedPermissions
        val flags = info.requestedPermissionsFlags
        if (requested != null && flags != null) {
            for (i in requested.indices) {
                val granted = i in flags.indices &&
                    flags[i].and(PackageManager.PERMISSION_GRANTED) != 0
                if (granted) {
                    grantedPermissions += requested[i].substringAfterLast('.')
                }
            }
        }
        val enabledSetting = runCatching { pm.getApplicationEnabledSetting(pkg) }.getOrNull()
        val body = buildString {
            appendLine("${appLabel(pkg)} ($pkg)")
            appendLine("Version: ${info.versionName ?: "unknown"} (code $versionCode)")
            appendLine("Android: min API ${appInfo?.minSdkVersion}, target API ${appInfo?.targetSdkVersion}")
            appendLine("System app: ${appInfo?.flags?.and(ApplicationInfo.FLAG_SYSTEM) != 0}")
            appendLine("Enabled: ${enabledSetting == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || enabledSetting == null}")
            appendLine("Installer: ${runCatching { pm.getInstallerPackageName(pkg) }.getOrNull() ?: "unknown"}")
            if (info.firstInstallTime > 0) appendLine("Installed: ${dateFormat.format(info.firstInstallTime)}")
            if (info.lastUpdateTime > 0) appendLine("Updated: ${dateFormat.format(info.lastUpdateTime)}")
            append(
                "Granted permissions (${grantedPermissions.size}): " +
                    if (grantedPermissions.isEmpty()) "none listed"
                    else grantedPermissions.take(15).joinToString(", ") +
                        if (grantedPermissions.size > 15) "…" else ""
            )
        }
        return ToolExecutionResult(true, body)
    }

    private fun openAppSettings(args: JSONObject): ToolExecutionResult {
        val pkg = resolvePackage(args) ?: return ToolExecutionResult(false, "No installed app matches that name or package.")
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$pkg"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            ToolExecutionResult(true, "Opened App settings for ${appLabel(pkg)}.")
        } catch (e: Exception) {
            ToolExecutionResult(false, "Could not open App settings for ${appLabel(pkg)}: ${e.message}")
        }
    }

    private fun uninstallApp(args: JSONObject): ToolExecutionResult {
        val pkg = resolvePackage(args) ?: return ToolExecutionResult(false, "No installed app matches that name or package.")
        if (pkg == appContext.packageName) {
            return ToolExecutionResult(false, "JARVIS cannot uninstall itself.")
        }
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            ToolExecutionResult(
                true,
                "Android's uninstall confirmation for ${appLabel(pkg)} is open. The app will be " +
                    "removed only if you confirm there — JARVIS has not uninstalled anything yet."
            )
        } catch (e: Exception) {
            ToolExecutionResult(false, "Could not open the uninstall confirmation for ${appLabel(pkg)}: ${e.message}")
        }
    }

    private suspend fun forceStopApp(args: JSONObject): ToolExecutionResult {
        val pkg = resolvePackage(args) ?: return ToolExecutionResult(false, "No installed app matches that name or package.")
        if (pkg == appContext.packageName) {
            return ToolExecutionResult(false, "JARVIS will not force-stop itself.")
        }
        val manager = shizukuManager
        if (manager == null || !manager.isReady()) {
            return ToolExecutionResult(
                false,
                "Force-stopping ${appLabel(pkg)} needs the Shizuku privileged connection (Android " +
                    "offers no public force-stop API). Shizuku is not ready right now — say " +
                    "'permission status' for details, or force-stop it in App settings."
            )
        }
        val result = manager.execute(ShizukuAction.ForceStopPackage(pkg))
        return result.fold(
            onSuccess = { ToolExecutionResult(true, "${appLabel(pkg)} force-stopped (privileged command succeeded).") },
            onFailure = { ToolExecutionResult(false, "Force-stop did not complete: ${it.message}") }
        )
    }

    private suspend fun clearAppData(args: JSONObject): ToolExecutionResult {
        val pkg = resolvePackage(args) ?: return ToolExecutionResult(false, "No installed app matches that name or package.")
        if (pkg == appContext.packageName) {
            return ToolExecutionResult(false, "JARVIS will not clear its own data (that would erase memory/settings).")
        }
        val manager = shizukuManager
        if (manager == null || !manager.isReady()) {
            return ToolExecutionResult(
                false,
                "Clearing ${appLabel(pkg)} data needs the Shizuku privileged connection (Android " +
                    "offers no public clear-data API). Shizuku is not ready right now — say " +
                    "'permission status' for details, or clear it in App settings → Storage."
            )
        }
        val result = manager.execute(ShizukuAction.ClearPackageData(pkg))
        return result.fold(
            onSuccess = { ToolExecutionResult(true, "${appLabel(pkg)} data cleared (privileged command succeeded).") },
            onFailure = { ToolExecutionResult(false, "Clear-data did not complete: ${it.message}") }
        )
    }

    // ================= device reading =================

    private fun gb(bytes: Long): String = "%.1f GB".format(Locale.US, bytes / 1_000_000_000.0)

    private fun storageInfo(): ToolExecutionResult {
        fun block(label: String, path: String): String? {
            val stat = runCatching { StatFs(path) }.getOrNull() ?: return null
            val total = stat.totalBytes
            val free = stat.availableBytes
            return "$label: ${gb(free)} free of ${gb(total)} (${gb(total - free)} used)"
        }
        val lines = mutableListOf<String>()
        block("Internal storage", Environment.getDataDirectory().path)?.let { lines += it }
        val externalPath = Environment.getExternalStorageDirectory().path
        if (externalPath != Environment.getDataDirectory().path) {
            block("External storage", externalPath)?.let { lines += it }
        }
        // Per-app sizes need the special Usage-access grant; report honestly when absent.
        val snap = PermissionStatusManager.snapshot(appContext, shizukuManager?.status?.value)
        if (snap.usageStatsAccess) {
            val own = runCatching {
                val statsManager = appContext.getSystemService(StorageStatsManager::class.java)
                val stats = statsManager?.queryStatsForPackage(
                    UUID.DEFAULT, appContext.packageName, UserHandle.myUserHandle()
                )
                stats?.let {
                    "JARVIS itself uses ${FileController.sizeLabel(it.appBytes + it.dataBytes + it.cacheBytes)} " +
                        "(app ${FileController.sizeLabel(it.appBytes)}, data ${FileController.sizeLabel(it.dataBytes)}, " +
                        "cache ${FileController.sizeLabel(it.cacheBytes)})"
                }
            }.getOrNull()
            if (own != null) lines += own
        } else {
            lines += "Per-app storage sizes need Usage access (Settings → Special app access → Usage access); totals above are exact."
        }
        return ToolExecutionResult(true, lines.joinToString("\n"))
    }

    private fun networkStatus(): ToolExecutionResult {
        val lines = mutableListOf<String>()
        val cm = appContext.getSystemService(Context.CONNECTIVITY_MANAGER) as? ConnectivityManager
        val network = runCatching { cm?.activeNetwork }.getOrNull()
        val caps = network?.let { runCatching { cm?.getNetworkCapabilities(it) }.getOrNull() }
        if (network == null || caps == null) {
            lines += "Network: no active network reported."
        } else {
            val transports = mutableListOf<String>()
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports += "Wi-Fi"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports += "mobile data"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports += "Ethernet"
            val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            lines += "Connection: ${transports.joinToString(", ").ifBlank { "unknown transport" }}" +
                " (internet: ${if (internet) "yes" else "no"}, validated: ${if (validated) "yes" else "no"})"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val info = runCatching { wm?.connectionInfo }.getOrNull()
                val hasLocation = ContextCompat.checkSelfPermission(
                    appContext, Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                @Suppress("DEPRECATION")
                val ssid = info?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
                lines += "Wi-Fi name: ${if (ssid != null && hasLocation) ssid else "<hidden — needs Location permission>"}"
                @Suppress("DEPRECATION")
                val ip = info?.ipAddress ?: 0
                if (ip != 0) {
                    @Suppress("DEPRECATION")
                    lines += "Wi-Fi IP: ${android.text.format.Formatter.formatIpAddress(ip)}"
                }
                if (info != null) lines += "Link speed: ${info.linkSpeed} Mbps"
            }
        }
        mobileDataState()?.let { lines += "Mobile data: ${onOff(it)}" }
        airplaneState()?.let { lines += "Airplane mode: ${onOff(it)}" }
        wifiState()?.let { lines += "Wi-Fi radio: ${onOff(it)}" }
        bluetoothState()?.let { lines += "Bluetooth radio: ${onOff(it)}" }
        return ToolExecutionResult(true, lines.joinToString("\n"))
    }

    private fun systemDiagnostics(): ToolExecutionResult {
        val info = DeviceInfoProvider.collect(appContext)
        val lines = mutableListOf<String>()
        lines += DeviceInfoFormatter.format(info)
        val uptimeMs = SystemClock.elapsedRealtime()
        val upH = uptimeMs / 3_600_000
        val upM = (uptimeMs % 3_600_000) / 60_000
        lines += "Uptime: ${upH}h ${upM}m since boot • CPU cores: ${Runtime.getRuntime().availableProcessors()}"
        runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            lines += "Low memory: ${mem.lowMemory}"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val pm = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
                val headroom = pm.getCurrentThermalHeadroom()
                lines += "Thermal headroom: %.2f${if (headroom >= 1f) " (throttling now)" else ""}".format(Locale.US, headroom)
            }
        }
        runCatching {
            val sticky = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val health = sticky?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1
            val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
            val healthLabel = when (health) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheating"
                BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over-voltage"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "failure"
                BatteryManager.BATTERY_HEALTH_COLD -> "cold"
                else -> "unknown"
            }
            lines += "Battery health: $healthLabel • Plugged: ${plugged != 0}"
        }
        val ownVersion = runCatching {
            @Suppress("DEPRECATION")
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }.getOrNull() ?: "unknown"
        lines += "JARVIS version: $ownVersion"
        lines += "Accessibility: ${if (JarvisAccessibilityService.getInstance() != null) "connected" else "not enabled"}"
        val snap = PermissionStatusManager.snapshot(appContext, shizukuManager?.status?.value)
        lines += "Missing permissions: ${PermissionStatusManager.missingLabels(snap).joinToString(", ").ifBlank { "none" }}"
        lines += "Shizuku: ${shizukuManager?.status?.value?.name ?: "not wired"}"
        return ToolExecutionResult(true, lines.joinToString("\n"))
    }

    private fun systemStatus(): ToolExecutionResult {
        val info = DeviceInfoProvider.collect(appContext)
        val snap = PermissionStatusManager.snapshot(appContext, shizukuManager?.status?.value)
        val missing = PermissionStatusManager.missingLabels(snap)
        val body = DeviceInfoFormatter.format(info) +
            "\nAirplane mode: ${airplaneState()?.let { onOff(it) } ?: "unknown"}" +
            "\nLocation: ${locationState()?.let { onOff(it) } ?: "unknown"}" +
            "\nDark mode: ${darkModeState()?.let { onOff(it) } ?: "unknown (auto)"}" +
            "\nBattery saver: ${batterySaverState()?.let { onOff(it) } ?: "unknown"}" +
            "\nPermissions missing: ${if (missing.isEmpty()) "none" else missing.joinToString(", ")}" +
            "\nShizuku: ${snap.shizukuStatus?.name ?: "not wired"}"
        return ToolExecutionResult(true, body)
    }

    // ================= entry points / communication =================

    private fun openSimpleIntent(intent: Intent, label: String): ToolExecutionResult {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            ToolExecutionResult(true, "Opened $label.")
        } catch (e: Exception) {
            ToolExecutionResult(false, "Could not open $label: ${e.message}")
        }
    }

    private suspend fun openCamera(): ToolExecutionResult {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            ToolExecutionResult(true, "Opened Camera.")
        } catch (_: Exception) {
            appLauncher.openApp("Camera")
        }
    }

    private suspend fun openGallery(): ToolExecutionResult {
        val pm = appContext.packageManager
        for (pkg in listOf("com.google.android.apps.photos", "com.android.gallery3d", "com.samsung.android.gallery")) {
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return try {
                    appContext.startActivity(launch)
                    ToolExecutionResult(true, "Opened Gallery.")
                } catch (_: Exception) {
                    // try next
                }
            }
        }
        val byCategory = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_APP_GALLERY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            appContext.startActivity(byCategory)
            return ToolExecutionResult(true, "Opened Gallery.")
        } catch (_: Exception) {
            // fall through
        }
        val byName = appLauncher.openApp("Gallery")
        if (byName.success) return byName
        return appLauncher.openApp("Photos")
    }

    private fun openMessaging(): ToolExecutionResult {
        val byCategory = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_APP_MESSAGING)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            appContext.startActivity(byCategory)
            return ToolExecutionResult(true, "Opened the messaging app.")
        } catch (_: Exception) {
            // try known packages
        }
        val pm = appContext.packageManager
        for (pkg in listOf("com.google.android.apps.messaging", "com.samsung.android.messaging")) {
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    appContext.startActivity(launch)
                    return ToolExecutionResult(true, "Opened the messaging app.")
                } catch (_: Exception) {
                    // try next
                }
            }
        }
        return ToolExecutionResult(false, "No messaging app could be opened on this device.")
    }

    private fun sendSms(args: JSONObject): ToolExecutionResult {
        val message = args.optString("message", "").trim()
        if (message.isBlank()) return ToolExecutionResult(false, "The SMS message text is required.")
        var number = normalizeSmsRecipient(args.optString("phone_number", ""))
        var label = number
        if (number == null) {
            val contactName = args.optString("contact_name", "").trim()
            if (contactName.isBlank()) {
                return ToolExecutionResult(false, "A contact name or phone number is required for SMS.")
            }
            val (matches, error) = contactsCaller.findContacts(contactName)
            if (error != null) return ToolExecutionResult(false, error)
            if (matches.isEmpty()) return ToolExecutionResult(false, "No contact found matching '$contactName'.")
            val distinctNames = matches.map { it.name.lowercase() }.distinct()
            if (distinctNames.size > 1) {
                val options = matches.take(5).joinToString(", ") { "${it.name} (${it.phoneNumber})" }
                return ToolExecutionResult(false, "Multiple contacts match '$contactName': $options. Specify the exact person.")
            }
            label = matches.first().name
            number = normalizeSmsRecipient(matches.first().phoneNumber)
            if (number == null) {
                return ToolExecutionResult(false, "That contact's number is not a usable SMS number: ${matches.first().phoneNumber}")
            }
        }
        val hasSmsPermission = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasSmsPermission) {
            return ToolExecutionResult(
                false,
                "SMS permission is not granted, so no message was sent. Grant SMS permission for " +
                    "JARVIS in App permissions (say: open permission settings for SMS)."
            )
        }
        return try {
            @Suppress("DEPRECATION")
            val sms = SmsManager.getDefault()
            val parts = sms.divideMessage(message)
            if (parts.size <= 1) {
                sms.sendTextMessage(number, null, message, null, null)
            } else {
                sms.sendMultipartTextMessage(number, null, parts, null, null)
            }
            ToolExecutionResult(
                true,
                "SMS handed to Android telephony for $label ($number). Carrier delivery itself " +
                    "is not confirmed by this result."
            )
        } catch (e: Exception) {
            ToolExecutionResult(false, "SMS was NOT sent: ${e.message}")
        }
    }

    private fun onOff(enabled: Boolean): String = if (enabled) "on" else "off"

    companion object {
        /** Tools owned by this router (JarvisActionEngine delegates these after its gate). */
        val OWNED_TOOLS: Set<String> = setOf(
            "set_wifi", "set_bluetooth", "set_airplane_mode", "set_mobile_data",
            "set_location", "set_dark_mode", "set_battery_saver", "set_screen_timeout",
            "get_volume_level",
            "list_installed_apps", "get_app_info", "open_app_settings",
            "uninstall_app", "force_stop_app", "clear_app_data",
            "get_storage_info", "get_network_status", "get_system_diagnostics", "get_system_status",
            "open_camera", "open_gallery", "open_contacts", "open_dialer", "open_messaging",
            "send_sms_message",
            "list_files", "search_files", "create_folder", "copy_file", "move_file",
            "rename_file", "delete_file", "open_file",
            "get_permission_status", "open_permission_settings",
            "swipe_screen"
        )

        /** Minutes (already range-checked by the caller) → milliseconds. Pure — unit-tested. */
        fun screenTimeoutMsForMinutes(minutes: Int): Int = minutes * 60_000

        /**
         * Normalizes a spoken/typed phone number for SMS: keeps one
         * leading '+' if present, strips spaces/dashes/parens/dots,
         * requires 7–15 digits. Returns null when unusable. Pure.
         */
        fun normalizeSmsRecipient(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val hasPlus = trimmed.startsWith("+")
            val digits = trimmed.filter { it.isDigit() }
            if (digits.length !in 7..15) return null
            // Reject strings with letters (e.g. a misheard name passed as a number).
            if (trimmed.any { it.isLetter() }) return null
            return if (hasPlus) "+$digits" else digits
        }
    }
}
