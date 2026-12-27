package com.jarvis.assistant.accessibility

import android.app.Application
import android.graphics.Rect
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class ScreenReaderReliabilityTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun containsSensitiveContentDetectsPasswordVariantsAndAllowsNormalText() {
        val normal = AccessibilityNodeInfo.obtain().apply {
            className = "android.widget.TextView"
            text = "Hello"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        assertFalse(ScreenReader.containsSensitiveContent(normal))

        val visiblePw = AccessibilityNodeInfo.obtain().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        assertTrue(ScreenReader.containsSensitiveContent(visiblePw))

        val webPw = AccessibilityNodeInfo.obtain().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        }
        assertTrue(ScreenReader.containsSensitiveContent(webPw))

        val pinPw = AccessibilityNodeInfo.obtain().apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        assertTrue(ScreenReader.containsSensitiveContent(pinPw))
    }

    @Test fun captureOnServiceWithoutWindowsReturnsEmptySnapshotSafely() {
        val controller = Robolectric.buildService(JarvisAccessibilityService::class.java).create()
        try {
            val snapshot = ScreenReader.capture(controller.get())
            assertTrue(snapshot.elements.isEmpty())
            assertTrue(snapshot.text.contains("No window is open yet"))
            assertTrue(snapshot.capturedAtMs >= 0L)
        } finally {
            controller.destroy()
        }
    }

    @Test fun invalidCoordinatesAndBlankQueriesFailSafely() {
        val controller = Robolectric.buildService(JarvisAccessibilityService::class.java).create()
        try {
            val svc = controller.get()
            assertEquals("", svc.labelAt(Float.NaN, 10f))
            assertEquals("Tap failed.", svc.tapPoint(Float.NaN, Float.POSITIVE_INFINITY))
            assertFalse(svc.swipe(Float.NaN, 0f, 100f, 100f, 200L))
            assertEquals("Unknown scroll direction 'diagonal'.", svc.scroll(null, "diagonal"))
            assertEquals("Please specify an app name.", svc.openApp("   "))
            assertEquals("Choose the control on your phone.", svc.tapByText("   ") { true })
        } finally {
            controller.destroy()
        }
    }

    @Test fun snapshotRejectsMissingElementAndClearedOnDestroy() {
        val controller = Robolectric.buildService(JarvisAccessibilityService::class.java).create()
        val svc = controller.get()
        svc.readScreen()
        val error = try {
            svc.tap(999, { true }, confirmed = true)
            ""
        } catch (e: IllegalStateException) {
            e.message.orEmpty()
        }
        assertEquals("Element unavailable.", error)
        assertEquals("", svc.labelOf(999))
        controller.destroy()
        assertEquals(null, JarvisAccessibilityService.instance)
    }

    @Test fun screenReaderWalkIgnoresEmptyBoundsNodesSafely() {
        val node = AccessibilityNodeInfo.obtain().apply {
            text = "Ghost"
            setBoundsInScreen(Rect(0, 0, 0, 0))
            isVisibleToUser = true
        }
        assertFalse(ScreenReader.containsSensitiveContent(node))
    }
}
