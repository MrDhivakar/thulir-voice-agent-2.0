package online.dhiva404.thulirai.a11y

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

/** Acts only when asked; it ignores the event stream and stores nothing. */
class ThulirAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    fun perform(action: String): Boolean = when (action) {
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "scroll_down" -> scroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        "scroll_up" -> scroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        else -> false
    }

    private fun find(node: AccessibilityNodeInfo?, depth: Int = 0, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null || depth > 40) return null
        if (match(node)) return node
        for (i in 0 until node.childCount) find(node.getChild(i), depth + 1, match)?.let { return it }
        return null
    }

    private fun scroll(action: Int): Boolean = find(rootInActiveWindow) { it.isScrollable }?.performAction(action) == true

    private fun click(node: AccessibilityNodeInfo?): Boolean {
        var current = node
        while (current != null && !current.isClickable) current = current.parent
        return current?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    fun tap(label: String): Boolean = click(
        find(rootInActiveWindow) {
            !it.isPassword && (it.text?.toString().equals(label, true) || it.contentDescription?.toString().equals(label, true))
        },
    )

    /**
     * Presses WhatsApp's Send button, but only once the compose box holds exactly
     * the approved [message], so nothing else can be sent by mistake.
     */
    suspend fun pressWhatsAppSend(packageName: String, message: String): Boolean {
        repeat(20) {
            delay(300)
            val root = rootInActiveWindow
            if (root?.packageName?.toString() == packageName) {
                val entry = root.findAccessibilityNodeInfosByViewId("$packageName:id/entry").firstOrNull()
                if (entry?.text?.toString()?.trim() == message.trim()) {
                    val send = root.findAccessibilityNodeInfosByViewId("$packageName:id/send").firstOrNull()
                    if (click(send)) return true
                }
            }
        }
        return false
    }

    companion object {
        @Volatile var instance: ThulirAccessibilityService? = null
            private set
    }
}
