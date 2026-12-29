package com.bezelpress.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.Choreographer
import android.view.Surface
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Renders the iOS 18-style pure-black bezel bulge animation along whichever screen edge
 * currently hosts the physical volume buttons (Portrait Left/Right and Landscape Top/Bottom),
 * preserving the user's portrait calibration across all 4 display rotations (0/90/180/270).
 */
class BezelOverlayView(context: Context) : View(context) {

    enum class ScreenEdge {
        LEFT,
        RIGHT,
        TOP,
        BOTTOM
    }

    companion object {
        // Ensures even ultra-quick tap-and-release clicks reach full visible peak before returning.
        private const val MIN_VISIBLE_HOLD_MS = 145L
        private const val SAFETY_AUTO_RELEASE_MS = 3500L

        /**
         * Maps the user's portrait-calibrated physical button side (left/right) and the current
         * display rotation (Surface.ROTATION_*) to the exact screen edge & axis direction.
         *
         * Returns Pair(screenEdge, invertAxis) where invertAxis=true means 0%..100% runs
         * from bottom->top (ROTATION_180) or right->left (ROTATION_270).
         */
        fun resolvePlacement(rotation: Int, isRightEdge: Boolean): Pair<ScreenEdge, Boolean> {
            return when (rotation) {
                Surface.ROTATION_90 -> {
                    // Phone top is on the LEFT of landscape screen
                    if (isRightEdge) ScreenEdge.TOP to false else ScreenEdge.BOTTOM to false
                }
                Surface.ROTATION_180 -> {
                    // Upside-down portrait
                    if (isRightEdge) ScreenEdge.LEFT to true else ScreenEdge.RIGHT to true
                }
                Surface.ROTATION_270 -> {
                    // Phone top is on the RIGHT of landscape screen
                    if (isRightEdge) ScreenEdge.BOTTOM to true else ScreenEdge.TOP to true
                }
                else -> {
                    // Surface.ROTATION_0 (Normal portrait)
                    if (isRightEdge) ScreenEdge.RIGHT to false else ScreenEdge.LEFT to false
                }
            }
        }
    }

    private class SpringState {
        var value: Float = 0f
        var velocity: Float = 0f
        var target: Float = 0f

        fun step(dt: Float): Boolean {
            val stiffness = if (target > 0.5f) 680f else 400f
            val dampingRatio = if (target > 0.5f) 0.78f else 0.86f
            val damping = 2f * dampingRatio * sqrt(stiffness)

            val force = -stiffness * (value - target) - damping * velocity
            velocity += force * dt
            value += velocity * dt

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

    private val previewRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 59, 130, 246)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.5f)
    }

    private val previewLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 245, 245, 247)
        textSize = dpToPx(11f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val path = Path()
    private val rimPath = Path()

    private var config: BezelConfig = BezelConfig()
    private var previewMode: Boolean = false
    private var displayRotation: Int = Surface.ROTATION_0

    private var isLoopRunning = false
    private var lastFrameNanos = 0L

    private var upPressStartMs = 0L
    private var downPressStartMs = 0L

    private val delayedReleaseUpRunnable = Runnable {
        if (!previewMode) {
            upSpring.target = 0f
            startLoopIfNeeded()
        }
    }

    private val delayedReleaseDownRunnable = Runnable {
        if (!previewMode) {
            downSpring.target = 0f
            startLoopIfNeeded()
        }
    }

    private val safetyReleaseUpRunnable = Runnable {
        removeCallbacks(delayedReleaseUpRunnable)
        if (!previewMode) {
            upSpring.target = 0f
            startLoopIfNeeded()
        }
    }

    private val safetyReleaseDownRunnable = Runnable {
        removeCallbacks(delayedReleaseDownRunnable)
        if (!previewMode) {
            downSpring.target = 0f
            startLoopIfNeeded()
        }
    }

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

    fun setDisplayRotation(rotation: Int) {
        if (displayRotation != rotation) {
            displayRotation = rotation
            invalidate()
        }
    }

    fun setPreviewMode(enabled: Boolean) {
        if (previewMode == enabled) return
        previewMode = enabled
        removeCallbacks(delayedReleaseUpRunnable)
        removeCallbacks(delayedReleaseDownRunnable)
        removeCallbacks(safetyReleaseUpRunnable)
        removeCallbacks(safetyReleaseDownRunnable)
        upSpring.target = if (enabled) 1f else 0f
        downSpring.target = if (enabled) 1f else 0f
        startLoopIfNeeded()
    }

    fun setUpPressed(pressed: Boolean) {
        if (previewMode) return
        if (pressed) {
            removeCallbacks(delayedReleaseUpRunnable)
            removeCallbacks(safetyReleaseUpRunnable)
            upPressStartMs = SystemClock.uptimeMillis()
            upSpring.target = 1f
            postDelayed(safetyReleaseUpRunnable, SAFETY_AUTO_RELEASE_MS)
            startLoopIfNeeded()
        } else {
            removeCallbacks(safetyReleaseUpRunnable)
            val elapsed = SystemClock.uptimeMillis() - upPressStartMs
            val remaining = MIN_VISIBLE_HOLD_MS - elapsed
            if (remaining > 0L) {
                removeCallbacks(delayedReleaseUpRunnable)
                postDelayed(delayedReleaseUpRunnable, remaining)
            } else {
                upSpring.target = 0f
                startLoopIfNeeded()
            }
        }
    }

    fun setDownPressed(pressed: Boolean) {
        if (previewMode) return
        if (pressed) {
            removeCallbacks(delayedReleaseDownRunnable)
            removeCallbacks(safetyReleaseDownRunnable)
            downPressStartMs = SystemClock.uptimeMillis()
            downSpring.target = 1f
            postDelayed(safetyReleaseDownRunnable, SAFETY_AUTO_RELEASE_MS)
            startLoopIfNeeded()
        } else {
            removeCallbacks(safetyReleaseDownRunnable)
            val elapsed = SystemClock.uptimeMillis() - downPressStartMs
            val remaining = MIN_VISIBLE_HOLD_MS - elapsed
            if (remaining > 0L) {
                removeCallbacks(delayedReleaseDownRunnable)
                postDelayed(delayedReleaseDownRunnable, remaining)
            } else {
                downSpring.target = 0f
                startLoopIfNeeded()
            }
        }
    }

    fun pulseUp() {
        if (previewMode) return
        setUpPressed(true)
        setUpPressed(false)
    }

    fun pulseDown() {
        if (previewMode) return
        setDownPressed(true)
        setDownPressed(false)
    }

    fun releaseAllImmediately() {
        removeCallbacks(delayedReleaseUpRunnable)
        removeCallbacks(delayedReleaseDownRunnable)
        removeCallbacks(safetyReleaseUpRunnable)
        removeCallbacks(safetyReleaseDownRunnable)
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
        removeCallbacks(delayedReleaseUpRunnable)
        removeCallbacks(delayedReleaseDownRunnable)
        removeCallbacks(safetyReleaseUpRunnable)
        removeCallbacks(safetyReleaseDownRunnable)
        if (isLoopRunning) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            isLoopRunning = false
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!upSpring.isActive() && !downSpring.isActive()) return

        val (edge, invertAxis) = resolvePlacement(displayRotation, config.isRightEdge)
        val isHorizontal = (edge == ScreenEdge.TOP || edge == ScreenEdge.BOTTOM)
        if (isHorizontal && !config.landscapeEnabled) return

        val axisLength = if (isHorizontal) width.toFloat() else height.toFloat()
        if (axisLength <= 0f) return

        val lengthPx = dpToPx(config.buttonLengthDp)
        val maxDepthPx = dpToPx(config.depthDp)
        val spreadPx = dpToPx(config.spreadDp)

        fun posFromPercent(percent: Float): Float {
            val mapped = if (invertAxis) (100f - percent) else percent
            return axisLength * (mapped / 100f)
        }

        if (config.isSplitButtons) {
            val upProgress = upSpring.value
            if (upProgress > 0.002f) {
                val upCenter = posFromPercent(config.upYPercent)
                drawEdgeBulge(
                    canvas = canvas,
                    edge = edge,
                    centerOnAxis = upCenter,
                    lengthPx = lengthPx,
                    depthPx = maxDepthPx * upProgress,
                    spreadPx = spreadPx,
                    previewLabel = if (previewMode) "+" else null
                )
            }

            val downProgress = downSpring.value
            if (downProgress > 0.002f) {
                val downCenter = posFromPercent(config.downYPercent)
                drawEdgeBulge(
                    canvas = canvas,
                    edge = edge,
                    centerOnAxis = downCenter,
                    lengthPx = lengthPx,
                    depthPx = maxDepthPx * downProgress,
                    spreadPx = spreadPx,
                    previewLabel = if (previewMode) "−" else null
                )
            }
        } else {
            val combinedProgress = max(upSpring.value, downSpring.value)
            if (combinedProgress > 0.002f) {
                val center = posFromPercent(config.upYPercent)
                drawEdgeBulge(
                    canvas = canvas,
                    edge = edge,
                    centerOnAxis = center,
                    lengthPx = lengthPx * 2f,
                    depthPx = maxDepthPx * combinedProgress,
                    spreadPx = spreadPx,
                    previewLabel = null
                )
            }
        }
    }

    private fun drawEdgeBulge(
        canvas: Canvas,
        edge: ScreenEdge,
        centerOnAxis: Float,
        lengthPx: Float,
        depthPx: Float,
        spreadPx: Float,
        previewLabel: String?
    ) {
        if (depthPx <= 0.1f) return
        when (edge) {
            ScreenEdge.LEFT, ScreenEdge.RIGHT -> drawVerticalBulge(
                canvas, isRight = (edge == ScreenEdge.RIGHT),
                centerY = centerOnAxis, lengthPx = lengthPx,
                depthPx = depthPx, spreadPx = spreadPx, previewLabel = previewLabel
            )
            ScreenEdge.TOP, ScreenEdge.BOTTOM -> drawHorizontalBulge(
                canvas, isBottom = (edge == ScreenEdge.BOTTOM),
                centerX = centerOnAxis, lengthPx = lengthPx,
                depthPx = depthPx, spreadPx = spreadPx, previewLabel = previewLabel
            )
        }
    }

    private fun drawVerticalBulge(
        canvas: Canvas,
        isRight: Boolean,
        centerY: Float,
        lengthPx: Float,
        depthPx: Float,
        spreadPx: Float,
        previewLabel: String?
    ) {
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
        path.cubicTo(
            edgeX, yStart + spreadPx * 0.56f,
            peakX, yTop - spreadPx * 0.44f,
            peakX, yTop
        )
        path.quadTo(bowX, centerY, peakX, yBottom)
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

            if (previewLabel != null && depthPx >= dpToPx(6f)) {
                val labelX = edgeX + dir * (depthPx + dpToPx(8f))
                val textY = centerY - (previewLabelPaint.descent() + previewLabelPaint.ascent()) / 2f
                canvas.drawText(previewLabel, labelX, textY, previewLabelPaint)
            }
        }
    }

    private fun drawHorizontalBulge(
        canvas: Canvas,
        isBottom: Boolean,
        centerX: Float,
        lengthPx: Float,
        depthPx: Float,
        spreadPx: Float,
        previewLabel: String?
    ) {
        val edgeY = if (isBottom) height.toFloat() else 0f
        val bleedY = if (isBottom) height.toFloat() + dpToPx(2f) else -dpToPx(2f)
        val dir = if (isBottom) -1f else 1f
        val peakY = edgeY + dir * depthPx
        val bowY = peakY + dir * (depthPx * 0.08f)

        val halfLen = lengthPx / 2f
        val xLeft = centerX - halfLen
        val xRight = centerX + halfLen
        val xStart = xLeft - spreadPx
        val xEnd = xRight + spreadPx

        path.reset()
        path.moveTo(xStart, bleedY)
        path.lineTo(xStart, edgeY)
        path.cubicTo(
            xStart + spreadPx * 0.56f, edgeY,
            xLeft - spreadPx * 0.44f, peakY,
            xLeft, peakY
        )
        path.quadTo(centerX, bowY, xRight, peakY)
        path.cubicTo(
            xRight + spreadPx * 0.44f, peakY,
            xEnd - spreadPx * 0.56f, edgeY,
            xEnd, edgeY
        )
        path.lineTo(xEnd, bleedY)
        path.close()

        canvas.drawPath(path, fillPaint)

        if (previewMode) {
            rimPath.reset()
            rimPath.moveTo(xStart, edgeY)
            rimPath.cubicTo(
                xStart + spreadPx * 0.56f, edgeY,
                xLeft - spreadPx * 0.44f, peakY,
                xLeft, peakY
            )
            rimPath.quadTo(centerX, bowY, xRight, peakY)
            rimPath.cubicTo(
                xRight + spreadPx * 0.44f, peakY,
                xEnd - spreadPx * 0.56f, edgeY,
                xEnd, edgeY
            )
            canvas.drawPath(rimPath, previewRimPaint)

            if (previewLabel != null && depthPx >= dpToPx(6f)) {
                val labelY = edgeY + dir * (depthPx + dpToPx(10f))
                canvas.drawText(previewLabel, centerX, labelY, previewLabelPaint)
            }
        }
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density
}
