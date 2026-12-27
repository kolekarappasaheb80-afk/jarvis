package com.jarvis.assistant.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.jarvis.assistant.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Deep-blue holographic JARVIS Arc Reactor view.
 *
 * Designed for low CPU/memory overhead on Android 11 / 2 GB RAM devices:
 * - Zero allocations inside [onDraw]; paints, bounds, trig tables, and glow shaders are cached.
 * - No software layer or BlurMaskFilter.
 * - Capped at ~30 fps while active, and stops scheduling frames when [Mode.OFF], detached, or hidden.
 * - Automatically switches to a compact emblem layout at small sizes (such as the task island).
 */
class ArcReactorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Mode { OFF, IDLE, LISTENING, WORKING }

    var mode: Mode = Mode.OFF
        set(value) {
            if (field == value) return
            field = value
            cachedMode = null
            invalidate()
        }

    /** Optional normalized audio energy (0f..1f) used to subtly pulse the core while listening/speaking. */
    var level: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            if (animate && mode != Mode.OFF && isShown) invalidate()
        }

    /** Disable for screenshots/tests so a single deterministic frame is drawn. */
    var animate = true
        set(value) {
            field = value
            removeCallbacks(frameTick)
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val colorOff = ContextCompat.getColor(context, R.color.hud_off)
    private val colorCyan = ContextCompat.getColor(context, R.color.hud_cyan)
    private val colorCyanBright = ContextCompat.getColor(context, R.color.hud_cyan_bright)
    private val colorBlue = ContextCompat.getColor(context, R.color.hud_blue)
    private val colorAmber = ContextCompat.getColor(context, R.color.hud_amber)
    private val colorBgDeep = ContextCompat.getColor(context, R.color.hud_bg_deep)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcRect = RectF()
    private val startTimeMs = SystemClock.uptimeMillis()

    private var cachedRadius = -1f
    private var cachedMode: Mode? = null
    private var coreShader: RadialGradient? = null

    private val frameTick = Runnable {
        if (animate && mode != Mode.OFF && isAttachedToWindow && visibility == VISIBLE) {
            invalidate()
        }
    }

    // Precomputed unit-circle cos/sin tables (zero trig work per tick for static ticks & coil segments).
    private val tickCos = FloatArray(TICK_COUNT) { i -> cos(2.0 * PI * i / TICK_COUNT).toFloat() }
    private val tickSin = FloatArray(TICK_COUNT) { i -> sin(2.0 * PI * i / TICK_COUNT).toFloat() }
    private val coilCos = FloatArray(COIL_COUNT) { i -> cos(2.0 * PI * i / COIL_COUNT).toFloat() }
    private val coilSin = FloatArray(COIL_COUNT) { i -> sin(2.0 * PI * i / COIL_COUNT).toFloat() }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTick)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        removeCallbacks(frameTick)
        if (visibility == VISIBLE && animate && mode != Mode.OFF) invalidate()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) {
            removeCallbacks(frameTick)
        } else if (animate && mode != Mode.OFF) {
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val minDim = min(w, h).toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = minDim * 0.48f
        val t = if (animate) (SystemClock.uptimeMillis() - startTimeMs) / 1000f else 0.4f

        val primary = when (mode) {
            Mode.OFF -> colorOff
            Mode.WORKING -> colorAmber
            else -> colorCyan
        }
        val bright = when (mode) {
            Mode.OFF -> colorOff
            Mode.WORKING -> Color.rgb(255, 224, 150)
            else -> colorCyanBright
        }

        ensureGlowShader(cx, cy, r, primary)

        if (minDim < COMPACT_THRESHOLD_DP * density) {
            drawCompact(canvas, cx, cy, r, t, primary, bright)
        } else {
            drawFullReactor(canvas, cx, cy, r, t, primary, bright)
        }

        if (animate && mode != Mode.OFF && isAttachedToWindow && visibility == VISIBLE) {
            removeCallbacks(frameTick)
            postDelayed(frameTick, FRAME_INTERVAL_MS)
        }
    }

    private fun ensureGlowShader(cx: Float, cy: Float, r: Float, primary: Int) {
        if (cachedRadius == r && cachedMode == mode && coreShader != null) return
        cachedRadius = r
        cachedMode = mode
        val alphaCenter = when (mode) {
            Mode.OFF -> 32
            Mode.IDLE -> 95
            Mode.LISTENING -> 140
            Mode.WORKING -> 125
        }
        coreShader = RadialGradient(
            cx,
            cy,
            r * 0.92f,
            intArrayOf(
                withAlpha(primary, alphaCenter),
                withAlpha(primary, alphaCenter / 4),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
        glowPaint.shader = coreShader
    }

    private fun drawCompact(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        t: Float,
        primary: Int,
        bright: Int,
    ) {
        canvas.drawCircle(cx, cy, r * 0.9f, glowPaint)

        val coreR = r * 0.46f
        val ringR = r * 0.78f
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeWidth = r * 0.10f

        when (mode) {
            Mode.LISTENING -> {
                val p = (t * 0.95f) % 1f
                strokePaint.color = withAlpha(primary, (180 * (1f - p)).toInt())
                canvas.drawCircle(cx, cy, coreR + (r * 0.96f - coreR) * p, strokePaint)
            }
            Mode.WORKING -> {
                strokePaint.color = withAlpha(primary, 55)
                canvas.drawCircle(cx, cy, ringR, strokePaint)
                strokePaint.color = primary
                arcRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
                canvas.drawArc(arcRect, t * 220f, 105f, false, strokePaint)
            }
            else -> {
                strokePaint.color = withAlpha(primary, if (mode == Mode.OFF) 90 else 115)
                canvas.drawCircle(cx, cy, ringR, strokePaint)
            }
        }

        val pulse = if (mode == Mode.IDLE) 1f + 0.05f * sin(t * 1.8f) else 1f + level * 0.12f
        fillPaint.color = primary
        canvas.drawCircle(cx, cy, coreR * pulse, fillPaint)
        if (mode != Mode.OFF) {
            fillPaint.color = bright
            canvas.drawCircle(cx, cy, coreR * 0.48f * pulse, fillPaint)
        }
    }

    private fun drawFullReactor(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        t: Float,
        primary: Int,
        bright: Int,
    ) {
        val active = mode != Mode.OFF
        val spinSpeed = when (mode) {
            Mode.OFF -> 0f
            Mode.IDLE -> 14f
            Mode.LISTENING -> 42f
            Mode.WORKING -> 78f
        }
        val levelBoost = if (active) level else 0f

        // 1. Ambient radial glow (precomputed shader, zero blur cost)
        canvas.drawCircle(cx, cy, r * 0.96f, glowPaint)

        // 2. Dark recessed core backdrop for holographic depth
        fillPaint.color = withAlpha(colorBgDeep, 175)
        canvas.drawCircle(cx, cy, r * 0.86f, fillPaint)

        // 3. Outer precision calibration ring + tick marks
        val outerR = r * 0.96f
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.strokeWidth = r * 0.008f
        strokePaint.color = withAlpha(primary, if (active) 72 else 36)
        canvas.drawCircle(cx, cy, outerR, strokePaint)

        val tickOuter = outerR * 0.97f
        for (i in 0 until TICK_COUNT) {
            val major = i % 9 == 0
            val medium = i % 3 == 0
            val innerLen = when {
                major -> 0.87f
                medium -> 0.91f
                else -> 0.94f
            }
            strokePaint.strokeWidth = if (major) r * 0.015f else r * 0.007f
            strokePaint.color = withAlpha(
                if (major && active) bright else primary,
                when {
                    !active -> if (major) 70 else 32
                    major -> 190
                    medium -> 105
                    else -> 58
                },
            )
            val cosA = tickCos[i]
            val sinA = tickSin[i]
            canvas.drawLine(
                cx + cosA * outerR * innerLen,
                cy + sinA * outerR * innerLen,
                cx + cosA * tickOuter,
                cy + sinA * tickOuter,
                strokePaint,
            )
        }

        // 4. Slow rotating outer holographic arc segments
        val segOuterR = r * 0.81f
        strokePaint.strokeWidth = r * 0.022f
        strokePaint.color = withAlpha(primary, if (active) 150 else 50)
        arcRect.set(cx - segOuterR, cy - segOuterR, cx + segOuterR, cy + segOuterR)
        val outerAngle = t * spinSpeed
        canvas.drawArc(arcRect, outerAngle, 64f, false, strokePaint)
        canvas.drawArc(arcRect, outerAngle + 120f, 64f, false, strokePaint)
        canvas.drawArc(arcRect, outerAngle + 240f, 64f, false, strokePaint)

        // 5. Counter-rotating mid telemetry track
        val midR = r * 0.72f
        strokePaint.strokeWidth = r * 0.009f
        strokePaint.color = withAlpha(colorBlue, if (active) 145 else 48)
        canvas.drawCircle(cx, cy, midR, strokePaint)

        strokePaint.strokeWidth = r * 0.016f
        strokePaint.color = withAlpha(bright, if (active) 165 else 45)
        arcRect.set(cx - midR, cy - midR, cx + midR, cy + midR)
        val counterAngle = -t * (spinSpeed * 1.45f)
        for (i in 0 until 4) {
            canvas.drawArc(arcRect, counterAngle + i * 90f, 38f, false, strokePaint)
        }

        // 6. Mode-specific outer pulse/energy ring
        when (mode) {
            Mode.LISTENING -> {
                strokePaint.strokeWidth = r * 0.013f
                for (i in 0 until 2) {
                    val p = (t * 0.72f + i * 0.5f) % 1f
                    strokePaint.color = withAlpha(bright, (150 * (1f - p)).toInt())
                    canvas.drawCircle(cx, cy, r * (0.45f + 0.51f * p), strokePaint)
                }
            }
            Mode.WORKING -> {
                val energyR = r * 0.65f
                strokePaint.strokeWidth = r * 0.026f
                strokePaint.color = withAlpha(primary, 62)
                canvas.drawCircle(cx, cy, energyR, strokePaint)
                strokePaint.strokeCap = Paint.Cap.ROUND
                strokePaint.color = bright
                arcRect.set(cx - energyR, cy - energyR, cx + energyR, cy + energyR)
                canvas.drawArc(arcRect, t * 210f, 82f, false, strokePaint)
                canvas.drawArc(arcRect, t * 210f + 180f, 52f, false, strokePaint)
                strokePaint.strokeCap = Paint.Cap.BUTT
            }
            else -> Unit
        }

        // 7. Turbine coil ring (10 radial Stark-inspired segments)
        val coilInner = r * 0.44f
        val coilOuter = r * 0.60f
        strokePaint.strokeWidth = r * 0.036f
        for (i in 0 until COIL_COUNT) {
            val energized = active && ((mode != Mode.WORKING) || ((i + (t * 8f).toInt()) % 3 != 0))
            strokePaint.color = when {
                !active -> withAlpha(colorOff, 85)
                energized -> withAlpha(primary, 155 + (i % 2) * 35)
                else -> withAlpha(primary, 65)
            }
            val cosA = coilCos[i]
            val sinA = coilSin[i]
            canvas.drawLine(
                cx + cosA * coilInner,
                cy + sinA * coilInner,
                cx + cosA * coilOuter,
                cy + sinA * coilOuter,
                strokePaint,
            )
        }

        // 8. Inner containment ring
        val innerRingR = r * 0.41f
        strokePaint.strokeWidth = r * 0.018f
        strokePaint.color = withAlpha(if (active) bright else colorOff, if (active) 210 else 90)
        canvas.drawCircle(cx, cy, innerRingR, strokePaint)

        // 9. Breathing plasma core
        val breathe = when (mode) {
            Mode.OFF -> 1f
            Mode.IDLE -> 1f + 0.045f * sin(t * 1.9f)
            Mode.LISTENING -> 1f + 0.055f * sin(t * 4.2f) + levelBoost * 0.14f
            Mode.WORKING -> 1f + 0.05f * sin(t * 5.6f) + levelBoost * 0.08f
        }
        val coreOuterR = r * 0.29f * breathe
        fillPaint.color = withAlpha(primary, if (active) 110 else 45)
        canvas.drawCircle(cx, cy, r * 0.36f * breathe, fillPaint)

        fillPaint.color = if (active) primary else colorOff
        canvas.drawCircle(cx, cy, coreOuterR, fillPaint)

        if (active) {
            fillPaint.color = bright
            canvas.drawCircle(cx, cy, coreOuterR * 0.62f, fillPaint)
            fillPaint.color = withAlpha(Color.WHITE, 220)
            canvas.drawCircle(cx, cy, coreOuterR * 0.30f, fillPaint)
        } else {
            strokePaint.strokeWidth = r * 0.01f
            strokePaint.color = withAlpha(colorCyan, 55)
            canvas.drawCircle(cx, cy, coreOuterR * 0.6f, strokePaint)
        }
    }

    private fun withAlpha(c: Int, a: Int) =
        Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    private companion object {
        const val TICK_COUNT = 36
        const val COIL_COUNT = 10
        const val COMPACT_THRESHOLD_DP = 56f
        const val FRAME_INTERVAL_MS = 33L // ~30 fps cap for low-RAM / 32-bit ARM efficiency
    }
}
