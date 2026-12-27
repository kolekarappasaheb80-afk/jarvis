package com.jarvis.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.app.KeyguardManager
import com.jarvis.assistant.apps.ScreenItem
import com.jarvis.assistant.apps.YouTubeAction
import com.jarvis.assistant.agent.SensitiveActions
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import com.jarvis.assistant.Settings
import com.jarvis.assistant.service.JarvisService
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The agent's hands and eyes. Android only lets an accessibility service read other apps'
 * screens and inject taps, so every phone action goes through here.
 */
class JarvisAccessibilityService : AccessibilityService() {

    @Volatile private var snapshot: ScreenSnapshot? = null

    private data class ReviewedClick(val node: AccessibilityNodeInfo, val clicked: CountDownLatch = CountDownLatch(1))
    @Volatile private var review: ReviewedClick? = null

    /** The task island shown at the top of the screen while Jarvis works. */
    val island by lazy { com.jarvis.assistant.ui.TaskIsland(this) }

    /** The floating bubble shown over other apps (tap to talk). */
    val bubble by lazy { com.jarvis.assistant.ui.FloatingBubble(this) }

    private val bubbleSetting = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "bubble") bubble.refresh()
    }

    /** Hides the bubble when the screen goes off and brings it back after unlocking. */
    private val lockWatcher = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            // The keyguard may lock a few seconds after the screen goes off, so the bubble waits for an unlock.
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                bubble.awaitingUnlock = true
                snapshot = null
                review = null
            } else {
                bubble.awaitingUnlock = false
            }
            bubble.refresh()
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSharedPreferences("jarvis", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(bubbleSetting)
        androidx.core.content.ContextCompat.registerReceiver(
            this, lockWatcher,
            android.content.IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT) },
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onServiceConnected() {
        instance = this
        // An enabled accessibility service is a good moment to make sure the listener is running.
        if (Settings(this).wakeWordEnabled) runCatching { JarvisService.startIfSwitchedOn(this) }
        bubble.foreground = foregroundApp()
        bubble.refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // A new screen or app: the bubble hides inside Jarvis and shows elsewhere.
        val type = event?.eventType ?: return
        if ((type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) &&
            runCatching { Settings(this).showBubble }.getOrDefault(false)) {
            val app = foregroundApp()
            if (app != null && app != bubble.foreground) { bubble.foreground = app; bubble.refresh() }
        }
        val pending = review ?: return
        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            val matched = runCatching {
                event.windowId == pending.node.windowId && event.source == pending.node
            }.getOrDefault(false)
            if (matched) pending.clicked.countDown()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        snapshot = null
        review = null
        runCatching { island.hide() }
        runCatching { bubble.hide() }
        runCatching { getSharedPreferences("jarvis", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(bubbleSetting) }
        runCatching { unregisterReceiver(lockWatcher) }
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** The package of the app window that has focus (not the keyboard, the shade or an overlay). */
    private fun foregroundApp(): String? = runCatching {
        windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            ?.root?.packageName?.toString()
    }.getOrNull()

    // ---- Observation ----

    private fun requireUnlocked() {
        val km = getSystemService(KeyguardManager::class.java)
        check(km == null || !km.isKeyguardLocked) { "Unlock the device to continue." }
    }

    fun readScreen(maxElements: Int = 300): ScreenSnapshot {
        requireUnlocked()
        return ScreenReader.capture(this, maxElements).also { snapshot = it }
    }

    private fun element(id: Int): AccessibilityNodeInfo {
        requireUnlocked()
        val seen = snapshot ?: error("Read the screen again.")
        val node = seen.elements[id] ?: error("Element unavailable.")
        val freshAndVisible = runCatching { node.refresh() && node.isVisibleToUser }.getOrDefault(false)
        check(freshAndVisible) { "The screen changed. Use the new screen list." }
        return node
    }

    /** The text or description of element [id] on the last screen read ("" if unknown). */
    fun labelOf(id: Int): String {
        val n = snapshot?.elements?.get(id) ?: return ""
        return runCatching { (n.text ?: n.contentDescription)?.toString() }.getOrNull().orEmpty()
    }

    /** Screenshot as JPEG, scaled so its width is at most [maxWidth]. Returns bytes and the scale used. */
    @RequiresApi(Build.VERSION_CODES.R)
    fun screenshot(maxWidth: Int = 720): Pair<ByteArray, Float> {
        requireUnlocked()
        check(Settings(this).allowScreenshots) { "Screenshots are turned off in Settings." }
        val targetMaxWidth = maxWidth.coerceAtLeast(1)
        val latch = CountDownLatch(1)
        var result: Pair<ByteArray, Float>? = null
        var error: String? = null
        // The whole display, like the element list, so dialogs and the keyboard are in the picture too.
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(shot: ScreenshotResult) {
                    var hw: Bitmap? = null
                    var full: Bitmap? = null
                    var scaled: Bitmap? = null
                    try {
                        hw = Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace)
                        full = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        if (full == null || full.width <= 0 || full.height <= 0) {
                            error = "could not decode screenshot"
                            return
                        }
                        val scale = (targetMaxWidth.toFloat() / full.width).coerceAtMost(1f)
                        val w = (full.width * scale).toInt().coerceAtLeast(1)
                        val h = (full.height * scale).toInt().coerceAtLeast(1)
                        scaled = Bitmap.createScaledBitmap(full, w, h, true)
                        val bytes = ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray()
                        result = bytes to scale
                    } catch (t: Throwable) {
                        error = "screenshot processing failed: ${t.message ?: t.javaClass.simpleName}"
                    } finally {
                        if (scaled != null && scaled !== full && !scaled.isRecycled) scaled.recycle()
                        if (full != null && !full.isRecycled) full.recycle()
                        if (hw != null && !hw.isRecycled) hw.recycle()
                        runCatching { shot.hardwareBuffer.close() }
                        latch.countDown()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    error = "screenshot failed (code $errorCode)"
                    latch.countDown()
                }
            })
        } catch (e: RuntimeException) {
            throw IllegalStateException("screenshot unavailable: ${e.message}", e)
        }
        val completed = try {
            latch.await(5, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("screenshot interrupted")
        }
        return result ?: throw IllegalStateException(if (!completed) "screenshot timed out" else (error ?: "screenshot failed"))
    }

    // ---- Actions ----

    private fun findAncestor(start: AccessibilityNodeInfo?, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        var current = start
        var hops = 0
        while (current != null && hops < MAX_PARENT_HOPS) {
            if (runCatching { predicate(current) }.getOrDefault(false)) return current
            current = runCatching { current.parent }.getOrNull()
            hops++
        }
        return null
    }

    private fun clampX(x: Float): Float {
        val w = resources.displayMetrics.widthPixels
        return if (w > 1) x.coerceIn(1f, (w - 1).toFloat()) else x.coerceAtLeast(0f)
    }

    private fun clampY(y: Float): Float {
        val h = resources.displayMetrics.heightPixels
        return if (h > 1) y.coerceIn(1f, (h - 1).toFloat()) else y.coerceAtLeast(0f)
    }

    private fun boundsOf(node: AccessibilityNodeInfo): Rect? {
        val r = Rect()
        if (runCatching { node.getBoundsInScreen(r) }.isFailure || r.isEmpty) return null
        return r
    }

    /**
     * Taps element [id]. A control that sends, calls, pays or deletes is only tapped when [confirmed] (the person said
     * yes in this task, or turned off "Ask before calls and messages"); otherwise the person is asked to tap it themselves.
     */
    fun tap(id: Int, canAct: () -> Boolean, confirmed: Boolean = false): String {
        val node = element(id)
        val label = runCatching {
            node.text?.toString()?.ifBlank { null } ?: node.contentDescription?.toString()
        }.getOrNull().orEmpty()
        if (!canAct()) return "Task stopped."
        if (runCatching { node.isEditable }.getOrDefault(false)) {
            val focused = runCatching {
                node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) || node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }.getOrDefault(false)
            return if (focused) "Tapped text field." else "Could not focus field."
        }
        if (SensitiveActions.needsConfirmation(label) && !confirmed) return waitForUserTap(node, label, canAct)
        // Lists often make the row clickable, not the text inside it.
        val target = findAncestor(node) { it.isClickable }
        if (target != null && runCatching { target.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
            return "Tapped [$id]."
        }
        val b = boundsOf(node) ?: return "Tap on [$id] failed."
        return if (tapAt(b.exactCenterX(), b.exactCenterY())) "Tapped [$id]." else "Tap on [$id] failed."
    }

    /** A plain tap at a screen point, for controls that ignore the accessibility click. */
    private fun tapAt(x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite()) return false
        val sx = clampX(x)
        val sy = clampY(y)
        val ex = clampX(sx + 1f)
        val ey = clampY(sy + 1f)
        return gesture(Path().apply { moveTo(sx, sy); lineTo(ex, ey) }, 60)
    }

    /** The label of the smallest listed element under the point (x, y), for checking what a tap there would press. */
    fun labelAt(x: Float, y: Float): String {
        if (!x.isFinite() || !y.isFinite()) return ""
        val r = Rect()
        val hit = snapshot?.elements?.values?.filter { n ->
            runCatching {
                n.isVisibleToUser && run { n.getBoundsInScreen(r); !r.isEmpty && r.contains(x.toInt(), y.toInt()) }
            }.getOrDefault(false)
        }?.minByOrNull { n ->
            runCatching {
                n.getBoundsInScreen(r)
                r.width().toLong() * r.height()
            }.getOrDefault(Long.MAX_VALUE)
        } ?: return ""
        return runCatching { (hit.text ?: hit.contentDescription)?.toString() }.getOrNull().orEmpty()
    }

    /** Taps the screen point (x, y), for things the element list doesn't show (seen in a screenshot). */
    fun tapPoint(x: Float, y: Float): String = if (tapAt(x, y)) "Tapped point." else "Tap failed."

    fun longPress(id: Int): String {
        val node = element(id)
        val target = findAncestor(node) { it.isLongClickable }
        if (target != null && runCatching { target.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) }.getOrDefault(false)) {
            return "Long-pressed [$id]."
        }
        val b = boundsOf(node) ?: return "Long press failed."
        val sx = clampX(b.exactCenterX())
        val sy = clampY(b.exactCenterY())
        return if (gesture(Path().apply { moveTo(sx, sy); lineTo(clampX(sx + 1f), clampY(sy + 1f)) }, 800))
            "Long-pressed [$id]." else "Long press failed."
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite()) return false
        return gesture(Path().apply {
            moveTo(clampX(x1), clampY(y1))
            lineTo(clampX(x2), clampY(y2))
        }, durationMs)
    }

    private fun gesture(path: Path, durationMs: Long): Boolean {
        requireUnlocked()
        val safeDuration = durationMs.coerceIn(1L, 60_000L)
        val latch = CountDownLatch(1)
        var ok = false
        val desc = try {
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, safeDuration))
                .build()
        } catch (_: IllegalArgumentException) {
            return false
        }
        val dispatched = try {
            dispatchGesture(desc, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { ok = true; latch.countDown() }
                override fun onCancelled(gestureDescription: GestureDescription?) { latch.countDown() }
            }, null)
        } catch (_: RuntimeException) {
            return false
        }
        if (!dispatched) return false
        return try {
            latch.await(safeDuration + 3000, TimeUnit.MILLISECONDS) && ok
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /** The person performs the final click. A matching event resumes observation exactly once. */
    private fun waitForUserTap(node: AccessibilityNodeInfo, label: String, canAct: () -> Boolean): String {
        val target = findAncestor(node) { it.isClickable } ?: return SensitiveActions.MANUAL
        val nodeWindowId = runCatching { node.windowId }.getOrNull() ?: return SensitiveActions.MANUAL
        val pending = ReviewedClick(target)
        review = pending
        try {
            android.os.Handler(mainLooper).post {
                if (canAct() && review === pending) android.widget.Toast.makeText(this,
                    "Review the screen and tap ${label.take(60).ifBlank { "the control" }} to continue.", android.widget.Toast.LENGTH_LONG).show()
            }
            val end = SystemClock.elapsedRealtime() + 30_000
            while (canAct() && SystemClock.elapsedRealtime() < end) {
                requireUnlocked()
                val clicked = try {
                    pending.clicked.await(150, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return SensitiveActions.MANUAL
                }
                if (clicked) return "Tapped by you."
                val activeWindowId = runCatching { rootInActiveWindow?.windowId }.getOrNull()
                if (activeWindowId != null && activeWindowId != nodeWindowId) break
            }
            return SensitiveActions.MANUAL
        } finally {
            if (review === pending) review = null
        }
    }

    fun tapVideoResult(id: Int, title: String): String {
        val node = element(id)
        val pkg = runCatching { node.packageName?.toString() }.getOrNull()
        val label = runCatching { (node.contentDescription ?: node.text)?.toString() }.getOrNull().orEmpty()
        val clickable = runCatching { node.isClickable }.getOrDefault(false)
        val item = ScreenItem(id, label, clickable)
        check(pkg == YouTubeAction.packageName && YouTubeAction.pickResult(listOf(item)) == item &&
            YouTubeAction.titleOf(item) == title) { "Video result changed." }
        if (runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
            return "Tapped video."
        }
        val parent = findAncestor(node) { it.isClickable }
        if (parent != null && runCatching { parent.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
            return "Tapped video."
        }
        return "Tap failed."
    }

    /** Immediately clears any pending manual-tap review wait when a task is cancelled. */
    fun cancelPendingReview() {
        review = null
    }

    /**
     * Types [text] into element [id] (or the focused field). [submit] presses Enter, which is done for search boxes only:
     * in a chat, Enter can send the message, which needs the person's confirmation like the Send button.
     */
    fun typeText(id: Int?, text: String, submit: Boolean, confirmed: Boolean = false): String {
        val node: AccessibilityNodeInfo = if (id != null) {
            element(id)
        } else {
            val fromSnapshot = readScreen().elements.values.firstOrNull {
                runCatching { it.isFocused && it.isEditable && it.refresh() && it.isVisibleToUser }.getOrDefault(false)
            }
            val fromFocus = fromSnapshot ?: runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.takeIf {
                runCatching { it.isEditable && !it.isPassword && it.refresh() && it.isVisibleToUser }.getOrDefault(false)
            }
            fromFocus ?: error("No text field is focused. Tap the field first, or pass its element_id.")
        }
        val labelId = id?.let { "[$it]" } ?: "focused field"
        check(runCatching { node.isEditable }.getOrDefault(false)) { "Element $labelId is not a text field." }
        if (runCatching { node.isPassword }.getOrDefault(false)) {
            return "Blocked: please enter passwords manually on your device."
        }
        val wasFocused = runCatching { node.isFocused }.getOrDefault(false)
        if (!wasFocused) runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        var typed = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
        if (!typed && !wasFocused) {
            // Some Compose/WebView inputs ignore SET_TEXT until tapped to activate input focus.
            if (runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                try { Thread.sleep(100) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); return "Task stopped." }
                runCatching { node.refresh() }
                typed = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
            }
        }
        if (!typed) return "Could not type into that element (is it a text field?)."
        if (!submit) return "Typed text."
        if (!confirmed && !SensitiveActions.isSearchField(node)) {
            return "Typed text. Enter was not pressed because this may send it; tap the search or send button instead."
        }
        val entered = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            runCatching { node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) }.getOrDefault(false)
        return if (entered) "Typed text and pressed enter." else "Typed text, but could not press enter; tap the search button instead."
    }

    fun scroll(id: Int?, direction: String): String {
        val dir = direction.trim().lowercase()
        if (dir !in VALID_SCROLL_DIRECTIONS) return "Unknown scroll direction '$direction'."
        val action = if (dir == "down" || dir == "right") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (id != null) {
            val target = findAncestor(element(id)) { it.isScrollable }
            if (target != null && runCatching { target.performAction(action) }.getOrDefault(false)) return "Scrolled $dir."
        }
        val scrollable = readScreen().elements.values.firstOrNull {
            runCatching { it.isScrollable && it.isVisibleToUser }.getOrDefault(false)
        }
        if (scrollable != null && runCatching { scrollable.performAction(action) }.getOrDefault(false)) return "Scrolled $dir."
        // Some apps (feeds drawn by their own views) only respond to a finger: swipe in the middle of the screen.
        val m = resources.displayMetrics
        val cx = m.widthPixels / 2f
        val cy = m.heightPixels / 2f
        val dy = m.heightPixels * 0.3f
        val dx = m.widthPixels * 0.35f
        val ok = when (dir) {
            "down" -> swipe(cx, cy + dy, cx, cy - dy, 350)
            "up" -> swipe(cx, cy - dy, cx, cy + dy, 350)
            "right" -> swipe(cx + dx, cy, cx - dx, cy, 350)
            else -> swipe(cx - dx, cy, cx + dx, cy, 350)
        }
        return if (ok) "Swiped to scroll $dir." else "Scroll unavailable."
    }

    fun pressKey(key: String): String {
        requireUnlocked()
        val action = when (key) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_TAKE_SCREENSHOT else return "Screenshots by voice need Android 9 or newer."
            "lock" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN else return "Locking by voice needs Android 9 or newer."
            else -> return "Unknown key '$key'."
        }
        return if (runCatching { performGlobalAction(action) }.getOrDefault(false)) "Pressed $key." else "Could not press $key."
    }

    /** Launches the best-matching installed app by its visible name (or package name). */
    fun openApp(name: String): String {
        requireUnlocked()
        val q = name.trim().lowercase()
        if (q.isEmpty()) return "Please specify an app name."
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = runCatching { pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL) }.getOrDefault(emptyList())
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()?.ifBlank { pkg } ?: pkg
                label to pkg
            }
            .distinctBy { it.second }
        val match = apps.firstOrNull { it.first.lowercase() == q || it.second.lowercase() == q }
            ?: apps.firstOrNull { it.first.lowercase().startsWith(q) }
            ?: apps.firstOrNull { it.first.lowercase().contains(q) || q.contains(it.first.lowercase()) }
            ?: return "No installed app matches '$name'. Installed apps include: " +
                apps.map { it.first }.sorted().take(80).joinToString(", ")
        val intent = pm.getLaunchIntentForPackage(match.second)
            ?: return "'${match.first}' has no launch screen."
        // Accessibility services are allowed to start activities from the background.
        return if (launch(intent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))) {
            "Opened ${match.first} (${match.second})."
        } else {
            "Could not open ${match.first}."
        }
    }

    /** Starts [intent] from the background (accessibility services are allowed to). False if nothing can handle it. */
    fun launch(intent: Intent): Boolean = try {
        requireUnlocked()
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    /**
     * Launches an app. Uses its launcher activity when that is known (works for apps without a default launch intent,
     * cloned apps and some manufacturer apps), otherwise the package's default launch intent.
     * True if Android accepted the launch (see [waitForForeground] to confirm).
     */
    fun openPackage(packageName: String, activity: String? = null): Boolean {
        if (activity != null) {
            val direct = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(packageName, activity).addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            if (launch(direct)) return true
        }
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return launch(intent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
    }

    /** Waits until [packageName] is the app in front, up to [timeoutMs]. Must not be called on the main thread. */
    fun waitForForeground(packageName: String, timeoutMs: Long, canAct: () -> Boolean = { true }): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs.coerceAtLeast(0L)
        while (canAct() && SystemClock.elapsedRealtime() < deadline) {
            val activePkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
            if (activePkg == packageName || foregroundApp() == packageName) return true
            try {
                Thread.sleep(150)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return false
    }

    /** Taps the visible element whose text or description is [text]. */
    fun tapByText(text: String, canAct: () -> Boolean): String {
        val query = text.trim()
        if (query.isEmpty()) return "Choose the control on your phone."
        val seen = readScreen()
        val matches = seen.elements.filterValues { node ->
            runCatching { (node.text ?: node.contentDescription)?.toString() }.getOrNull()
                ?.equals(query, ignoreCase = true) == true
        }
        val id = matches.keys.singleOrNull() ?: return "Choose the control on your phone."
        // The person said "tap <label>" themselves, which is their confirmation even for Send.
        return tap(id, canAct, confirmed = true)
    }

    companion object {
        private const val MAX_PARENT_HOPS = 20
        private val VALID_SCROLL_DIRECTIONS = setOf("up", "down", "left", "right")

        @Volatile var instance: JarvisAccessibilityService? = null
            private set
    }
}
