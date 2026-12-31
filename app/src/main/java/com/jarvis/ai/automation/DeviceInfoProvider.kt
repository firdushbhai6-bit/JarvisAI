package com.jarvis.ai.automation

import android.app.ActivityManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs

/** Read-only device snapshot (official public APIs only, no root). */
data class DeviceInfo(
    val deviceName: String,
    val androidVersion: String,
    val sdkInt: Int,
    val batteryPercent: Int?,
    val charging: Boolean?,
    val wifiEnabled: Boolean?,
    val bluetoothState: String?,
    val storageFreeGb: Double?,
    val storageTotalGb: Double?,
    val ramAvailableGb: Double?,
    val ramTotalGb: Double?
)

/** Pure formatting (unit-testable; nulls render honestly as "unknown"). */
object DeviceInfoFormatter {

    fun format(info: DeviceInfo): String {
        fun gb(v: Double?): String = v?.let { "%.1f GB".format(it) } ?: "unknown"
        return buildString {
            appendLine("Device: ${info.deviceName} • Android ${info.androidVersion} (API ${info.sdkInt})")
            appendLine("Battery: ${info.batteryPercent?.let { "$it%" } ?: "unknown"} • Charging: ${info.charging?.let { if (it) "yes" else "no" } ?: "unknown"}")
            appendLine("Wi-Fi: ${info.wifiEnabled?.let { if (it) "on" else "off" } ?: "unknown"} • Bluetooth: ${info.bluetoothState ?: "unknown"}")
            appendLine("Storage: ${gb(info.storageFreeGb)} free of ${gb(info.storageTotalGb)}")
            append("Memory: ${gb(info.ramAvailableGb)} available of ${gb(info.ramTotalGb)}")
        }
    }
}

object DeviceInfoProvider {

    fun collect(context: Context): DeviceInfo {
        val app = context.applicationContext

        val batteryIntent: Intent? = runCatching {
            app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) (level * 100 / scale) else null
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING,
            BatteryManager.BATTERY_STATUS_FULL -> true
            BatteryManager.BATTERY_STATUS_DISCHARGING,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
            else -> null
        }

        val wifiEnabled = runCatching {
            (app.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.isWifiEnabled
        }.getOrNull()

        val bluetoothState = runCatching {
            val adapter: BluetoothAdapter? =
                (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            when (adapter?.state) {
                BluetoothAdapter.STATE_ON -> "on"
                BluetoothAdapter.STATE_OFF -> "off"
                BluetoothAdapter.STATE_TURNING_ON -> "turning on"
                BluetoothAdapter.STATE_TURNING_OFF -> "turning off"
                else -> "unknown"
            }
        }.getOrNull()

        val statFs = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val storageFreeGb = statFs?.availableBytes?.let { it / 1_000_000_000.0 }
        val storageTotalGb = statFs?.totalBytes?.let { it / 1_000_000_000.0 }

        val memInfo = runCatching {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        }.getOrNull()
        val ramAvailableGb = memInfo?.availMem?.let { it / 1_000_000_000.0 }
        val ramTotalGb = memInfo?.totalMem?.let { it / 1_000_000_000.0 }

        return DeviceInfo(
            deviceName = listOf(Build.MANUFACTURER, Build.MODEL)
                .filter { !it.isNullOrBlank() }.joinToString(" ").ifBlank { "Android device" },
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            sdkInt = Build.VERSION.SDK_INT,
            batteryPercent = batteryPercent,
            charging = charging,
            wifiEnabled = wifiEnabled,
            bluetoothState = bluetoothState,
            storageFreeGb = storageFreeGb,
            storageTotalGb = storageTotalGb,
            ramAvailableGb = ramAvailableGb,
            ramTotalGb = ramTotalGb
        )
    }
}
