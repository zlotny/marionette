package dev.marionette.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.KeyEvent
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.marionette.core.Logger

data class ScreenNode(
    val id: Int,
    val node: AccessibilityNodeInfo,
    val text: String?,
    val role: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean?,
    val bounds: Rect,
)

class MarionetteAccessibilityService : AccessibilityService() {
    @Volatile
    var lastNodes: List<ScreenNode> = emptyList()
        private set

    override fun onServiceConnected() {
        instance = this
        Logger.i("Accessibility service connected")
        filterKeys(keyFilter != null)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean = keyFilter?.invoke(event) == true

    private fun filterKeys(on: Boolean) {
        val info = serviceInfo ?: return
        val flags = if (on) info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS else info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        if (flags == info.flags) return
        info.flags = flags
        runCatching { serviceInfo = info }.onFailure { Logger.w("Key filter toggle failed", it) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun forgetScreen() {
        lastNodes = emptyList()
    }

    fun foregroundPackage(): String? = rootInActiveWindow?.packageName?.toString()

    fun visiblePackages(): Set<String> = windows.asSequence()
        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .mapNotNull { it.root?.packageName?.toString() }
        .toSet()

    @Volatile
    var lastPackage: String? = null
        private set

    fun snapshot(maxNodes: Int, blocked: Set<String> = emptySet(), remember: Boolean = true): List<ScreenNode> {
        val active = rootInActiveWindow
        val fallback = windows.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .mapNotNull { it.root }
            .filter { it.packageName != active?.packageName }
        for (root in sequenceOf(active).filterNotNull() + fallback) {
            if (root.packageName?.toString() in blocked) continue
            val nodes = snapshot(root, maxNodes)
            if (nodes.isNotEmpty()) {
                lastPackage = root.packageName?.toString()
                return nodes.also { if (remember) lastNodes = it }
            }
        }
        lastPackage = active?.packageName?.toString()
        return emptyList<ScreenNode>().also { if (remember) lastNodes = it }
    }

    private fun snapshot(root: AccessibilityNodeInfo, maxNodes: Int): List<ScreenNode> {
        val out = mutableListOf<ScreenNode>()
        val screen = Rect().also { root.getBoundsInScreen(it) }
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || out.size >= maxNodes || depth > 60) return
            if (!node.isVisibleToUser) return
            val text = listOfNotNull(
                node.text?.toString()?.takeIf { it.isNotBlank() && !node.isPassword },
                node.contentDescription?.toString()?.takeIf { it.isNotBlank() },
                node.hintText?.toString()?.takeIf { it.isNotBlank() && node.text.isNullOrBlank() }?.let { "hint: $it" },
            ).distinct().joinToString(" | ").take(200).ifBlank { null }
            val interesting = node.isClickable || node.isEditable || node.isScrollable || node.isCheckable || text != null
            if (interesting) {
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                if (Rect.intersects(bounds, screen)) {
                    out += ScreenNode(
                        id = out.size + 1,
                        node = node,
                        text = text,
                        role = node.className?.toString()?.substringAfterLast('.') ?: "View",
                        clickable = node.isClickable || node.isLongClickable,
                        editable = node.isEditable,
                        scrollable = node.isScrollable,
                        checked = if (node.isCheckable) node.isChecked else null,
                        bounds = bounds,
                    )
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out
    }

    fun click(node: AccessibilityNodeInfo, long: Boolean = false): Boolean {
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if ((if (long) current.isLongClickable else current.isClickable) && current.performAction(action)) return true
            current = current.parent
        }
        return false
    }

    fun type(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun submit(node: AccessibilityNodeInfo): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)

    fun scroll(node: AccessibilityNodeInfo?, forward: Boolean): Boolean {
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val target = node ?: lastNodes.firstOrNull { it.scrollable }?.node ?: return false
        var current: AccessibilityNodeInfo? = target
        while (current != null) {
            if (current.isScrollable && current.performAction(action)) return true
            current = current.parent
        }
        return false
    }

    companion object {
        @Volatile
        var instance: MarionetteAccessibilityService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val me = ComponentName(context, MarionetteAccessibilityService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        @Volatile
        var keyFilter: ((KeyEvent) -> Boolean)? = null
            set(value) {
                field = value
                instance?.let { service -> service.mainExecutor.execute { service.filterKeys(value != null) } }
            }

        @Volatile
        private var lockedAt = 0L

        val lockedRecently: Boolean get() = lockedAt > 0 && SystemClock.elapsedRealtime() - lockedAt < LOCK_GRACE_MILLIS

        fun lockScreen(): Boolean {
            lockedAt = SystemClock.elapsedRealtime()
            val locked = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
            Logger.i("Lock screen: $locked")
            return locked
        }

        private const val LOCK_GRACE_MILLIS = 3_000L
    }
}
