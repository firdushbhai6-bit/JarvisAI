package com.jarvis.ai.automation

import com.jarvis.ai.shizuku.ShizukuStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure permission-snapshot logic: accessibility flattening parse,
 * missing-label derivation and the spoken summary. Live system checks
 * themselves need a device; these pin the reporting rules so a missing
 * grant can never be silently dropped from the report.
 */
class PermissionStatusManagerTest {

    private fun snapshot(
        microphone: Boolean = true,
        contacts: Boolean = true,
        accessibility: Boolean = true,
        mediaRead: Boolean = true,
        writeSettings: Boolean = true,
        shizuku: ShizukuStatus? = ShizukuStatus.READY,
        sdk: Int = 35
    ) = PermissionSnapshot(
        microphone = microphone,
        contacts = contacts,
        phoneCall = true,
        sendSms = true,
        camera = true,
        fineLocation = true,
        bluetoothConnect = true,
        notificationRuntime = true,
        notificationAccess = true,
        accessibility = accessibility,
        overlay = true,
        writeSettings = writeSettings,
        dndPolicyAccess = true,
        mediaRead = mediaRead,
        allFilesAccess = true,
        usageStatsAccess = true,
        batteryOptimizationIgnored = true,
        shizukuStatus = shizuku,
        sdkInt = sdk
    )

    @Test
    fun `accessibility flattening accepts full and short component forms`() {
        val pkg = "com.jarvis.ai"
        val cls = "com.jarvis.ai.accessibility.JarvisAccessibilityService"
        assertTrue(
            PermissionStatusManager.accessibilityListedIn(
                "com.android.settings/.accessibility.AccessibilityService:$pkg/$cls", pkg, cls
            )
        )
        assertTrue(
            PermissionStatusManager.accessibilityListedIn("$pkg/.accessibility.JarvisAccessibilityService", pkg, cls)
        )
        assertFalse(
            PermissionStatusManager.accessibilityListedIn("com.other.app/.SomeService", pkg, cls)
        )
        assertFalse(PermissionStatusManager.accessibilityListedIn(null, pkg, cls))
        assertFalse(PermissionStatusManager.accessibilityListedIn("", pkg, cls))
        assertFalse(PermissionStatusManager.accessibilityListedIn("   ", pkg, cls))
    }

    @Test
    fun `all-granted snapshot reports nothing missing`() {
        val snap = snapshot()
        assertTrue(PermissionStatusManager.missingLabels(snap).isEmpty())
        assertTrue(PermissionStatusManager.summaryText(snap).contains("All checked permissions are granted"))
    }

    @Test
    fun `missing grants are named exactly, including shizuku state`() {
        val snap = snapshot(
            microphone = false,
            contacts = false,
            accessibility = false,
            mediaRead = false,
            writeSettings = false,
            shizuku = ShizukuStatus.SERVICE_NOT_RUNNING
        )
        val missing = PermissionStatusManager.missingLabels(snap)
        assertEquals(
            listOf(
                "Microphone",
                "Contacts",
                "Accessibility service",
                "Modify system settings (brightness/screen timeout direct control)",
                "Media/files read access",
                "Shizuku ready (SERVICE_NOT_RUNNING)"
            ),
            missing
        )
        val text = PermissionStatusManager.summaryText(snap)
        assertTrue(text.contains("✗ Microphone: missing"))
        assertTrue(text.contains("Shizuku: SERVICE_NOT_RUNNING"))
        assertTrue(text.contains("6 permission(s) missing"))
    }

    @Test
    fun `all-files item only counts as missing on Android 11 and above`() {
        val modern = snapshot().copy(allFilesAccess = false, sdkInt = 35)
        assertTrue(PermissionStatusManager.missingLabels(modern).any { it.contains("All-files") })
        val legacy = snapshot().copy(allFilesAccess = false, sdkInt = 29)
        assertTrue(PermissionStatusManager.missingLabels(legacy).none { it.contains("All-files") })
    }

    @Test
    fun `unwired shizuku is simply not scored as missing`() {
        val snap = snapshot(shizuku = null)
        assertTrue(PermissionStatusManager.missingLabels(snap).isEmpty())
        assertFalse(PermissionStatusManager.summaryText(snap).contains("Shizuku:"))
    }
}
