package com.jarvis.ai.skills

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.jarvis.ai.JarvisApplication
import com.jarvis.ai.accessibility.JarvisAccessibilityService
import com.jarvis.ai.accessibility.ScreenContextHolder
import com.jarvis.ai.gmail.GmailConnectionState
import com.jarvis.ai.gmail.GmailUiState
import com.jarvis.ai.notifications.NotificationAccessHolder

/**
 * Resolves each skill's live status from real device state (permissions,
 * service connections, role holdings) -- never from assumptions. Also
 * maps a not-ready skill to the official Android settings page where the
 * user grants the permission (transparent setup, no hidden bypasses).
 */
object SkillStatusResolver {

    fun resolve(app: JarvisApplication, gmailState: GmailUiState?): List<Pair<SkillDefinition, SkillStatus>> =
        SkillRegistry.ALL.map { skill ->
            skill to statusFor(app, gmailState, skill.statusKey)
        }

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun statusFor(
        app: JarvisApplication,
        gmailState: GmailUiState?,
        statusKey: String
    ): SkillStatus = when (statusKey) {
        "always" -> SkillStatus.READY
        "microphone" ->
            if (granted(app, Manifest.permission.RECORD_AUDIO)) SkillStatus.READY
            else SkillStatus.NEEDS_PERMISSION
        "accessibility" ->
            if (JarvisAccessibilityService.getInstance() != null) SkillStatus.READY
            else SkillStatus.NEEDS_SETUP
        "screen_awareness" ->
            if (ScreenContextHolder.isMediaProjectionActive.value) SkillStatus.READY
            else SkillStatus.NEEDS_SETUP
        "contacts" ->
            if (granted(app, Manifest.permission.READ_CONTACTS) &&
                granted(app, Manifest.permission.CALL_PHONE)
            ) SkillStatus.READY else SkillStatus.NEEDS_PERMISSION
        "camera" ->
            if (granted(app, Manifest.permission.CAMERA)) SkillStatus.READY
            else SkillStatus.NEEDS_PERMISSION
        "overlay", "floating" ->
            if (Settings.canDrawOverlays(app)) SkillStatus.READY
            else SkillStatus.NEEDS_PERMISSION
        "shizuku" ->
            if (app.shizukuManager.status.value ==
                com.jarvis.ai.shizuku.ShizukuStatus.READY
            ) SkillStatus.READY else SkillStatus.NEEDS_SETUP
        "notifications_access" ->
            if (NotificationAccessHolder.isConnected) SkillStatus.READY
            else SkillStatus.NEEDS_SETUP
        "gmail" -> when (gmailState?.connection) {
            GmailConnectionState.CONNECTED -> SkillStatus.READY
            GmailConnectionState.NOT_CONFIGURED -> SkillStatus.UNAVAILABLE
            else -> SkillStatus.NEEDS_SETUP
        }
        "default_assistant" ->
            if (isDefaultAssistant(app)) SkillStatus.READY else SkillStatus.NEEDS_SETUP
        "termux" ->
            if (runCatching { app.termuxController.isTermuxInstalled() }.getOrDefault(false)) {
                SkillStatus.READY
            } else {
                SkillStatus.UNAVAILABLE
            }
        else -> SkillStatus.READY
    }

    /** True when this app currently holds the Android Default Assistant role. */
    fun isDefaultAssistant(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            }
        }
        val intent = Intent(Intent.ACTION_ASSIST).addCategory(Intent.CATEGORY_DEFAULT)
        val resolved = runCatching {
            context.packageManager.resolveActivity(intent, 0)
        }.getOrNull()
        return resolved?.activityInfo?.packageName == context.packageName
    }

    /**
     * The official Android settings page where the user grants what a
     * not-ready skill needs, or null when no page applies (the lobby then
     * simply shows the status). Starts a NEW_TASK activity because the
     * lobby may be reached from background-floating contexts too.
     */
    fun permissionIntent(context: Context, skill: SkillDefinition): Intent? {
        val intent = when (skill.statusKey) {
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "notifications_access" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            "overlay", "floating" -> Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            "default_assistant" -> Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            "microphone", "contacts", "camera" -> Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
            else -> null
        } ?: return null
        return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
