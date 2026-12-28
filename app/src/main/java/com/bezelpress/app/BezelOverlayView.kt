package com.bezelpress.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Choreographer
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Renders the iOS 18-style pure-black bezel bulge animation along the left or right screen edge
 * using a frame-rate-independent damped spring integrator (60/90/120Hz smooth, 0% CPU when idle).
 */
class BezelOverlayView(context: Context) : View(context) {

    private class SpringState {
        var value: Float = 0f
        var velocity: Float = 0f
        var target: Float = 0f

        fun step(dt: Float): Boolean {
            // Snappier spring when pressing in, silky smooth elastic return when releasing
            val stiffness = if (target > 0.5f) 680f else 420f
            val dampingRatio = if (target > 0.5f) 0.78f else 0.86f
            val damping = 2f * dampingRatio * sqrt(stiffness)

            val force = -stiffness * (value - target) - damping * velocity
            velocity += force * dt
            value += velocity * dt

            // Clamp tiny negative overshoot so bulge never inverts past the screen edge
            if (value < 0f && target == 0f) {
                value = 0f
                velocity = 0f
            }

            val settled = abs(value - target) < 0.002f && abs(velocity) < 0.002f
            if (settled) {
                value = target
                velocity = 0f
            }
            return !settled
        }

        fun isActive(): Boolean = value > 0.001f || target > 0.001f || abs(velocity) > 0.001f
    }

    private val upSpring = SpringState()
    private val downSpring = SpringState()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }

    // Subtle rim highlight shown ONLY during calibration preview so the black bulge
    // remains clearly visible against the dark calibration screen.
    private val previewRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 59, 130, 246)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.5f)
    }

    private val path = Path()
    private val rimPath = Path()

    private var config: BezelConfig = BezelConfig()
    private var previewMode: Boolean = false
    private var isPortrait: Boolean = true

    private var isLoopRunning = false
    private var lastFrameNanos = 0L

    private val autoReleaseUpRunnable = Runnable { setUpPressed(false) }
    private val autoReleaseDownRunnable = Runnable { setDownPressed(false) }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (lastFrameNanos == 0L) {
                lastFrameNanos = frameTimeNanos
            }
            val dt = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
            lastFrameNanos = frameTimeNanos

            val upMoving = upSpring.step(dt)
            val downMoving = downSpring.step(dt)

            invalidate()

            if (upMoving || downMoving) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                isLoopRunning = false
                lastFrameNanos = 0L
            }
        }
    }

    fun updateConfig(newConfig: BezelConfig) {
        config = newConfig
        invalidate()
    }

    fun setPortrait(portrait: Boolean) {
        if (isPortrait != portrait) {
            isPortrait = portrait
            if (!portrait) {
                releaseAllImmediately()
            }
            invalidate()
        }
    }

    fun setPreviewMode(enabled: Boolean) {
        if (previewMode == enabled) return
        previewMode = enabled
        upSpring.target = if (enabled) 1f else 0f
        downSpring.target = if (enabled) 1f else 0f
        startLoopIfNeeded()
    }

    fun setUpPressed(pressed: Boolean) {
        if (previewMode) return
        removeCallbacks(autoReleaseUpRunnable)
        upSpring.target = if (pressed) 1f else 0f
        if (pressed) {
            // Safety timeout in case ACTION_UP is ever dropped by the OS
            postDelayed(autoReleaseUpRunnable, 3500L)
        }
        startLoopIfNeeded()
    }

    fun setDownPressed(pressed: Boolean) {
        if (previewMode) return
        removeCallbacks(autoReleaseDownRunnable)
        downSpring.target = if (pressed) 1f else 0f
        if (pressed) {
            postDelayed(autoReleaseDownRunnable, 3500L)
        }
        startLoopIfNeeded()
    }

    fun pulseUp() {
        if (previewMode) return
        setUpPressed(true)
        removeCallbacks(autoReleaseUpRunnable)
        postDelayed(autoReleaseUpRunnable, 220L)
    }

    fun pulseDown() {
        if (previewMode) return
        setDownPressed(true)
        removeCallbacks(autoReleaseDownRunnable)
        postDelayed(autoReleaseDownRunnable, 220L)
    }

    fun releaseAllImmediately() {
        removeCallbacks(autoReleaseUpRunnable)
        removeCallbacks(autoReleaseDownRunnable)
        if (!previewMode) {
            upSpring.target = 0f
            downSpring.target = 0f
            startLoopIfNeeded()
        }
    }

    private fun startLoopIfNeeded() {
        if (!isLoopRunning) {
            isLoopRunning = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(autoReleaseUpRunnable)
        removeCallbacks(autoReleaseDownRunnable)
        if (isLoopRunning) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            isLoopRunning = false
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!isPortrait) return
        if (!upSpring.isActive() && !downSpring.isActive()) return

        val h = height.toFloat()
        if (h <= 0f) return

        val centerY = h * (config.yPercent / 100f)
        val lengthPx = dpToPx(config.buttonLengthDp)
        val gapPx = dpToPx(config.buttonGapDp)
        val maxDepthPx = dpToPx(config.depthDp)
        val spreadPx = dpToPx(config.spreadDp)

        if (config.isSplitButtons) {
            val halfGap = gapPx / 2f
            val halfLen = lengthPx / 2f

            // Upper button (Volume Up)
            val upProgress = upSpring.value
            if (upProgress > 0.002f) {
                val upCenterY = centerY - halfGap - halfLen
                drawBulge(
                    canvas = canvas,
                    centerY = upCenterY,
                    lengthPx = lengthPx,
                    depthPx = maxDepthPx * upProgress,
                    spreadPx = spreadPx
                )
            }

            // Lower button (Volume Down)
            val downProgress = downSpring.value
            if (downProgress > 0.002f) {
                val downCenterY = centerY + halfGap + halfLen
                drawBulge(
                    canvas = canvas,
                    centerY = downCenterY,
                    lengthPx = lengthPx,
                    depthPx = maxDepthPx * downProgress,
                    spreadPx = spreadPx
                )
            }
        } else {
            // Unified single-rocker bulge
            val combinedProgress = max(upSpring.value, downSpring.value)
            if (combinedProgress > 0.002f) {
                val totalLengthPx = lengthPx * 2f + gapPx
                drawBulge(
                    canvas = canvas,
                    centerY = centerY,
                    lengthPx = totalLengthPx,
                    depthPx = maxDepthPx * combinedProgress,
                    spreadPx = spreadPx
                )
            }
        }
    }

    private fun drawBulge(
        canvas: Canvas,
        centerY: Float,
        lengthPx: Float,
        depthPx: Float,
        spreadPx: Float
    ) {
        if (depthPx <= 0.1f) return

        val isRight = config.isRightEdge
        val edgeX = if (isRight) width.toFloat() else 0f
        val bleedX = if (isRight) width.toFloat() + dpToPx(2f) else -dpToPx(2f)
        val dir = if (isRight) -1f else 1f
        val peakX = edgeX + dir * depthPx
        val bowX = peakX + dir * (depthPx * 0.08f)

        val halfLen = lengthPx / 2f
        val yTop = centerY - halfLen
        val yBottom = centerY + halfLen
        val yStart = yTop - spreadPx
        val yEnd = yBottom + spreadPx

        path.reset()
        path.moveTo(bleedX, yStart)
        path.lineTo(edgeX, yStart)

        // Smooth S-curve from bezel edge into the upper crest
        path.cubicTo(
            edgeX, yStart + spreadPx * 0.56f,
            peakX, yTop - spreadPx * 0.44f,
            peakX, yTop
        )

        // Subtle organic convex bow across the physical button span
        path.quadTo(bowX, centerY, peakX, yBottom)

        // Smooth S-curve returning flush into the bezel edge
        path.cubicTo(
            peakX, yBottom + spreadPx * 0.44f,
            edgeX, yEnd - spreadPx * 0.56f,
            edgeX, yEnd
        )

        path.lineTo(bleedX, yEnd)
        path.close()

        canvas.drawPath(path, fillPaint)

        if (previewMode) {
            rimPath.reset()
            rimPath.moveTo(edgeX, yStart)
            rimPath.cubicTo(
                edgeX, yStart + spreadPx * 0.56f,
                peakX, yTop - spreadPx * 0.44f,
                peakX, yTop
            )
            rimPath.quadTo(bowX, centerY, peakX, yBottom)
            rimPath.cubicTo(
                peakX, yBottom + spreadPx * 0.44f,
                edgeX, yEnd - spreadPx * 0.56f,
                edgeX, yEnd
            )
            canvas.drawPath(rimPath, previewRimPaint)
        }
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density
}
