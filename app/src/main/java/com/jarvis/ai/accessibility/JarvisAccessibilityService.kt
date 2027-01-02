package com.jarvis.ai.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.jarvis.ai.automation.ClickTargetMatcher
import com.jarvis.ai.data.security.ScreenAwarenessMode
import java.lang.ref.WeakReference

class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        ScreenContextHolder.setAccessibilityConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (ScreenContextHolder.awarenessMode.value == ScreenAwarenessMode.CONTINUOUS) {
            captureSnapshot()
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        ScreenContextHolder.setAccessibilityConnected(false)
        if (instanceRef?.get() == this) {
            instanceRef = null
        }
    }

    fun captureSnapshot(): ScreenSnapshot {
        val root = rootInActiveWindow ?: return ScreenSnapshot()
        val pkg = root.packageName?.toString().orEmpty()
        val elements = mutableListOf<ScreenUiElement>()
        val textLines = LinkedHashSet<String>()

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 25 || elements.size >= 140) return
            // Respect privacy: never read password fields
            if (node.isPassword) return

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val cls = node.className?.toString()?.substringAfterLast('.') ?: ""

            if (text.isNotBlank() || desc.isNotBlank() || node.isEditable || node.isClickable) {
                elements.add(
                    ScreenUiElement(
                        text = text,
                        contentDescription = desc,
                        className = cls,
                        isClickable = node.isClickable,
                        isEditable = node.isEditable,
                        isFocused = node.isFocused
                    )
                )
                if (text.isNotBlank()) textLines.add(text)
                else if (desc.isNotBlank()) textLines.add(desc)
            }

            for (i in 0 until node.childCount) {
                traverse(node.getChild(i), depth + 1)
            }
        }

        traverse(root, 0)
        val snapshot = ScreenSnapshot(
            packageName = pkg,
            elements = elements,
            visibleTextSummary = textLines.joinToString("\n"),
            timestamp = System.currentTimeMillis()
        )
        ScreenContextHolder.updateSnapshot(snapshot)
        return snapshot
    }

    fun clickByLabel(label: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (label.trim().isBlank()) return false

        // Collect every plausible node first, then choose by exactness
        // (ClickTargetMatcher). The previous depth-first first-match could
        // click a wrong earlier node whose text merely CONTAINS the label
        // (e.g. "DILRUBA DILNASHEEN" for "Dil De Diya"). The actionable
        // node is the nearest clickable ancestor (the row), falling back
        // to a clickable descendant (the thumbnail) -- text-node clicks on
        // non-clickable leaves no longer silently fail.
        val candidates = mutableListOf<ClickTargetMatcher.Candidate>()
        val actionables = mutableListOf<AccessibilityNodeInfo?>()

        fun findClickableDescendant(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth <= 0) return null
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                if (child.isPassword) continue
                if (child.isClickable) return child
                findClickableDescendant(child, depth - 1)?.let { return it }
            }
            return null
        }

        fun resolveActionable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            var current: AccessibilityNodeInfo? = node
            var hops = 0
            while (current != null && hops < 12) {
                if (current.isClickable) return current
                current = current.parent
                hops++
            }
            return findClickableDescendant(node, depth = 3)
        }

        fun collect(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || node.isPassword || depth > 25 || candidates.size >= 600) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (text.isNotBlank() || desc.isNotBlank()) {
                val actionable = resolveActionable(node)
                // Only truly clickable targets compete: an exact-text node
                // with no clickable ancestor/descendant can never be tapped.
                if (actionable != null) {
                    candidates.add(ClickTargetMatcher.Candidate(text, desc, true))
                    actionables.add(actionable)
                }
            }
            for (i in 0 until node.childCount) {
                collect(node.getChild(i), depth + 1)
            }
        }

        collect(root, 0)
        val best = ClickTargetMatcher.bestIndex(label, candidates)
        if (best < 0) return false
        val targetNode = actionables.getOrNull(best) ?: return false
        return targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun scrollScreen(direction: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val action = when (direction.lowercase()) {
            "up", "left" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }

        fun findScrollable(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.isScrollable) {
                if (node.performAction(action)) return true
            }
            for (i in 0 until node.childCount) {
                if (findScrollable(node.getChild(i))) return true
            }
            return false
        }

        return findScrollable(root)
    }

    /**
     * Physical-style swipe gesture across the centre of the screen.
     * "up" moves content up (finger bottom→top), matching scroll-down
     * intent; left/right go across. Returns true when the gesture was
     * dispatched (the focused app may still ignore it).
     */
    fun swipeScreen(direction: String, distanceFraction: Float = 0.6f): Boolean {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val dx = w * (distanceFraction / 2f).coerceIn(0.05f, 0.45f)
        val dy = h * (distanceFraction / 2f).coerceIn(0.05f, 0.45f)
        val (startX, startY, endX, endY) = when (direction.lowercase()) {
            "down" -> Quad(cx, cy - dy, cx, cy + dy)
            "left" -> Quad(cx + dx, cy, cx - dx, cy)
            "right" -> Quad(cx - dx, cy, cx + dx, cy)
            else -> Quad(cx, cy + dy, cx, cy - dy) // "up" and default
        }
        val path = android.graphics.Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 300L))
            .build()
        return try {
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)

    fun typeText(text: String, submit: Boolean = false, append: Boolean = false): Pair<Boolean, String> {
        val root = rootInActiveWindow ?: return false to "No active window found."
        val targetNode = findFocusedOrEditableNode(root)
            ?: return false to "No accessible text input field found on the current screen."

        if (targetNode.isPassword) {
            return false to "Refused to type into a protected password field."
        }

        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val finalText = if (append && !targetNode.text.isNullOrBlank()) {
            "${targetNode.text} $text"
        } else {
            text
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, finalText)
        }
        val setOk = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) {
            return false to "This input field did not accept programmatic text entry."
        }

        if (submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            targetNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return true to if (submit) "Typed text and submitted." else "Typed text into input field."
    }

    private fun findFocusedOrEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) return focused

        fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || node.isPassword) return null
            if (node.isEditable) return node
            for (i in 0 until node.childCount) {
                findFirstEditable(node.getChild(i))?.let { return it }
            }
            return null
        }
        return findFirstEditable(root)
    }


    fun isWhatsAppActive(): Boolean {
        val packageName = rootInActiveWindow?.packageName?.toString() ?: return false
        return packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b"
    }

    fun typeWhatsAppMessage(message: String): Boolean {
        if (!isWhatsAppActive() || message.isBlank()) return false
        val root = rootInActiveWindow ?: return false

        fun findComposer(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val viewId = node.viewIdResourceName.orEmpty()
            val hint = node.hintText?.toString().orEmpty()
            val isComposer = node.isEditable && (
                viewId.endsWith(":id/entry") ||
                hint.contains("message", ignoreCase = true) ||
                hint.contains("संदेश", ignoreCase = true)
            )
            if (isComposer) return node

            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                val found = findComposer(child)
                if (found != null) return found
            }
            return null
        }

        val composer = findComposer(root) ?: return false
        composer.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val arguments = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                message
            )
        }
        return composer.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    fun clickWhatsAppSend(): Boolean {
        if (!isWhatsAppActive()) return false
        val root = rootInActiveWindow ?: return false

        fun findSend(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val viewId = node.viewIdResourceName.orEmpty()
            val label = (
                node.text?.toString().orEmpty() + " " +
                node.contentDescription?.toString().orEmpty()
            ).trim()

            val matches = viewId.endsWith(":id/send") ||
                label.equals("send", true) ||
                label.equals("send message", true) ||
                label.equals("भेजें", true)

            if (matches) {
                var current: AccessibilityNodeInfo? = node
                while (current != null) {
                    if (current.isClickable) return current
                    current = current.parent
                }
                return node
            }

            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                val found = findSend(child)
                if (found != null) return found
            }
            return null
        }

        val button = findSend(root) ?: return false
        return button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun performSystemAction(action: String): Boolean {
        val code = when (action.lowercase()) {
            "home" -> GLOBAL_ACTION_HOME
            "back" -> GLOBAL_ACTION_BACK
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            else -> return false
        }
        return performGlobalAction(code)
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<JarvisAccessibilityService>? = null

        fun getInstance(): JarvisAccessibilityService? = instanceRef?.get()
    }
}
