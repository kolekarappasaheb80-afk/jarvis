package com.jarvis.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** A numbered snapshot of what's on screen. Element ids are only valid until the next snapshot. */
class ScreenSnapshot(
    val text: String,
    val elements: Map<Int, AccessibilityNodeInfo>,
    val foregroundPackage: String?,
    val windowId: Int? = null,
    val capturedAtMs: Long = SystemClock.elapsedRealtime(),
)

object ScreenReader {
    private const val MAX_ELEMENTS = 300
    private const val MAX_TEXT = 100
    private const val MAX_DEPTH = 60

    /** [maxElements] caps how many elements are listed. Small local models get a shorter list to keep prompts short. */
    fun capture(service: AccessibilityService, maxElements: Int = MAX_ELEMENTS): ScreenSnapshot {
        val elements = LinkedHashMap<Int, AccessibilityNodeInfo>()
        val out = StringBuilder()
        val limit = maxElements.coerceAtLeast(1)
        // Every window, top first, as in the first versions: the app, and also the keyboard, permission prompts,
        // "Open with" sheets and the notification shade, which are separate windows. Reading only the app window left
        // phone control blind to them. Jarvis's own windows are skipped, and so is any window with a password field.
        val windows = runCatching { service.windows }.getOrNull().orEmpty()
            .sortedByDescending { runCatching { it.layer }.getOrDefault(0) }
        val roots = windows.mapNotNull { w ->
            val type = runCatching { w.type }.getOrNull() ?: return@mapNotNull null
            if (type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return@mapNotNull null
            val root = runCatching { w.root }.getOrNull() ?: return@mapNotNull null
            val pkg = runCatching { root.packageName?.toString() }.getOrNull()
            if (pkg == service.packageName) return@mapNotNull null
            val isActive = runCatching { w.isActive }.getOrDefault(false)
            val title = runCatching { w.title?.toString() }.getOrNull()
            val windowId = runCatching { w.id }.getOrNull()
            WindowEntry(type, isActive, title ?: pkg, windowId, root, pkg, containsSensitiveContent(root))
        }.toMutableList()

        // Android 11 / One UI can briefly return an empty windows list even when rootInActiveWindow is available.
        if (roots.isEmpty()) {
            val activeRoot = runCatching { service.rootInActiveWindow }.getOrNull()
            val activePkg = runCatching { activeRoot?.packageName?.toString() }.getOrNull()
            if (activeRoot != null && activePkg != service.packageName) {
                val windowId = runCatching { activeRoot.windowId }.getOrNull()
                roots += WindowEntry(
                    AccessibilityWindowInfo.TYPE_APPLICATION,
                    true,
                    activePkg,
                    windowId,
                    activeRoot,
                    activePkg,
                    containsSensitiveContent(activeRoot),
                )
            }
        }

        val app = roots.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
            ?: roots.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val foreground = app?.packageName
        if (roots.isEmpty()) return ScreenSnapshot("No window is open yet. Wait a moment and look again.", elements, null)

        val screen = Rect().also { service.resources.displayMetrics.let { m -> it.set(0, 0, m.widthPixels, m.heightPixels) } }
        val hasScreenBounds = !screen.isEmpty
        out.append("Screen size: ${screen.width()}x${screen.height()}. Foreground app: ${foreground ?: "unknown"}\n")
        val state = WalkState(limit)
        for (entry in roots) {
            out.append("-- ${windowType(entry.type)} window: ${entry.title} --\n")
            if (entry.isPrivate) {
                out.append("(private: this window has a password field, so its contents are not shown)\n")
                continue
            }
            walk(entry.root, 0, elements, out, screen, hasScreenBounds, state)
        }
        if (elements.size >= limit || state.visited >= MAX_INSPECTED) {
            out.append("(more elements not shown; scroll or use look_at_screen)\n")
        }
        return ScreenSnapshot(out.toString(), elements, foreground, app?.windowId)
    }

    private data class WindowEntry(
        val type: Int,
        val isActive: Boolean,
        val title: String?,
        val windowId: Int?,
        val root: AccessibilityNodeInfo,
        val packageName: String?,
        val isPrivate: Boolean,
    )

    private class WalkState(val maxElements: Int) {
        var visited = 0
    }

    private fun windowType(type: Int) = when (type) {
        AccessibilityWindowInfo.TYPE_APPLICATION -> "App"
        AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "Keyboard"
        AccessibilityWindowInfo.TYPE_SYSTEM -> "System"
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> "Divider"
        else -> "Overlay"
    }

    private fun walk(
        node: AccessibilityNodeInfo,
        depth: Int,
        elements: MutableMap<Int, AccessibilityNodeInfo>,
        out: StringBuilder,
        screen: Rect,
        hasScreenBounds: Boolean,
        state: WalkState,
    ) {
        if (depth >= MAX_DEPTH || elements.size >= state.maxElements || state.visited >= MAX_INSPECTED) return
        state.visited++
        val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
        if (!visible || safeSensitive(node)) return
        val bounds = Rect()
        if (runCatching { node.getBoundsInScreen(bounds) }.isFailure) return
        if (bounds.isEmpty || (hasScreenBounds && !Rect.intersects(bounds, screen))) return

        val text = runCatching { node.text?.toString()?.clean() }.getOrNull()
        val desc = runCatching { node.contentDescription?.toString()?.clean() }.getOrNull()
        val hint = runCatching { node.hintText?.toString()?.clean() }.getOrNull()
        val isClickable = runCatching { node.isClickable }.getOrDefault(false)
        val isLongClickable = runCatching { node.isLongClickable }.getOrDefault(false)
        val isEditable = runCatching { node.isEditable }.getOrDefault(false)
        val isScrollable = runCatching { node.isScrollable }.getOrDefault(false)
        val isCheckable = runCatching { node.isCheckable }.getOrDefault(false)
        val interesting = isClickable || isLongClickable || isEditable || isScrollable ||
            isCheckable || !text.isNullOrBlank() || !desc.isNullOrBlank()

        var childDepth = depth
        if (interesting) {
            val id = elements.size + 1
            elements[id] = node
            val flags = buildList {
                if (isClickable) add("click")
                if (isLongClickable) add("longclick")
                if (isEditable) add("edit")
                if (isScrollable) add("scroll")
                if (isCheckable) add(if (runCatching { node.isChecked }.getOrDefault(false)) "checked" else "unchecked")
                if (runCatching { node.isSelected }.getOrDefault(false)) add("selected")
                if (runCatching { node.isFocused }.getOrDefault(false)) add("focused")
                if (!runCatching { node.isEnabled }.getOrDefault(true)) add("disabled")
            }
            val className = runCatching { node.className?.toString()?.substringAfterLast('.') }.getOrNull() ?: "View"
            out.append("  ".repeat(depth.coerceAtMost(8)))
            out.append("[$id] ").append(className)
            if (!text.isNullOrBlank()) out.append(" \"").append(text).append('"')
            if (!desc.isNullOrBlank() && desc != text) out.append(" desc=\"").append(desc).append('"')
            if (!hint.isNullOrBlank() && hint != text) out.append(" hint=\"").append(hint).append('"')
            runCatching { node.viewIdResourceName?.substringAfter(":id/") }.getOrNull()?.let { out.append(" id=").append(it) }
            if (flags.isNotEmpty()) out.append(" {").append(flags.joinToString(",")).append('}')
            out.append(" @(").append(bounds.centerX()).append(',').append(bounds.centerY()).append(")\n")
            childDepth = depth + 1
        }
        val childCount = runCatching { node.childCount }.getOrDefault(0)
        for (i in 0 until childCount) {
            if (elements.size >= state.maxElements || state.visited >= MAX_INSPECTED) break
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            walk(child, childDepth, elements, out, screen, hasScreenBounds, state)
        }
    }

    private fun String.clean() = replace('\n', ' ').trim().let { if (it.length > MAX_TEXT) it.take(MAX_TEXT) + "…" else it }

    private fun safeSensitive(node: AccessibilityNodeInfo): Boolean = try {
        sensitive(node)
    } catch (_: RuntimeException) {
        // Stale or inaccessible node: skip conservatively.
        true
    }

    private fun sensitive(node: AccessibilityNodeInfo): Boolean {
        val type = node.inputType
        val variation = type and InputType.TYPE_MASK_VARIATION
        val passwordInput = when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
        return node.isPassword || passwordInput || (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive)
    }

    /**
     * A window with a password field is withheld whole, because a parent may repeat a child's text. Large screens (a
     * YouTube feed has well over a thousand views) used to be withheld too, which left phone control blind in them; now
     * only the first [MAX_INSPECTED] views are inspected, and password fields beyond them are still skipped by [walk].
     */
    internal fun containsSensitiveContent(root: AccessibilityNodeInfo): Boolean {
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0
        while (pending.isNotEmpty() && visited < MAX_INSPECTED) {
            val node = pending.removeLast()
            visited++
            val isSensitive = try {
                sensitive(node)
            } catch (_: SecurityException) {
                return true
            } catch (_: RuntimeException) {
                continue
            }
            if (isSensitive) return true
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { node.getChild(i) }.getOrNull()?.let(pending::add)
            }
        }
        return false
    }

    private const val MAX_INSPECTED = 4000
}
