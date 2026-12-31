package com.jarvis.ai.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class ReminderScheduler(context: Context) {
    private val appContext = context.applicationContext
    private val alarmManager =
        appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class Item(
        val id: String,
        val title: String,
        val message: String,
        val triggerAt: Long,
        val kind: String
    )

    fun schedule(title: String, message: String, triggerAt: Long, kind: String): String {
        require(title.isNotBlank()) { "A reminder title is required." }
        require(triggerAt > System.currentTimeMillis()) {
            "The scheduled time must be in the future."
        }

        val safeKind = if (kind.equals("alarm", true)) "alarm" else "reminder"
        val item = Item(
            id = UUID.randomUUID().toString(),
            title = title.trim(),
            message = message.trim().ifBlank { title.trim() },
            triggerAt = triggerAt,
            kind = safeKind
        )

        val exact = synchronized(lock) {
            val items = readItems().toMutableList()
            items.add(item)
            writeItems(items)
            try {
                setAndroidAlarm(item)
            } catch (e: Exception) {
                writeItems(items.filterNot { it.id == item.id })
                throw e
            }
        }
        val timing = if (exact) "exact alarm" else "approximate alarm"
        return "Scheduled ${item.kind} '${item.title}' with $timing. ID: ${item.id}. " +
            "Trigger time epoch milliseconds: ${item.triggerAt}."
    }

    fun cancel(id: String): Boolean {
        synchronized(lock) {
            val items = readItems()
            val item = items.firstOrNull { it.id == id } ?: return false
            cancelAndroidAlarm(item)
            writeItems(items.filterNot { it.id == id })
            return true
        }
    }

    fun list(): String {
        val items = synchronized(lock) { readItems().sortedBy { it.triggerAt } }
        if (items.isEmpty()) return "There are no pending reminders or alarms."
        return items.joinToString("\n") {
            "${it.kind}: ${it.title}; message: ${it.message}; " +
                "triggerAtEpochMs=${it.triggerAt}; id=${it.id}"
        }
    }

    fun markDelivered(id: String) {
        synchronized(lock) {
            writeItems(readItems().filterNot { it.id == id })
        }
    }

    fun restoreAll() {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val futureItems = readItems().filter { it.triggerAt > now }
            writeItems(futureItems)
            futureItems.forEach { item ->
                try {
                    setAndroidAlarm(item)
                } catch (_: Exception) {
                    // Keep the item persisted; one failed alarm must not block others.
                }
            }
        }
    }

    private fun setAndroidAlarm(item: Item): Boolean {
        val pending = pendingIntent(item)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !alarmManager.canScheduleExactAlarms()
        ) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                item.triggerAt,
                pending
            )
            return false
        }

        return try {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                item.triggerAt,
                pending
            )
            true
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) throw e

            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                item.triggerAt,
                pending
            )
            false
        }
    }

    private fun cancelAndroidAlarm(item: Item) {
        val pending = pendingIntent(item)
        alarmManager.cancel(pending)
        pending.cancel()
    }

    private fun pendingIntent(item: Item): PendingIntent {
        val intent = Intent(appContext, ReminderReceiver::class.java).apply {
            action = ACTION_FIRE
            data = Uri.parse("jarvis-reminder://item/${item.id}")
            putExtra(EXTRA_ID, item.id)
            putExtra(EXTRA_TITLE, item.title)
            putExtra(EXTRA_MESSAGE, item.message)
            putExtra(EXTRA_KIND, item.kind)
        }
        return PendingIntent.getBroadcast(
            appContext,
            item.id.hashCode() and 0x7fffffff,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun readItems(): List<Item> {
        val array = try {
            JSONArray(prefs.getString(KEY_ITEMS, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val title = obj.optString("title")
                val triggerAt = obj.optLong("triggerAt", 0L)
                if (id.isBlank() || title.isBlank() || triggerAt <= 0L) continue
                add(
                    Item(
                        id = id,
                        title = title,
                        message = obj.optString("message", title),
                        triggerAt = triggerAt,
                        kind = obj.optString("kind", "reminder")
                    )
                )
            }
        }
    }

    private fun writeItems(items: List<Item>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("message", item.message)
                    put("triggerAt", item.triggerAt)
                    put("kind", item.kind)
                }
            )
        }
        check(prefs.edit().putString(KEY_ITEMS, array.toString()).commit()) {
            "Could not persist scheduled reminders."
        }
    }

    companion object {
        private const val PREFS = "jarvis_scheduled_items"
        private const val KEY_ITEMS = "items"
        const val ACTION_FIRE = "com.jarvis.ai.action.FIRE_REMINDER"
        const val EXTRA_ID = "reminder_id"
        const val EXTRA_TITLE = "reminder_title"
        const val EXTRA_MESSAGE = "reminder_message"
        const val EXTRA_KIND = "reminder_kind"
        private val lock = Any()
    }
}
