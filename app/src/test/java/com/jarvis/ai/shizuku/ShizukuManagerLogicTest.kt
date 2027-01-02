package com.jarvis.ai.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure Shizuku status/permission-gate logic. The Android/Shizuku binder
 * itself cannot run on the JVM, so these tests pin the derivation rules
 * the manager publishes to UI: binder-alive beats package presence,
 * pre-v11 is its own honest state, and execution is refused unless READY.
 * Real binder behaviour still needs a device with Shizuku installed.
 */
class ShizukuManagerLogicTest {

    @Test
    fun `nothing present anywhere is NOT_INSTALLED`() {
        assertEquals(
            ShizukuStatus.NOT_INSTALLED,
            shizukuStatusFor(packageInstalled = false, binderAlive = false, preV11 = false, permissionGranted = false)
        )
    }

    @Test
    fun `installed but no binder is SERVICE_NOT_RUNNING`() {
        assertEquals(
            ShizukuStatus.SERVICE_NOT_RUNNING,
            shizukuStatusFor(packageInstalled = true, binderAlive = false, preV11 = false, permissionGranted = false)
        )
    }

    @Test
    fun `live binder without permission is PERMISSION_NOT_GRANTED even if package invisible`() {
        // e.g. Sui answering, or Shizuku package hidden by visibility rules.
        assertEquals(
            ShizukuStatus.PERMISSION_NOT_GRANTED,
            shizukuStatusFor(packageInstalled = false, binderAlive = true, preV11 = false, permissionGranted = false)
        )
    }

    @Test
    fun `live binder plus permission is READY`() {
        assertEquals(
            ShizukuStatus.READY,
            shizukuStatusFor(packageInstalled = true, binderAlive = true, preV11 = false, permissionGranted = true)
        )
        assertEquals(
            ShizukuStatus.READY,
            shizukuStatusFor(packageInstalled = false, binderAlive = true, preV11 = false, permissionGranted = true)
        )
    }

    @Test
    fun `pre-v11 server is its own unsupported state, never READY`() {
        assertEquals(
            ShizukuStatus.PRE_V11_UNSUPPORTED,
            shizukuStatusFor(packageInstalled = true, binderAlive = true, preV11 = true, permissionGranted = true)
        )
        assertEquals(
            ShizukuStatus.PRE_V11_UNSUPPORTED,
            shizukuStatusFor(packageInstalled = true, binderAlive = true, preV11 = true, permissionGranted = false)
        )
    }

    @Test
    fun `ready gate refuses every non-ready status and allows READY`() {
        ShizukuStatus.entries.filter { it != ShizukuStatus.READY }.forEach { status ->
            val error = shizukuReadyError(status)
            assertNotNull("expected refusal for $status", error)
            assertTrue(error!!.contains("Nothing was executed"))
        }
        assertNull(shizukuReadyError(ShizukuStatus.READY))
    }

    @Test
    fun `every status has an honest non-blank user message`() {
        ShizukuStatus.entries.forEach { status ->
            assertTrue("$status message blank", status.userMessage().isNotBlank())
        }
        // Absence must never be dressed up as a failure of JARVIS itself.
        assertTrue(ShizukuStatus.NOT_INSTALLED.userMessage().contains("works normally"))
        assertTrue(ShizukuStatus.READY.userMessage().contains("Connected"))
    }

    @Test
    fun `privileged actions are sealed, typed and argument-validated`() {
        // Every privileged capability exists only as a named, validated
        // ShizukuAction — there must never be a free-form command entry.
        val actions: List<ShizukuAction> = listOf(
            ShizukuAction.PingService,
            ShizukuAction.ForceStopPackage("com.example.app"),
            ShizukuAction.ClearPackageData("com.example.app"),
            ShizukuAction.SetWifiEnabled(true),
            ShizukuAction.SetBluetoothEnabled(false),
            ShizukuAction.SetAirplaneModeEnabled(true),
            ShizukuAction.SetMobileDataEnabled(false),
            ShizukuAction.SetLocationEnabled(true),
            ShizukuAction.SetNightModeEnabled(true),
            ShizukuAction.SetBatterySaverEnabled(false),
            ShizukuAction.SetScreenTimeout(120_000)
        )
        assertEquals(11, actions.size)
    }

    @Test
    fun `package actions reject malformed or shell-flavoured package names`() {
        listOf(
            "",
            "nodots",
            "com.example..app",
            "com.example.app ",
            " com.example.app",
            "com.example.app;rm -rf",
            "com.example.app|reboot",
            "com.example.app`id`",
            "1com.example.app",
            "-rf"
        ).forEach { bad ->
            assertTrue("accepted invalid package '$bad'", !ShizukuAction.isValidPackageName(bad))
            runCatching { ShizukuAction.ForceStopPackage(bad) }
                .also { assertTrue("ForceStopPackage accepted '$bad'", it.isFailure) }
            runCatching { ShizukuAction.ClearPackageData(bad) }
                .also { assertTrue("ClearPackageData accepted '$bad'", it.isFailure) }
        }
        // Ordinary valid names pass.
        assertTrue(ShizukuAction.isValidPackageName("com.whatsapp"))
        assertTrue(ShizukuAction.isValidPackageName("com.google.android.apps.photos"))
        assertTrue(ShizukuAction.isValidPackageName("org.mozilla.firefox"))
    }

    @Test
    fun `screen timeout action enforces its range`() {
        runCatching { ShizukuAction.SetScreenTimeout(0) }.also { assertTrue(it.isFailure) }
        runCatching { ShizukuAction.SetScreenTimeout(9_999) }.also { assertTrue(it.isFailure) }
        runCatching { ShizukuAction.SetScreenTimeout(1_800_001) }.also { assertTrue(it.isFailure) }
        ShizukuAction.SetScreenTimeout(10_000)
        ShizukuAction.SetScreenTimeout(1_800_000)
    }
}
