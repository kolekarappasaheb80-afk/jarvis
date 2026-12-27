package com.jarvis.assistant.agent

import org.json.JSONObject

/**
 * Pure safety and privacy guards for automated phone control:
 * - Hard step and duration limits so automation cannot run away.
 * - Repeated-action and failure-streak detection to stop loops.
 * - Redaction of obvious secrets/card numbers before screen text goes to online AI.
 */
object AutomationSafety {
    const val MIN_SAFE_STEPS = 5
    const val MAX_SAFE_STEPS = 80
    const val MAX_RUN_DURATION_MS = 5 * 60_000L // 5 minutes
    const val MAX_CONSECUTIVE_IDENTICAL = 2
    const val MAX_CONSECUTIVE_FAILURES = 5
    const val MAX_REPEAT_BLOCKS = 4

    fun clampMaxSteps(raw: Int): Int = raw.coerceIn(MIN_SAFE_STEPS, MAX_SAFE_STEPS)

    private val BEARER_TOKEN = Regex("""(?i)\bBearer\s+[A-Za-z0-9\-._~+/]+=*""")
    private val KNOWN_API_KEYS = Regex(
        """\b(?:sk-[A-Za-z0-9_-]{16,}|AIza[0-9A-Za-z_-]{20,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}|xox[baprs]-[A-Za-z0-9-]{16,})\b"""
    )
    // Matches 13-19 digit card/account numbers with optional spaces or hyphens; skips +prefixed phone numbers.
    private val CARD_OR_ACCOUNT_NUMBER = Regex("""(?<!\+)\b(?:\d[ -]?){13,19}\b""")
    // Masks explicit OTP/CVV/passcode values appearing next to their label.
    private val LABELED_SECRET = Regex(
        """(?i)\b(otp|one[- ]time(?: password| code)?|verification code|cvv|cvc|pin|passcode|password)\b(\s*(?:is|:|=|-)\s*)([A-Za-z0-9*•-]{3,16})"""
    )

    /** Masks obvious secrets, API keys, OTP/CVV values, and card-length numbers before sending screen text online. */
    fun redactForOnlineAi(text: String): String {
        if (text.isEmpty()) return text
        return text
            .let { BEARER_TOKEN.replace(it, "Bearer [redacted]") }
            .let { KNOWN_API_KEYS.replace(it, "[redacted-key]") }
            .let { LABELED_SECRET.replace(it) { m -> "${m.groupValues[1]}${m.groupValues[2]}[redacted]" } }
            .let { CARD_OR_ACCOUNT_NUMBER.replace(it, "[redacted-number]") }
    }

    /** Produces a deterministic signature for an action call so identical repeats can be detected. */
    fun signature(name: String, args: JSONObject): String =
        signature(name, args.keys().asSequence().associateWith { k -> args.opt(k) })

    fun signature(name: String, args: Map<String, Any?>): String {
        val body = args.keys.sorted().joinToString(",") { k -> "$k=${args[k]}" }
        return "$name($body)"
    }

    /**
     * Tracks repeated identical actions and failure streaks inside a single task run.
     * Prevents uncontrolled loops against broken screens, ads, or rate-limited APIs.
     */
    class RepeatedActionGuard(
        private val maxConsecutiveIdentical: Int = MAX_CONSECUTIVE_IDENTICAL,
        private val maxConsecutiveFailures: Int = MAX_CONSECUTIVE_FAILURES,
        private val maxTotalRepeatBlocks: Int = MAX_REPEAT_BLOCKS,
    ) {
        enum class Decision { ALLOW, BLOCK_REPEAT, ABORT_LOOP }

        private var lastSignature: String? = null
        private var identicalStreak = 0
        private var failureStreak = 0
        private var totalRepeatBlocks = 0

        fun checkBefore(actionSignature: String): Decision {
            if (actionSignature == lastSignature) {
                identicalStreak++
            } else {
                lastSignature = actionSignature
                identicalStreak = 1
            }
            if (identicalStreak > maxConsecutiveIdentical) {
                totalRepeatBlocks++
                return if (totalRepeatBlocks >= maxTotalRepeatBlocks) Decision.ABORT_LOOP
                else Decision.BLOCK_REPEAT
            }
            return Decision.ALLOW
        }

        /** Records whether the executed action succeeded. Returns true if the failure streak requires aborting. */
        fun recordOutcome(failed: Boolean): Boolean {
            if (failed) {
                failureStreak++
                return failureStreak >= maxConsecutiveFailures
            }
            failureStreak = 0
            return false
        }
    }
}
