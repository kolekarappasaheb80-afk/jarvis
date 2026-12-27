package com.jarvis.assistant.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationSafetyTest {
    @Test fun clampMaxStepsEnforcesSafeRange() {
        assertEquals(AutomationSafety.MIN_SAFE_STEPS, AutomationSafety.clampMaxSteps(0))
        assertEquals(AutomationSafety.MIN_SAFE_STEPS, AutomationSafety.clampMaxSteps(-10))
        assertEquals(40, AutomationSafety.clampMaxSteps(40))
        assertEquals(AutomationSafety.MAX_SAFE_STEPS, AutomationSafety.clampMaxSteps(500))
    }

    @Test fun repeatedActionGuardBlocksDuplicatesAndAbortsLoops() {
        val guard = AutomationSafety.RepeatedActionGuard(
            maxConsecutiveIdentical = 2,
            maxConsecutiveFailures = 3,
            maxTotalRepeatBlocks = 2,
        )
        val tap5 = AutomationSafety.signature("tap", mapOf("element_id" to 5))
        assertEquals(AutomationSafety.RepeatedActionGuard.Decision.ALLOW, guard.checkBefore(tap5))
        assertEquals(AutomationSafety.RepeatedActionGuard.Decision.ALLOW, guard.checkBefore(tap5))
        assertEquals(AutomationSafety.RepeatedActionGuard.Decision.BLOCK_REPEAT, guard.checkBefore(tap5))
        assertEquals(AutomationSafety.RepeatedActionGuard.Decision.ABORT_LOOP, guard.checkBefore(tap5))

        // Different action resets identical streak.
        val scroll = AutomationSafety.signature("scroll", mapOf("direction" to "down"))
        assertEquals(AutomationSafety.RepeatedActionGuard.Decision.ALLOW, guard.checkBefore(scroll))
    }

    @Test fun repeatedActionGuardAbortsAfterConsecutiveFailures() {
        val guard = AutomationSafety.RepeatedActionGuard(maxConsecutiveFailures = 3)
        assertFalse(guard.recordOutcome(true))
        assertFalse(guard.recordOutcome(true))
        assertFalse(guard.recordOutcome(false)) // success resets streak
        assertFalse(guard.recordOutcome(true))
        assertFalse(guard.recordOutcome(true))
        assertTrue(guard.recordOutcome(true))
    }

    @Test fun redactForOnlineAiMasksSecretsButPreservesPhoneNumbersAndUi() {
        val screen = """
            [1] TextView "Balance ready"
            [2] TextView "Card 4111 1111 1111 1234"
            [3] TextView "OTP: 482910"
            [4] TextView "CVV is 741"
            [5] TextView "Token Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.abc.def"
            [6] TextView "Key sk-1234567890abcdefghijklmnop"
            [7] TextView "Call +91 98765 43210"
            [8] TextView "Order 12345"
        """.trimIndent()
        val redacted = AutomationSafety.redactForOnlineAi(screen)
        assertFalse(redacted.contains("4111 1111 1111 1234"))
        assertFalse(redacted.contains("482910"))
        assertFalse(redacted.contains("741"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"))
        assertFalse(redacted.contains("sk-1234567890abcdefghijklmnop"))
        assertTrue(redacted.contains("Balance ready"))
        assertTrue(redacted.contains("+91 98765 43210"))
        assertTrue(redacted.contains("Order 12345"))
    }

    @Test fun sensitiveActionsCoversDestructiveAndHindiLabels() {
        for (label in listOf("Uninstall", "Factory reset", "Erase all", "Checkout", "Purchase", "Confirm order", "Clear data", "Remove account", "भेजें", "भुगतान", "हटाएं", "खरीदें")) {
            assertTrue(label, SensitiveActions.needsConfirmation(label))
        }
        for (label in listOf("Settings", "Home", "View cart", "Search")) {
            assertFalse(label, SensitiveActions.needsConfirmation(label))
        }
    }
}
