package com.jarvis.ai.automation

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import com.jarvis.ai.gemini.ToolExecutionResult

class HardwareController(private val context: Context) {

    fun setFlashlight(enable: Boolean): ToolExecutionResult {
        return try {
            val camMgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = camMgr.cameraIdList.firstOrNull { id ->
                camMgr.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ToolExecutionResult(false, "No camera flashlight hardware found on this device.")

            camMgr.setTorchMode(cameraId, enable)
            ToolExecutionResult(true, if (enable) "Flashlight turned ON." else "Flashlight turned OFF.")
        } catch (e: Exception) {
            ToolExecutionResult(false, "Failed to control flashlight: ${e.message}")
        }
    }

    fun setVolume(stream: String, levelPercent: Int): ToolExecutionResult {
        val audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val streamType = when (stream.lowercase()) {
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            "call", "voice" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        val max = audioMgr.getStreamMaxVolume(streamType)
        val clamped = levelPercent.coerceIn(0, 100)
        val target = ((clamped / 100.0) * max).toInt().coerceIn(0, max)
        return try {
            audioMgr.setStreamVolume(streamType, target, AudioManager.FLAG_SHOW_UI)
            ToolExecutionResult(true, "Set $stream volume to $clamped% ($target/$max).")
        } catch (e: SecurityException) {
            ToolExecutionResult(false, "Cannot change $stream volume because Do Not Disturb policy access is required.")
        }
    }

    /** Read-only counterpart of [setVolume]: current level of a stream as a percentage. */
    fun getVolumeLevel(stream: String): ToolExecutionResult {
        val audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val streamType = when (stream.lowercase()) {
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            "call", "voice" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        val max = audioMgr.getStreamMaxVolume(streamType)
        val current = audioMgr.getStreamVolume(streamType)
        val percent = if (max > 0) ((current * 100.0) / max).toInt() else 0
        return ToolExecutionResult(true, "$stream volume is at $percent% ($current/$max).")
    }

    fun setBrightness(levelPercent: Int): ToolExecutionResult {
        if (!Settings.System.canWrite(context)) {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return ToolExecutionResult(
                false,
                "Modify System Settings permission is required to change brightness. I opened the permission screen for you."
            )
        }
        val clamped = levelPercent.coerceIn(5, 100)
        val value = ((clamped / 100.0) * 255).toInt().coerceIn(10, 255)
        Settings.System.putInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
        return ToolExecutionResult(true, "Screen brightness set to $clamped%.")
    }

    fun setDoNotDisturb(enabled: Boolean): ToolExecutionResult {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return ToolExecutionResult(
                false,
                "Do Not Disturb policy access is required. I opened the DND permission settings."
            )
        }
        val filter = if (enabled) {
            NotificationManager.INTERRUPTION_FILTER_PRIORITY
        } else {
            NotificationManager.INTERRUPTION_FILTER_ALL
        }
        nm.setInterruptionFilter(filter)
        return ToolExecutionResult(true, if (enabled) "Do Not Disturb enabled." else "Do Not Disturb disabled.")
    }

    fun getBatteryStatus(): ToolExecutionResult {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10.0

        return ToolExecutionResult(
            success = true,
            message = "Battery is at $pct%, ${if (isCharging) "charging" else "discharging"}, temperature ${tempC}°C.",
            data = mapOf("percent" to pct, "charging" to isCharging, "tempC" to tempC)
        )
    }

    fun openSettingsPanel(panel: String): ToolExecutionResult {
        val intent = when (panel.lowercase()) {
            "wifi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_WIFI)
            } else Intent(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "mobile_network", "mobile_data" -> Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)
            "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "airplane" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "battery_saver" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "sound" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "overlay" -> Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            "developer" -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            "hotspot" -> Intent("android.settings.TETHER_SETTINGS")
            "data_usage" -> Intent(Settings.ACTION_DATA_USAGE_SETTINGS)
            "home" -> Intent(Settings.ACTION_HOME_SETTINGS)
            else -> Intent(Settings.ACTION_SETTINGS)
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ToolExecutionResult(
                true,
                "Opened $panel settings panel. Note: Android restricts apps from toggling system radios like Wi-Fi, Bluetooth, or Airplane Mode silently without user confirmation."
            )
        } catch (e: Exception) {
            ToolExecutionResult(false, "Unable to open $panel settings: ${e.message}")
        }
    }
}
