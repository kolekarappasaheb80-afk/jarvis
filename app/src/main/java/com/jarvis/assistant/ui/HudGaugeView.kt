package com.jarvis.assistant.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.jarvis.assistant.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Lightweight circular holographic diagnostic gauge.
 *
 * Redraws strictly on data updates (no idle timer loop) so it uses zero CPU when idle
 * on 2 GB RAM / 32-bit ARM tablets.
 */
class HudGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Status { NOMINAL, WARN, ALERT, OFF }

    private var progress = 0f
    private var label = ""
    private var valueText = "--"
    private var status = Status.NOMINAL

    private val colorCyan = ContextCompat.getColor(context, R.color.hud_cyan)
    private val colorBright = ContextCompat.getColor(context, R.color.hud_cyan_bright)
    private val colorAmber = ContextCompat.getColor(context, R.color.hud_amber)
    private val colorRed = ContextCompat.getColor(context, R.color.hud_red)
    private val colorOff = ContextCompat.getColor(context, R.color.hud_off)
    private val colorLabel = ContextCompat.getColor(context, R.color.hud_text_label)
    private val colorGrid = ContextCompat.getColor(context, R.color.hud_grid)

    private val arcRect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        color = colorLabel
    }

    // Precomputed tick unit vectors across the 240° gauge sweep (150°..390°).
    private val tickCos = FloatArray(TICK_COUNT) { i ->
        val deg = START_ANGLE + (SWEEP_ANGLE * i / (TICK_COUNT - 1))
        cos(deg * PI / 180.0).toFloat()
    }
    private val tickSin = FloatArray(TICK_COUNT) { i ->
        val deg = START_ANGLE + (SWEEP_ANGLE * i / (TICK_COUNT - 1))
        sin(deg * PI / 180.0).toFloat()
    }

    fun setGauge(
        label: String,
        valueText: String,
        progress: Float,
        status: Status = Status.NOMINAL,
    ) {
        val clamped = progress.coerceIn(0f, 1f)
        if (this.label == label && this.valueText == valueText &&
            this.progress == clamped && this.status == status
        ) return
        this.label = label.uppercase()
        this.valueText = valueText
        this.progress = clamped
        this.status = status
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) * 0.44f

        val accent = when (status) {
            Status.NOMINAL -> colorCyan
            Status.WARN -> colorAmber
            Status.ALERT -> colorRed
            Status.OFF -> colorOff
        }

        // Subtle outer tick ring
        val tickOuter = r * 1.04f
        val tickInner = r * 0.94f
        tickPaint.strokeWidth = r * 0.025f
        for (i in 0 until TICK_COUNT) {
            val activeTick = status != Status.OFF && i <= (progress * (TICK_COUNT - 1)).toInt()
            tickPaint.color = if (activeTick) withAlpha(accent, 185) else colorGrid
            val ca = tickCos[i]
            val sa = tickSin[i]
            canvas.drawLine(
                cx + ca * tickInner,
                cy + sa * tickInner,
                cx + ca * tickOuter,
                cy + sa * tickOuter,
                tickPaint,
            )
        }

        // Recessed track arc
        val arcR = r * 0.80f
        arcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        trackPaint.strokeWidth = r * 0.11f
        trackPaint.color = withAlpha(colorCyan, 38)
        canvas.drawArc(arcRect, START_ANGLE, SWEEP_ANGLE, false, trackPaint)

        // Active value arc
        if (progress > 0f) {
            trackPaint.color = accent
            canvas.drawArc(arcRect, START_ANGLE, SWEEP_ANGLE * progress, false, trackPaint)
            // Thin inner highlight arc for holographic depth
            if (status != Status.OFF) {
                trackPaint.strokeWidth = r * 0.03f
                trackPaint.color = withAlpha(if (status == Status.NOMINAL) colorBright else accent, 210)
                canvas.drawArc(arcRect, START_ANGLE, SWEEP_ANGLE * progress, false, trackPaint)
            }
        }

        // Value readout
        valuePaint.color = if (status == Status.OFF) colorOff else colorBright
        valuePaint.textSize = r * 0.34f
        val valueY = cy - (valuePaint.descent() + valuePaint.ascent()) / 2f - r * 0.04f
        canvas.drawText(valueText, cx, valueY, valuePaint)

        // Uppercase telemetry label tucked inside lower arc opening
        if (label.isNotEmpty()) {
            labelPaint.textSize = r * 0.21f
            labelPaint.letterSpacing = 0.08f
            canvas.drawText(label, cx, cy + r * 0.68f, labelPaint)
        }
    }

    private fun withAlpha(c: Int, a: Int) =
        Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    private companion object {
        const val START_ANGLE = 150f
        const val SWEEP_ANGLE = 240f
        const val TICK_COUNT = 13
    }
}
