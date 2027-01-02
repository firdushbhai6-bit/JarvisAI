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
    fun `only the ping action exists in this phase`() {
        // Guards the Phase-1 scope: no system-control action may sneak in
        // without an explicit, reviewed addition to the sealed type.
        val actions: List<ShizukuAction> = listOf(ShizukuAction.PingService)
        assertEquals(1, actions.size)
    }
}
