package com.jarvis.assistant.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.jarvis.assistant.R
import kotlin.math.abs
import kotlin.math.sin

/**
 * Symmetric holographic audio waveform visualizer for JARVIS voice/status states.
 *
 * Lightweight by design:
 * - Zero allocations inside [onDraw].
 * - Capped at ~30 fps when active, and completely idle (zero scheduled frames) when inactive,
 *   hidden, or detached.
 */
class HudWaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Mode { IDLE, LISTENING, WORKING, OFF }

    var mode: Mode = Mode.OFF
        set(value) {
            if (field == value) return
            field = value
            removeCallbacks(frameTick)
            invalidate()
        }

    /** Normalized voice/audio level (0f..1f). */
    var level: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            if (mode == Mode.LISTENING || mode == Mode.WORKING) {
                invalidate()
            }
        }

    /** Disable for deterministic screenshots/tests. */
    var animate = true
        set(value) {
            field = value
            removeCallbacks(frameTick)
            invalidate()
        }

    private val colorCyan = ContextCompat.getColor(context, R.color.hud_cyan)
    private val colorBright = ContextCompat.getColor(context, R.color.hud_cyan_bright)
    private val colorAmber = ContextCompat.getColor(context, R.color.hud_amber)
    private val colorOff = ContextCompat.getColor(context, R.color.hud_off)

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
    }

    // Smooth bar heights (0..1) and symmetric bell envelope weighting toward center.
    private val smoothed = FloatArray(BAR_COUNT) { 0.08f }
    private val envelope = FloatArray(BAR_COUNT) { i ->
        val dist = abs(i - (BAR_COUNT - 1) / 2f) / ((BAR_COUNT - 1) / 2f)
        (1f - dist * 0.72f).coerceAtLeast(0.2f)
    }

    private val startTimeMs = SystemClock.uptimeMillis()
    private val frameTick = Runnable {
        if (animate && isActiveMode() && isAttachedToWindow && visibility == VISIBLE) {
            invalidate()
        }
    }

    private fun isActiveMode() = mode == Mode.LISTENING || mode == Mode.WORKING

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTick)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) {
            removeCallbacks(frameTick)
        } else if (animate && isActiveMode()) {
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cy = h / 2f
        val baseColor = when (mode) {
            Mode.OFF -> colorOff
            Mode.WORKING -> colorAmber
            else -> colorCyan
        }

        // Subtle horizontal baseline
        linePaint.color = withAlpha(baseColor, if (mode == Mode.OFF) 40 else 65)
        canvas.drawLine(0f, cy, w, cy, linePaint)

        val t = if (animate) (SystemClock.uptimeMillis() - startTimeMs) / 1000f else 0.5f
        val gap = w / (BAR_COUNT * 2f - 1f)
        val barWidth = (gap * 0.92f).coerceAtLeast(2f)
        val maxHalfH = h * 0.44f
        val radius = barWidth / 2f

        for (i in 0 until BAR_COUNT) {
            val env = envelope[i]
            val target = when (mode) {
                Mode.OFF -> 0.06f
                Mode.IDLE -> (0.10f + 0.06f * sin(t * 2.0f + i * 0.45f).toFloat()).coerceAtLeast(0.06f) * env
                Mode.LISTENING -> {
                    val wave = 0.5f + 0.5f * sin(t * 7.2f + i * 0.55f).toFloat()
                    val energy = (0.20f + level * 0.80f)
                    (0.14f + energy * wave * 0.86f) * env
                }
                Mode.WORKING -> {
                    val wave = 0.5f + 0.5f * sin(t * 9.0f - i * 0.65f).toFloat()
                    (0.18f + wave * 0.62f) * env
                }
            }
            val current = if (animate) smoothed[i] + (target - smoothed[i]) * 0.35f else target
            smoothed[i] = current

            val halfH = (maxHalfH * current).coerceAtLeast(1.5f)
            val left = i * (gap * 2f)
            val right = left + barWidth

            val isCore = env > 0.72f && mode != Mode.OFF
            barPaint.color = withAlpha(
                if (isCore && mode != Mode.WORKING) colorBright else baseColor,
                when (mode) {
                    Mode.OFF -> 75
                    Mode.IDLE -> 130
                    Mode.LISTENING -> (165 + current * 90).toInt()
                    Mode.WORKING -> (150 + current * 95).toInt()
                },
            )
            canvas.drawRoundRect(left, cy - halfH, right, cy + halfH, radius, radius, barPaint)
        }

        if (animate && isActiveMode() && isAttachedToWindow && visibility == VISIBLE) {
            removeCallbacks(frameTick)
            postDelayed(frameTick, FRAME_INTERVAL_MS)
        }
    }

    private fun withAlpha(c: Int, a: Int) =
        Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    private companion object {
        const val BAR_COUNT = 19
        const val FRAME_INTERVAL_MS = 33L // ~30 fps cap
    }
}
