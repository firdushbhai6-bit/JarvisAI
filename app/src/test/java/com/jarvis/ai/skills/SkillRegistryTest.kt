package com.jarvis.ai.skills

import com.jarvis.ai.assistant.AssistantRoute
import com.jarvis.ai.automation.DeviceInfo
import com.jarvis.ai.automation.DeviceInfoFormatter
import com.jarvis.ai.automation.DeviceTogglePolicy
import com.jarvis.ai.automation.ToggleRoute
import com.jarvis.ai.gemini.GeminiToolSchema
import com.jarvis.ai.notifications.NotificationInbox
import com.jarvis.ai.notifications.CapturedNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Skills layer integrity + assistant routing + device toggle policy +
 * notification inbox logic. The registry is the lobby's source of truth:
 * every declared backing tool must really exist, and high-risk skills
 * must carry their honest confirmation labels.
 */
class SkillRegistryTest {

    private fun schemaToolNames(): Set<String> {
        val decls = GeminiToolSchema.buildFunctionDeclarations()
        val names = mutableSetOf<String>()
        for (i in 0 until decls.length()) {
            names.add(decls.getJSONObject(i).optString("name"))
        }
        return names
    }

    @Test
    fun `every skill tool exists in the tool schema`() {
        val schema = schemaToolNames()
        val missing = SkillRegistry.ALL.flatMap { it.toolNames }.filter { it !in schema }
        assertTrue("Tools declared by skills but missing from schema: $missing", missing.isEmpty())
    }

    @Test
    fun `high risk skills carry honest confirmation labels`() {
        assertEquals(
            SkillConfirmation.SPOKEN_APPROVAL,
            SkillRegistry.byId("gmail_reply")?.confirmation
        )
        assertEquals(
            SkillConfirmation.FINANCIAL_TWO_STEP,
            SkillRegistry.byId("payments")?.confirmation
        )
        assertEquals(
            SkillConfirmation.OS_CONFIRMATION,
            SkillRegistry.byId("notifications")?.confirmation
        )
        assertEquals(
            SkillConfirmation.DIRECT_COMMAND,
            SkillRegistry.byId("device_automation")?.confirmation
        )
    }

    @Test
    fun `skill ids are unique and lookup by tool works`() {
        assertEquals(SkillRegistry.ALL.size, SkillRegistry.ALL.map { it.id }.toSet().size)
        assertEquals("gmail_reply", SkillRegistry.skillForTool("gmail_send_reply")?.id)
        assertEquals("notifications", SkillRegistry.skillForTool("read_notifications")?.id)
        assertEquals("device_info", SkillRegistry.skillForTool("get_device_info")?.id)
        assertNotNull(SkillRegistry.byId("voice"))
    }

    @Test
    fun `assistant gesture decision depends only on service running state`() {
        assertEquals(
            AssistantRoute.Decision.START_SERVICE_AND_SHOW,
            AssistantRoute.decide(serviceRunning = false)
        )
        assertEquals(
            AssistantRoute.Decision.SHOW_EXISTING_POPUP,
            AssistantRoute.decide(serviceRunning = true)
        )
    }

    @Test
    fun `toggle policy follows Android restrictions`() {
        assertEquals(ToggleRoute.TRY_OFFICIAL_API, DeviceTogglePolicy.wifiRoute(28))
        assertEquals(ToggleRoute.OPEN_SETTINGS, DeviceTogglePolicy.wifiRoute(29))
        assertEquals(ToggleRoute.OPEN_SETTINGS, DeviceTogglePolicy.wifiRoute(35))
        assertEquals(ToggleRoute.TRY_OFFICIAL_API, DeviceTogglePolicy.bluetoothRoute(32))
        assertEquals(ToggleRoute.OPEN_SETTINGS, DeviceTogglePolicy.bluetoothRoute(33))
        assertEquals(ToggleRoute.OPEN_SETTINGS, DeviceTogglePolicy.bluetoothRoute(35))
    }

    @Test
    fun `device info formatter renders values and honest unknowns`() {
        val full = DeviceInfoFormatter.format(
            DeviceInfo(
                deviceName = "Acme Phone", androidVersion = "15", sdkInt = 35,
                batteryPercent = 82, charging = true, wifiEnabled = true,
                bluetoothState = "on", storageFreeGb = 12.3, storageTotalGb = 128.0,
                ramAvailableGb = 3.1, ramTotalGb = 8.0
            )
        )
        assertTrue(full.contains("82%"))
        assertTrue(full.contains("Charging: yes"))
        assertTrue(full.contains("Wi-Fi: on"))
        assertTrue(full.contains("12.3 GB"))

        val sparse = DeviceInfoFormatter.format(
            DeviceInfo(
                deviceName = "", androidVersion = "", sdkInt = 26,
                batteryPercent = null, charging = null, wifiEnabled = null,
                bluetoothState = null, storageFreeGb = null, storageTotalGb = null,
                ramAvailableGb = null, ramTotalGb = null
            )
        )
        assertTrue(sparse.contains("unknown"))
    }

    @Test
    fun `notification inbox dedupes caps and filters`() {
        val inbox = NotificationInbox(maxSize = 3)
        fun n(key: String, pkg: String) =
            CapturedNotification(key, pkg, "T$key", "body", 1L)
        inbox.add(n("k1", "com.whatsapp"))
        inbox.add(n("k2", "com.instagram"))
        inbox.add(n("k1", "com.whatsapp")) // dedupe by key, moves to front
        assertEquals(2, inbox.size())
        assertEquals("k1", inbox.list().first().key)
        assertEquals(1, inbox.list("com.instagram").size)
        inbox.add(n("k3", "com.whatsapp"))
        inbox.add(n("k4", "com.telegram")) // exceeds cap 3 -> oldest dropped
        assertEquals(3, inbox.size())
        assertTrue(inbox.remove("k4"))
        assertEquals(null, inbox.find("k4"))
    }
}
