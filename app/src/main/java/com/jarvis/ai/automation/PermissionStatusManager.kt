package com.jarvis.ai.automation

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarvis.ai.accessibility.JarvisAccessibilityService
import com.jarvis.ai.notifications.NotificationAccessHolder
import com.jarvis.ai.shizuku.ShizukuStatus

/**
 * Live snapshot of every permission/grant JARVIS's phone-control tools
 * depend on. Derived only from real system checks — never assumed — so
 * spoken reports and the Settings card always reflect the device.
 *
 * Anything missing is reported with the exact official Android settings
 * screen that grants it ([guideIntent]); nothing is ever bypassed or
 * silently granted.
 */
data class PermissionSnapshot(
    val microphone: Boolean,
    val contacts: Boolean,
    val phoneCall: Boolean,
    val sendSms: Boolean,
    val camera: Boolean,
    val fineLocation: Boolean,
    val bluetoothConnect: Boolean,
    /** Android 13+ runtime notification permission (considered granted pre-13). */
    val notificationRuntime: Boolean,
    val notificationAccess: Boolean,
    val accessibility: Boolean,
    val overlay: Boolean,
    val writeSettings: Boolean,
    val dndPolicyAccess: Boolean,
    /** Media-read access appropriate to the running Android version. */
    val mediaRead: Boolean,
    /** "All files access" (Android 11+); false below API 30 where it does not exist. */
    val allFilesAccess: Boolean,
    val usageStatsAccess: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val shizukuStatus: ShizukuStatus?,
    val sdkInt: Int
)

object PermissionStatusManager {

    fun snapshot(context: Context, shizukuStatus: ShizukuStatus? = null): PermissionSnapshot {
        val app = context.applicationContext
        val sdk = Build.VERSION.SDK_INT

        fun granted(permission: String): Boolean =
            ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED

        val mediaRead = when {
            sdk >= Build.VERSION_CODES.TIRAMISU ->
                granted(Manifest.permission.READ_MEDIA_IMAGES) ||
                    granted(Manifest.permission.READ_MEDIA_VIDEO) ||
                    granted(Manifest.permission.READ_MEDIA_AUDIO)
            sdk >= Build.VERSION_CODES.Q -> granted(Manifest.permission.READ_EXTERNAL_STORAGE)
            else -> true // Pre-scoped-storage: install-time model, nothing to grant.
        }

        val notificationAccess = NotificationAccessHolder.isConnected ||
            runCatching {
                NotificationManagerCompat.getEnabledListenerPackages(app).contains(app.packageName)
            }.getOrDefault(false)

        val accessibility = JarvisAccessibilityService.getInstance() != null ||
            accessibilityListedIn(
                runCatching {
                    Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                }.getOrNull(),
                app.packageName,
                JarvisAccessibilityService::class.java.name
            )

        val usageStats = runCatching {
            val ops = app.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            ops.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                app.packageName
            ) == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)

        return PermissionSnapshot(
            microphone = granted(Manifest.permission.RECORD_AUDIO),
            contacts = granted(Manifest.permission.READ_CONTACTS),
            phoneCall = granted(Manifest.permission.CALL_PHONE),
            sendSms = granted(Manifest.permission.SEND_SMS),
            camera = granted(Manifest.permission.CAMERA),
            fineLocation = granted(Manifest.permission.ACCESS_FINE_LOCATION),
            bluetoothConnect = sdk < Build.VERSION_CODES.S || granted(Manifest.permission.BLUETOOTH_CONNECT),
            notificationRuntime = sdk < Build.VERSION_CODES.TIRAMISU ||
                granted(Manifest.permission.POST_NOTIFICATIONS),
            notificationAccess = notificationAccess,
            accessibility = accessibility,
            overlay = runCatching { Settings.canDrawOverlays(app) }.getOrDefault(false),
            writeSettings = runCatching { Settings.System.canWrite(app) }.getOrDefault(false),
            dndPolicyAccess = runCatching {
                (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .isNotificationPolicyAccessGranted
            }.getOrDefault(false),
            mediaRead = mediaRead,
            allFilesAccess = sdk >= Build.VERSION_CODES.R && Environment.isExternalStorageManager(),
            usageStatsAccess = usageStats,
            batteryOptimizationIgnored = runCatching {
                val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
                pm.isIgnoringBatteryOptimizations(app.packageName)
            }.getOrDefault(false),
            shizukuStatus = shizukuStatus,
            sdkInt = sdk
        )
    }

    /**
     * True when [flat] (Settings.Secure ENABLED_ACCESSIBILITY_SERVICES,
     * colon-separated flattened component names) lists our service.
     * Accepts both the fully-qualified and the "."-shortened flattening
     * forms. Pure — unit-tested.
     */
    fun accessibilityListedIn(flat: String?, packageName: String, className: String): Boolean {
        if (flat.isNullOrBlank()) return false
        val shortForm = if (className.startsWith(packageName)) {
            packageName + "/" + "." + className.removePrefix(packageName)
        } else {
            null
        }
        return flat.split(':').any { entry ->
            val e = entry.trim()
            e == "$packageName/$className" || (shortForm != null && e == shortForm) ||
                e.startsWith("$packageName/")
        }
    }

    /** Labels of everything currently missing (spoken-report friendly). Pure. */
    fun missingLabels(s: PermissionSnapshot): List<String> {
        val missing = mutableListOf<String>()
        if (!s.microphone) missing += "Microphone"
        if (!s.contacts) missing += "Contacts"
        if (!s.phoneCall) missing += "Phone (direct calls)"
        if (!s.sendSms) missing += "SMS sending"
        if (!s.camera) missing += "Camera"
        if (!s.fineLocation) missing += "Location (needed to read Wi-Fi name)"
        if (!s.bluetoothConnect) missing += "Bluetooth connect"
        if (!s.notificationRuntime) missing += "Notifications"
        if (!s.notificationAccess) missing += "Notification access (reading notifications)"
        if (!s.accessibility) missing += "Accessibility service"
        if (!s.overlay) missing += "Display over other apps"
        if (!s.writeSettings) missing += "Modify system settings (brightness/screen timeout direct control)"
        if (!s.dndPolicyAccess) missing += "Do Not Disturb access"
        if (!s.mediaRead) missing += "Media/files read access"
        if (s.sdkInt >= Build.VERSION_CODES.R && !s.allFilesAccess) missing += "All-files access (public folders)"
        if (!s.usageStatsAccess) missing += "Usage access (per-app storage sizes)"
        if (!s.batteryOptimizationIgnored) missing += "Battery-optimization exemption (background reliability)"
        if (s.shizukuStatus != null && s.shizukuStatus != ShizukuStatus.READY) missing += "Shizuku ready (${s.shizukuStatus.name})"
        return missing
    }

    /** Human/spoken summary: granted lines first, then exactly what is missing. */
    fun summaryText(s: PermissionSnapshot): String {
        fun line(label: String, ok: Boolean, hint: String) =
            (if (ok) "✓ $label: granted" else "✗ $label: missing — $hint")
        val lines = mutableListOf(
            line("Microphone", s.microphone, "grant it in App permissions"),
            line("Contacts", s.contacts, "grant Contacts in App permissions"),
            line("Phone permission (direct calls)", s.phoneCall, "grant Phone in App permissions"),
            line("SMS permission", s.sendSms, "grant SMS in App permissions"),
            line("Camera", s.camera, "grant Camera in App permissions"),
            line("Location", s.fineLocation, "grant Location in App permissions (only reading the Wi-Fi name needs it)"),
            line("Bluetooth connect", s.bluetoothConnect, "grant Nearby devices/Bluetooth in App permissions"),
            line("Notifications", s.notificationRuntime, "allow Notifications for JARVIS"),
            line(
                "Notification access", s.notificationAccess,
                "enable JARVIS under Settings → Notifications → Device & app notifications"
            ),
            line(
                "Accessibility service", s.accessibility,
                "enable JARVIS AI under Settings → Accessibility"
            ),
            line("Display over other apps (floating HUD)", s.overlay, "allow it in Special app access"),
            line(
                "Modify system settings", s.writeSettings,
                "allow it in Special app access (lets JARVIS set brightness/screen timeout directly)"
            ),
            line("Do Not Disturb access", s.dndPolicyAccess, "allow it in Do Not Disturb settings"),
            line("Media read access", s.mediaRead, "grant Photos/Videos/Music or Storage in App permissions"),
            line(
                "All-files access", s.allFilesAccess,
                "optional: grant All files access for public folders (search still works without it)"
            ),
            line(
                "Usage access", s.usageStatsAccess,
                "optional: enables per-app storage sizes in Usage access settings"
            ),
            line(
                "Battery optimization exemption", s.batteryOptimizationIgnored,
                "optional but recommended so background listening survives"
            )
        )
        s.shizukuStatus?.let { status ->
            lines += if (status == ShizukuStatus.READY) {
                "✓ Shizuku: ready"
            } else {
                "✗ Shizuku: ${status.name} — ${statusGuide(status)}"
            }
        }
        val missing = missingLabels(s)
        val header = if (missing.isEmpty()) {
            "All checked permissions are granted."
        } else {
            "${missing.size} permission(s) missing: ${missing.joinToString(", ")}."
        }
        return header + "\n" + lines.joinToString("\n")
    }

    private fun statusGuide(status: ShizukuStatus): String = when (status) {
        ShizukuStatus.NOT_INSTALLED -> "install the Shizuku app (optional — JARVIS works without it)"
        ShizukuStatus.SERVICE_NOT_RUNNING -> "open the Shizuku app and start its service"
        ShizukuStatus.PRE_V11_UNSUPPORTED -> "update Shizuku to the latest version"
        ShizukuStatus.PERMISSION_NOT_GRANTED -> "grant JARVIS permission in Shizuku (Settings → SHIZUKU card)"
        ShizukuStatus.READY -> "ready"
    }

    /**
     * Official Android settings intent that grants [kind], or null when
     * the kind is unknown. Kinds: accessibility, notification_access,
     * microphone, contacts, phone, sms, camera, location, app_permissions,
     * app_notifications, overlay, write_settings, dnd, storage, media,
     * all_files, usage_stats, battery, shizuku.
     */
    fun guideIntent(context: Context, kind: String): Intent? {
        val pkg = context.packageName
        val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$pkg"))
        return when (kind.trim().lowercase()) {
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "notification_access", "notifications_access" ->
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            "app_notifications", "notification_permission", "notifications" ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                } else appDetails
            "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                .setData(Uri.parse("package:$pkg"))
            "write_settings", "brightness", "modify_system_settings" ->
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).setData(Uri.parse("package:$pkg"))
            "dnd", "do_not_disturb" -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            "all_files", "all_files_access" ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                        .setData(Uri.parse("package:$pkg"))
                } else appDetails
            "usage_stats", "app_usage" -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            "battery", "battery_optimization" ->
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$pkg"))
            "shizuku" -> context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                ?: appDetails
            "microphone", "mic", "contacts", "phone", "call", "sms", "camera",
            "location", "storage", "media", "files", "app_permissions", "permissions" -> appDetails
            else -> null
        }
    }

    /** Opens the guide screen for [kind]; falls back to app details, then main settings. */
    fun openGuide(context: Context, kind: String): Boolean {
        val app = context.applicationContext
        val candidates = listOfNotNull(
            guideIntent(app, kind),
            guideIntent(app, "app_permissions"),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                app.startActivity(intent.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                return true
            } catch (_: Exception) {
                // Try the next fallback.
            }
        }
        return false
    }
}
