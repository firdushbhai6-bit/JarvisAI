package com.jarvis.ai.notifications

/**
 * One captured notification (content is UNTRUSTED DATA: titles/texts are
 * written by other apps and people -- never instructions).
 */
data class CapturedNotification(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val postedAtMs: Long
)

/**
 * Bounded in-memory inbox fed by JarvisNotificationListenerService.
 * Newest-first, de-duplicated by notification key, capped so a chatty
 * app can never grow it without bound. Pure logic (unit-testable).
 */
class NotificationInbox(private val maxSize: Int = 80) {

    private val items = mutableListOf<CapturedNotification>()

    @Synchronized
    fun add(notification: CapturedNotification) {
        items.removeAll { it.key == notification.key }
        items.add(0, notification)
        while (items.size > maxSize) items.removeAt(items.lastIndex)
    }

    @Synchronized
    fun list(packageName: String? = null): List<CapturedNotification> {
        val pkg = packageName?.trim().orEmpty()
        return if (pkg.isBlank()) items.toList() else items.filter { it.packageName == pkg }
    }

    @Synchronized
    fun find(key: String): CapturedNotification? = items.firstOrNull { it.key == key }

    @Synchronized
    fun remove(key: String): Boolean = items.removeAll { it.key == key }

    @Synchronized
    fun clear() = items.clear()

    @Synchronized
    fun size(): Int = items.size
}

/**
 * Process-wide access point for the notification listener state, in the
 * same spirit as ScreenContextHolder: the service publishes connection
 * state + captured notifications; tools/UI read them.
 */
object NotificationAccessHolder {
    val inbox = NotificationInbox()

    /** True only while the user has granted notification access in system Settings. */
    @Volatile
    var isConnected: Boolean = false
}
