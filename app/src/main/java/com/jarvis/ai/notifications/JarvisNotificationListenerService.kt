package com.jarvis.ai.notifications

import android.app.PendingIntent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.ConcurrentHashMap

/**
 * NotificationListenerService: reads notifications ONLY after the user
 * explicitly grants notification access in Android Settings (the system
 * consent flow for this service type). Captured content lands in
 * [NotificationAccessHolder.inbox] for the read_notifications tool;
 * nothing is sent, replied to, or acted on automatically -- dismiss/open
 * happen only when the user asks (dismiss_notification/open_notification
 * tools), and notification text is always untrusted data.
 *
 * Our own app's notifications are skipped (avoids feedback loops with
 * the Gmail/floating alerts).
 */
class JarvisNotificationListenerService : NotificationListenerService() {

    private val pendingIntents = ConcurrentHashMap<String, PendingIntent>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        NotificationAccessHolder.isConnected = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (instance === this) instance = null
        NotificationAccessHolder.isConnected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return
        val extras = sbn.notification?.extras
        val title = extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)
            ?.toString().orEmpty()
        val text = (extras?.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)
            ?: extras?.getCharSequence(android.app.Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        NotificationAccessHolder.inbox.add(
            CapturedNotification(
                key = sbn.key,
                packageName = sbn.packageName.orEmpty(),
                title = title.take(200),
                text = text.take(600),
                postedAtMs = sbn.postTime
            )
        )
        sbn.notification?.contentIntent?.let { pendingIntents[sbn.key] = it }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        NotificationAccessHolder.inbox.remove(sbn.key)
        pendingIntents.remove(sbn.key)
    }

    /** Dismisses one notification by key (user-requested only). */
    fun dismissByKey(key: String): Boolean = runCatching {
        cancelNotification(key)
        NotificationAccessHolder.inbox.remove(key)
        pendingIntents.remove(key)
        true
    }.getOrDefault(false)

    /** Opens one notification's own content intent (user-requested only). */
    fun openByKey(key: String): Boolean {
        val pending = pendingIntents[key] ?: return false
        return runCatching {
            pending.send()
            true
        }.getOrDefault(false)
    }

    companion object {
        @Volatile
        var instance: JarvisNotificationListenerService? = null
            private set
    }
}
