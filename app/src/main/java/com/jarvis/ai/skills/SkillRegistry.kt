package com.jarvis.ai.skills

/** How much user approval an action needs before it runs. */
enum class SkillConfirmation(val label: String) {
    NONE("No confirmation"),
    DIRECT_COMMAND("Runs on your spoken command"),
    SPOKEN_APPROVAL("Your spoken approval first"),
    FINANCIAL_TWO_STEP("Two spoken confirmations"),
    OS_CONFIRMATION("Android system approval")
}

/** Runtime readiness of a skill, resolved from real device state. */
enum class SkillStatus(val label: String) {
    READY("Ready"),
    NEEDS_PERMISSION("Needs permission"),
    NEEDS_SETUP("Needs setup"),
    UNAVAILABLE("Unavailable")
}

/**
 * Structured capabilities layer: every JARVIS/MAYA capability declares
 * its name, description, required permission/setup, minimum Android
 * version, backing tools, and confirmation behaviour -- so the lobby
 * can show honest statuses and the personas' tools stay auditable
 * against this registry (see SkillRegistryTest).
 */
data class SkillDefinition(
    val id: String,
    val title: String,
    val description: String,
    val permissionLabel: String?,
    val minSdk: Int,
    val confirmation: SkillConfirmation,
    val toolNames: List<String>,
    /** Resolver key (see SkillStatusResolver). */
    val statusKey: String
)

object SkillRegistry {

    val ALL: List<SkillDefinition> = listOf(
        SkillDefinition(
            id = "voice",
            title = "Voice Commands",
            description = "Continuous listening — talk to JARVIS or MAYA hands-free",
            permissionLabel = "Microphone",
            minSdk = 26,
            confirmation = SkillConfirmation.DIRECT_COMMAND,
            toolNames = emptyList(),
            statusKey = "microphone"
        ),
        SkillDefinition(
            id = "device_automation",
            title = "Device Control",
            description = "Read the screen, tap, type, scroll and navigate apps for you",
            permissionLabel = "Accessibility Service",
            minSdk = 26,
            confirmation = SkillConfirmation.DIRECT_COMMAND,
            toolNames = listOf(
"click_ui_element", "type_text", "scroll_screen", "swipe_screen",
                "read_screen", "navigate_system", "take_screenshot"
            ),
            statusKey = "accessibility"
        ),
        SkillDefinition(
            id = "screen_awareness",
            title = "Screen Understanding",
            description = "See the current screen, only with your consent",
            permissionLabel = "MediaProjection consent",
            minSdk = 26,
            confirmation = SkillConfirmation.OS_CONFIRMATION,
            toolNames = listOf("set_screen_awareness"),
            statusKey = "screen_awareness"
        ),
        SkillDefinition(
            id = "app_control",
            title = "Apps & Links",
            description = "Open installed apps, their screens, and links",
            permissionLabel = null,
            minSdk = 26,
            confirmation = SkillConfirmation.NONE,
            toolNames = listOf(
                "open_app", "search_installed_apps", "list_installed_apps",
                "get_app_info", "open_app_settings", "open_url"
            ),
            statusKey = "always"
        ),
        SkillDefinition(
            id = "calls",
            title = "Calls & Contacts",
            description = "Find contacts and place calls to people you name",
            permissionLabel = "Contacts + Phone",
            minSdk = 26,
            confirmation = SkillConfirmation.DIRECT_COMMAND,
            toolNames = listOf(
                "find_contact", "make_call", "open_contacts", "open_dialer",
                "open_messaging", "send_sms_message"
            ),
            statusKey = "contacts"
        ),
        SkillDefinition(
            id = "whatsapp",
            title = "WhatsApp Messaging",
            description = "Send WhatsApp messages you dictate",
            permissionLabel = "Contacts",
            minSdk = 26,
            confirmation = SkillConfirmation.DIRECT_COMMAND,
            toolNames = listOf("send_whatsapp_message"),
            statusKey = "contacts"
        ),
        SkillDefinition(
            id = "gmail_read",
            title = "Gmail Reading",
            description = "Search and read email; summarize what matters",
            permissionLabel = "Google sign-in",
            minSdk = 26,
            confirmation = SkillConfirmation.NONE,
            toolNames = listOf("gmail_search_emails", "gmail_read_email", "gmail_connection_status"),
            statusKey = "gmail"
        ),
        SkillDefinition(
            id = "gmail_reply",
            title = "Gmail Replies",
            description = "Draft replies — sent only after your spoken approval",
            permissionLabel = "Google sign-in",
            minSdk = 26,
            confirmation = SkillConfirmation.SPOKEN_APPROVAL,
            toolNames = listOf("gmail_prepare_reply", "gmail_send_reply"),
            statusKey = "gmail"
        ),
        SkillDefinition(
            id = "notifications",
            title = "Notification Access",
            description = "Read and summarize notifications; dismiss/open only when you ask",
            permissionLabel = "Notification access (system grant)",
            minSdk = 26,
            confirmation = SkillConfirmation.OS_CONFIRMATION,
            toolNames = listOf("read_notifications", "dismiss_notification", "open_notification"),
            statusKey = "notifications_access"
        ),
        SkillDefinition(
            id = "web",
            title = "Web Research",
            description = "Search the web and read pages",
            permissionLabel = null,
            minSdk = 26,
            confirmation = SkillConfirmation.NONE,
            toolNames = listOf("search_web", "fetch_webpage"),
            statusKey = "always"
        ),
        SkillDefinition(
            id = "system_controls",
            title = "System Controls",
            description = "Volume, brightness, DND, torch, Wi-Fi/Bluetooth panels and settings",
            permissionLabel = "Some toggles open system settings",
            minSdk = 26,
            confirmation = SkillConfirmation.OS_CONFIRMATION,
            toolNames = listOf(
                "set_volume", "get_volume_level", "set_brightness", "set_dnd", "flashlight_control",
                "set_wifi", "set_bluetooth", "set_airplane_mode", "set_mobile_data",
                "set_location", "set_dark_mode", "set_battery_saver", "set_screen_timeout",
                "open_system_settings"
            ),
            statusKey = "always"
        ),
        SkillDefinition(
            id = "device_info",
            title = "Device Info",
            description = "Battery, storage, RAM, radios and Android version",
            permissionLabel = null,
            minSdk = 26,
            confirmation = SkillConfirmation.NONE,
            toolNames = listOf(
                "get_device_info", "get_battery_status", "get_current_time",
                "get_storage_info", "get_network_status", "get_system_diagnostics", "get_system_status"
            ),
            statusKey = "always"
        ),
        SkillDefinition(
            id = "floating",
            title = "Floating Assistant",
            description = "Bubble + popup over other apps; power-button assistant popup",
            permissionLabel = "Display over apps",
            minSdk = 26,
            confirmation = SkillConfirmation.NONE,
            toolNames = emptyList(),
            statusKey = "floating"
        ),
        SkillDefinition(
            id = "default_assistant",
            title = "Default Assistant",
            description = "Power-button gesture opens the floating popup only",
            permissionLabel = "Android Default Assistant role",
            minSdk = 29,
            confirmation = SkillConfirmation.NONE,
            toolNames = emptyList(),
            statusKey = "default_assistant"
        ),
        SkillDefinition(
            id = "termux",
            title = "Termux",
            description = "Run Termux commands and write files when you ask",
            permissionLabel = "Termux app installed",
            minSdk = 26,
            confirmation = SkillConfirmation.SPOKEN_APPROVAL,
            toolNames = listOf("run_termux_command", "write_termux_file"),
            statusKey = "termux"
        ),
        SkillDefinition(
            id = "payments",
            title = "Payments (UPI)",
            description = "Payment links stop for two spoken confirmations naming amount and recipient",
            permissionLabel = "Your UPI app's own security",
            minSdk = 26,
            confirmation = SkillConfirmation.FINANCIAL_TWO_STEP,
            toolNames = listOf("open_url"),
            statusKey = "always"
        ),
        SkillDefinition(
            id = "camera",
            title = "Camera & Media",
            description = "Camera access for supported capture actions",
            permissionLabel = "Camera",
            minSdk = 26,
            confirmation = SkillConfirmation.NONE,
            toolNames = listOf("open_camera", "open_gallery"),
            statusKey = "camera"
        ),
        SkillDefinition(
            id = "app_management",
            title = "App Management",
            description = "App details, force-stop and clear-data via Shizuku, uninstall via Android confirmation",
            permissionLabel = "Spoken approval; force-stop/clear need Shizuku",
            minSdk = 26,
            confirmation = SkillConfirmation.SPOKEN_APPROVAL,
            toolNames = listOf("force_stop_app", "clear_app_data", "uninstall_app"),
            statusKey = "shizuku"
        ),
        SkillDefinition(
            id = "files",
            title = "Storage & Files",
            description = "Search, list, create folders, copy, move, rename, delete and open files in accessible storage",
            permissionLabel = "Storage access for public folders",
            minSdk = 26,
            confirmation = SkillConfirmation.SPOKEN_APPROVAL,
            toolNames = listOf(
                "list_files", "search_files", "create_folder", "copy_file",
                "move_file", "rename_file", "delete_file", "open_file"
            ),
            statusKey = "always"
        ),
        SkillDefinition(
            id = "permissions_manager",
            title = "Permission Manager",
            description = "Live status of every permission JARVIS needs, with one-tap guides to the right Android settings screen",
            permissionLabel = "System permission screens",
            minSdk = 26,
            confirmation = SkillConfirmation.NONE,
            toolNames = listOf("get_permission_status", "open_permission_settings"),
            statusKey = "always"
        )
    )

    fun skillForTool(toolName: String): SkillDefinition? =
        ALL.firstOrNull { toolName in it.toolNames }

    fun byId(id: String): SkillDefinition? = ALL.firstOrNull { it.id == id }
}
