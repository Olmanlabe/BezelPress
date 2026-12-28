package com.bezelpress.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Samsung One UI 9.5-inspired Dynamic Island centered around the front camera punch-hole,
 * powered by coupled damped spring physics (60/90/120Hz) for ultra-fluid elastic morphing.
 *
 * When idle, visually collapses completely inside the camera punch-hole (invisible),
 * while keeping a tiny tap target on the camera hole so tapping it smoothly expands a quick-peek card.
 */
class DynamicIslandOverlayView(
    context: Context,
    private val useWindowPositioning: Boolean = false,
    private val onWindowModeChanged: ((WindowMode) -> Unit)? = null
) : View(context) {

    enum class WindowMode {
        DISABLED,
        CLOSING,
        IDLE_HOLE,
        COMPACT,
        ALERT,
        EXPANDED
    }

    enum class DisplayMode {
        HIDDEN,
        COMPACT,
        ALERT,
        EXPANDED
    }

    private class Spring(initial: Float = 0f) {
        var value: Float = initial
        var velocity: Float = 0f
        var target: Float = initial

        fun step(dt: Float, stiffness: Float, dampingRatio: Float): Boolean {
            val damping = 2f * dampingRatio * sqrt(stiffness)
            val force = -stiffness * (value - target) - damping * velocity
            velocity += force * dt
            value += velocity * dt

            val settled = abs(value - target) < 0.05f && abs(velocity) < 0.05f
            if (settled) {
                value = target
                velocity = 0f
            }
            return !settled
        }
    }

    private class UnitSpring(initial: Float = 0f) {
        var value: Float = initial
        var velocity: Float = 0f
        var target: Float = initial

        fun step(dt: Float, stiffness: Float, dampingRatio: Float): Boolean {
            val damping = 2f * dampingRatio * sqrt(stiffness)
            val force = -stiffness * (value - target) - damping * velocity
            velocity += force * dt
            value += velocity * dt

            val settled = abs(value - target) < 0.002f && abs(velocity) < 0.002f
            if (settled) {
                value = target
                velocity = 0f
            }
            return !settled
        }
    }

    private var config: IslandConfig = IslandConfig()
    private var previewMode: Boolean = false
    private var isPortrait: Boolean = true

    private var persistentActivities: List<IslandActivity> = emptyList()
    private var transientActivity: IslandActivity? = null
    private var currentIndex: Int = 0
    private var mode: DisplayMode = DisplayMode.HIDDEN

    // Coupled spring channels (originating from punch-hole size)
    private val widthSpring = Spring(dpToPx(22f))
    private val heightSpring = Spring(dpToPx(22f))
    private val radiusSpring = Spring(dpToPx(11f))
    private val alphaSpring = UnitSpring(0f)
    private val expandSpring = UnitSpring(0f)
    private val pressScaleSpring = UnitSpring(1f)
    private val swipeOffsetSpring = Spring(0f)

    private var wavePhase = 0f
    private var isLoopRunning = false
    private var lastFrameNanos = 0L
    private var lastReportedWindowMode: WindowMode? = null

    // Touch tracking
    private var downX = 0f
    private var downY = 0f
    private var downInTarget = false

    // Hit-test rectangles
    private val pillRect = RectF()
    private val holeTapRect = RectF()
    private val prevBtnRect = RectF()
    private val playBtnRect = RectF()
    private val nextBtnRect = RectF()
    private val openBtnRect = RectF()
    private val closeBtnRect = RectF()
    private val clipPath = Path()
    private val artRect = RectF()

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    // Paints
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(46, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1f)
    }

    private val previewBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 59, 130, 246)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.6f)
    }

    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3B82F6")
        style = Paint.Style.FILL
    }

    private val subtleButtonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(32, 255, 255, 255)
        style = Paint.Style.FILL
    }

    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dpToPx(15f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 226, 232, 240)
        textSize = dpToPx(12.5f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private val compactTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dpToPx(11.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val autoCollapseRunnable = Runnable {
        if (mode == DisplayMode.EXPANDED) {
            collapse()
        }
    }

    private val finishHideRunnable = Runnable {
        if (mode == DisplayMode.HIDDEN) {
            alphaSpring.value = 0f
            alphaSpring.velocity = 0f
            val target = if (isPortrait && config.enabled) WindowMode.IDLE_HOLE else WindowMode.DISABLED
            notifyWindowMode(target)
            invalidate()
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (lastFrameNanos == 0L) {
                lastFrameNanos = frameTimeNanos
            }
            val dt = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
            lastFrameNanos = frameTimeNanos

            val (stiffness, damping) = springParams()

            var moving = false
            moving = widthSpring.step(dt, stiffness, damping) or moving
            moving = heightSpring.step(dt, stiffness, damping) or moving
            moving = radiusSpring.step(dt, stiffness, damping) or moving
            moving = alphaSpring.step(dt, stiffness * 1.15f, 0.9f) or moving
            moving = expandSpring.step(dt, stiffness * 0.95f, 0.85f) or moving
            moving = pressScaleSpring.step(dt, 620f, 0.72f) or moving
            moving = swipeOffsetSpring.step(dt, 460f, 0.76f) or moving

            val active = activeActivity()
            val needsWave = (active is IslandActivity.Media && active.isPlaying) ||
                (previewMode && mode == DisplayMode.COMPACT)
            if (needsWave && alphaSpring.value > 0.05f && isPortrait && config.enabled) {
                wavePhase = (wavePhase + dt * 6.5f) % (2f * PI.toFloat())
                moving = true
            }

            invalidate()

            if (mode == DisplayMode.HIDDEN && alphaSpring.value <= 0.02f) {
                removeCallbacks(finishHideRunnable)
                alphaSpring.value = 0f
                alphaSpring.velocity = 0f
                val targetWinMode = if (isPortrait && config.enabled) {
                    WindowMode.IDLE_HOLE
                } else {
                    WindowMode.DISABLED
                }
                notifyWindowMode(targetWinMode)
                isLoopRunning = false
                lastFrameNanos = 0L
                return
            }

            if (moving) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                isLoopRunning = false
                lastFrameNanos = 0L
            }
        }
    }

    private fun springParams(): Pair<Float, Float> = when (config.motionFeel) {
        0 -> 250f to 0.70f // Silky / Yumuşak
        2 -> 540f to 0.78f // Snappy / Hızlı
        else -> 370f to 0.73f // Balanced / Dengeli
    }

    fun updateConfig(newConfig: IslandConfig) {
        config = newConfig
        if (!config.enabled && !previewMode) {
            setMode(DisplayMode.HIDDEN)
            notifyWindowMode(WindowMode.DISABLED)
        } else {
            refreshTargetMode()
        }
        invalidate()
    }

    fun setPortrait(portrait: Boolean) {
        if (isPortrait != portrait) {
            isPortrait = portrait
            if (!portrait) {
                setMode(DisplayMode.HIDDEN)
                notifyWindowMode(WindowMode.DISABLED)
            } else {
                refreshTargetMode()
            }
        }
    }

    fun setPreviewMode(enabled: Boolean) {
        if (previewMode == enabled) return
        previewMode = enabled
        refreshTargetMode()
    }

    fun updateActivities(persistent: List<IslandActivity>, transient: IslandActivity?) {
        persistentActivities = persistent
        transientActivity = transient
        if (persistentActivities.isNotEmpty()) {
            currentIndex = currentIndex.coerceIn(0, persistentActivities.lastIndex)
        } else {
            currentIndex = 0
        }
        refreshTargetMode()
    }

    fun expandNow() {
        if (!isPortrait || (!config.enabled && !previewMode)) return
        setMode(DisplayMode.EXPANDED)
        scheduleAutoCollapse()
    }

    fun collapse() {
        removeCallbacks(autoCollapseRunnable)
        if (previewMode) {
            setMode(DisplayMode.COMPACT)
        } else {
            refreshTargetMode(forceCollapse = true)
        }
    }

    private fun activeActivity(): IslandActivity? {
        transientActivity?.let { return it }
        if (persistentActivities.isNotEmpty()) {
            val idx = currentIndex.coerceIn(0, persistentActivities.lastIndex)
            return persistentActivities[idx]
        }
        return null
    }

    private fun refreshTargetMode(forceCollapse: Boolean = false) {
        if (!isPortrait || (!config.enabled && !previewMode)) {
            setMode(DisplayMode.HIDDEN)
            if (!config.enabled || !isPortrait) {
                notifyWindowMode(WindowMode.DISABLED)
            }
            return
        }

        val active = activeActivity()
        if (active == null) {
            if (previewMode) {
                setMode(DisplayMode.COMPACT)
            } else if (mode == DisplayMode.EXPANDED && !forceCollapse) {
                // Keep idle quick-peek card open until user dismisses or auto-collapse fires
                setMode(DisplayMode.EXPANDED)
            } else {
                setMode(DisplayMode.HIDDEN)
            }
            return
        }

        if (mode == DisplayMode.EXPANDED && !forceCollapse) {
            setMode(DisplayMode.EXPANDED)
            return
        }

        when (active) {
            is IslandActivity.Alert -> setMode(DisplayMode.ALERT)
            is IslandActivity.Charging -> setMode(DisplayMode.COMPACT)
            is IslandActivity.Media, is IslandActivity.Ongoing -> setMode(DisplayMode.COMPACT)
        }
    }

    private fun setMode(newMode: DisplayMode) {
        mode = newMode
        removeCallbacks(finishHideRunnable)
        val pillW = dpToPx(config.pillWidthDp)
        val pillH = dpToPx(config.pillHeightDp)

        when (newMode) {
            DisplayMode.HIDDEN -> {
                widthSpring.target = dpToPx(22f)
                heightSpring.target = dpToPx(22f)
                radiusSpring.target = dpToPx(11f)
                alphaSpring.target = 0f
                expandSpring.target = 0f
                if (alphaSpring.value <= 0.02f) {
                    notifyWindowMode(
                        if (isPortrait && config.enabled) WindowMode.IDLE_HOLE else WindowMode.DISABLED
                    )
                } else {
                    // Immediately pass 100% of touches through while shrinking smoothly!
                    notifyWindowMode(WindowMode.CLOSING)
                    postDelayed(finishHideRunnable, 380L)
                }
            }

            DisplayMode.COMPACT -> {
                widthSpring.target = pillW
                heightSpring.target = pillH
                radiusSpring.target = pillH / 2f
                alphaSpring.target = 1f
                expandSpring.target = 0f
                notifyWindowMode(WindowMode.COMPACT)
            }

            DisplayMode.ALERT -> {
                widthSpring.target = max(pillW, dpToPx(296f))
                heightSpring.target = dpToPx(64f)
                radiusSpring.target = dpToPx(32f)
                alphaSpring.target = 1f
                expandSpring.target = 0.45f
                notifyWindowMode(WindowMode.ALERT)
            }

            DisplayMode.EXPANDED -> {
                val screenW = resources.displayMetrics.widthPixels.toFloat()
                val maxW = min(screenW - dpToPx(24f), dpToPx(340f))
                widthSpring.target = max(dpToPx(280f), maxW)
                heightSpring.target = dpToPx(146f)
                radiusSpring.target = dpToPx(34f)
                alphaSpring.target = 1f
                expandSpring.target = 1f
                notifyWindowMode(WindowMode.EXPANDED)
            }
        }
        startLoopIfNeeded()
    }

    private fun scheduleAutoCollapse() {
        removeCallbacks(autoCollapseRunnable)
        postDelayed(autoCollapseRunnable, 5500L)
    }

    private fun notifyWindowMode(newWindowMode: WindowMode) {
        if (newWindowMode != lastReportedWindowMode) {
            lastReportedWindowMode = newWindowMode
            onWindowModeChanged?.invoke(newWindowMode)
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
        removeCallbacks(autoCollapseRunnable)
        removeCallbacks(finishHideRunnable)
        if (isLoopRunning) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            isLoopRunning = false
        }
    }

    private fun updateHoleTapRect() {
        if (useWindowPositioning) {
            holeTapRect.set(0f, 0f, width.toFloat(), height.toFloat())
        } else {
            val cx = width / 2f + dpToPx(config.offsetXDp)
            val topY = dpToPx(config.topMarginDp)
            val halfW = dpToPx(22f)
            val h = dpToPx(34f)
            holeTapRect.set(cx - halfW, max(0f, topY - dpToPx(4f)), cx + halfW, topY + h)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isPortrait || (!config.enabled && !previewMode)) return false

        if (event.action == MotionEvent.ACTION_OUTSIDE) {
            if (mode == DisplayMode.EXPANDED) {
                collapse()
            }
            return false
        }

        // Handle invisible punch-hole tap when idle!
        if (mode == DisplayMode.HIDDEN) {
            updateHoleTapRect()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downInTarget = holeTapRect.contains(downX, downY)
                    return downInTarget
                }
                MotionEvent.ACTION_UP -> {
                    if (downInTarget) {
                        val dx = abs(event.x - downX)
                        val dy = abs(event.y - downY)
                        if (dx < dpToPx(18f) && dy < dpToPx(18f)) {
                            // Spring straight out of the camera punch-hole!
                            expandNow()
                            return true
                        }
                    }
                    downInTarget = false
                    return false
                }
                MotionEvent.ACTION_CANCEL -> {
                    downInTarget = false
                    return false
                }
            }
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downInTarget = pillRect.contains(downX, downY)
                if (downInTarget) {
                    pressScaleSpring.target = 0.95f
                    startLoopIfNeeded()
                    return true
                } else if (mode == DisplayMode.EXPANDED) {
                    collapse()
                    return false
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (downInTarget && persistentActivities.size > 1 && mode == DisplayMode.COMPACT) {
                    val dx = (event.x - downX).coerceIn(-dpToPx(26f), dpToPx(26f))
                    swipeOffsetSpring.target = dx
                    startLoopIfNeeded()
                }
                return downInTarget
            }

            MotionEvent.ACTION_UP -> {
                pressScaleSpring.target = 1f
                swipeOffsetSpring.target = 0f
                startLoopIfNeeded()

                if (!downInTarget) return false
                val dx = event.x - downX
                val dy = event.y - downY

                // Horizontal swipe to cycle between multiple live activities
                if (abs(dx) > dpToPx(28f) && abs(dx) > abs(dy) && persistentActivities.size > 1) {
                    currentIndex = if (dx < 0) {
                        (currentIndex + 1) % persistentActivities.size
                    } else {
                        (currentIndex - 1 + persistentActivities.size) % persistentActivities.size
                    }
                    widthSpring.velocity += dpToPx(220f)
                    startLoopIfNeeded()
                    return true
                }

                // Swipe up to collapse expanded card or dismiss alert
                if (dy < -dpToPx(24f) && abs(dy) > abs(dx)) {
                    if (mode == DisplayMode.EXPANDED) {
                        collapse()
                    } else if (transientActivity != null) {
                        IslandEventBus.dismissTransient()
                    }
                    return true
                }

                // Single tap handling
                if (abs(dx) < dpToPx(16f) && abs(dy) < dpToPx(16f)) {
                    handleTap(event.x, event.y)
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressScaleSpring.target = 1f
                swipeOffsetSpring.target = 0f
                startLoopIfNeeded()
                downInTarget = false
                return false
            }
        }
        return false
    }

    private fun handleTap(x: Float, y: Float) {
        val active = activeActivity()

        if (mode == DisplayMode.COMPACT || mode == DisplayMode.ALERT) {
            setMode(DisplayMode.EXPANDED)
            scheduleAutoCollapse()
            return
        }

        if (mode == DisplayMode.EXPANDED) {
            scheduleAutoCollapse()
            if (active is IslandActivity.Media) {
                when {
                    prevBtnRect.contains(x, y) -> {
                        active.controller?.transportControls?.skipToPrevious()
                        pressScaleSpring.velocity -= 1.2f
                        startLoopIfNeeded()
                        return
                    }
                    playBtnRect.contains(x, y) -> {
                        val tc = active.controller?.transportControls
                        if (active.isPlaying) tc?.pause() else tc?.play()
                        pressScaleSpring.velocity -= 1.4f
                        startLoopIfNeeded()
                        return
                    }
                    nextBtnRect.contains(x, y) -> {
                        active.controller?.transportControls?.skipToNext()
                        pressScaleSpring.velocity -= 1.2f
                        startLoopIfNeeded()
                        return
                    }
                }
            } else {
                if (closeBtnRect.contains(x, y)) {
                    if (transientActivity != null) {
                        IslandEventBus.dismissTransient()
                    }
                    collapse()
                    return
                }
                if (openBtnRect.contains(x, y)) {
                    if (!launchIntent(active)) {
                        openNuvraApp()
                    }
                    collapse()
                    return
                }
            }

            if (y < pillRect.top + dpToPx(82f)) {
                launchIntent(active)
                collapse()
            } else {
                collapse()
            }
        }
    }

    private fun launchIntent(activity: IslandActivity?): Boolean {
        val pi = when (activity) {
            is IslandActivity.Media -> activity.contentIntent
            is IslandActivity.Ongoing -> activity.contentIntent
            is IslandActivity.Alert -> activity.contentIntent
            else -> null
        } ?: return false

        return try {
            pi.send()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun openNuvraApp() {
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun readBatteryPct(): Int {
        return try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100) / scale else 85
        } catch (_: Exception) {
            85
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val alpha = alphaSpring.value.coerceIn(0f, 1f)
        if (alpha <= 0.01f) return

        val centerX = if (useWindowPositioning) {
            width / 2f + swipeOffsetSpring.value
        } else {
            width / 2f + dpToPx(config.offsetXDp) + swipeOffsetSpring.value
        }
        val topY = if (useWindowPositioning) dpToPx(2f) else dpToPx(config.topMarginDp)
        val scale = pressScaleSpring.value.coerceIn(0.88f, 1.06f)

        val w = max(dpToPx(22f), widthSpring.value) * scale
        val h = max(dpToPx(22f), heightSpring.value) * scale
        val r = min(radiusSpring.value * scale, min(w, h) / 2f)

        pillRect.set(
            centerX - w / 2f,
            topY,
            centerX + w / 2f,
            topY + h
        )

        val saveCount = canvas.save()
        bgPaint.alpha = (255 * alpha).toInt()
        canvas.drawRoundRect(pillRect, r, r, bgPaint)

        // Subtle One UI 9.5 glass rim (or bright blue calibration rim in preview mode)
        val rimPaint = if (previewMode) previewBorderPaint else borderPaint
        rimPaint.alpha = ((if (previewMode) 220 else if (mode == DisplayMode.EXPANDED) 60 else 38) * alpha).toInt()
        canvas.drawRoundRect(pillRect, r, r, rimPaint)

        clipPath.reset()
        clipPath.addRoundRect(pillRect, r, r, Path.Direction.CW)
        canvas.clipPath(clipPath)

        val active = activeActivity() ?: if (previewMode) {
            IslandActivity.Media(
                id = "preview",
                title = "Nuvra Dynamic Island",
                artist = "Kamera deliğine hizala",
                art = null,
                isPlaying = true
            )
        } else if (mode == DisplayMode.EXPANDED) {
            // Idle punch-hole tap quick-peek card
            val nowTime = timeFormat.format(Date())
            val pct = readBatteryPct()
            IslandActivity.Ongoing(
                id = "idle_peek",
                appName = "Nuvra",
                title = "Nuvra • $nowTime",
                subtitle = "Pil %$pct • Aktif etkinlik yok",
                icon = null,
                accentColor = Color.parseColor("#3B82F6")
            )
        } else {
            null
        }

        if (active != null) {
            val exp = expandSpring.value.coerceIn(0f, 1f)
            if (exp < 0.35f) {
                val compactAlpha = ((1f - exp / 0.35f) * alpha).coerceIn(0f, 1f)
                drawCompactContent(canvas, active, compactAlpha)
            } else if (mode == DisplayMode.ALERT && exp < 0.75f) {
                val alertAlpha = (((exp - 0.2f) / 0.25f) * alpha).coerceIn(0f, 1f)
                drawAlertContent(canvas, active, alertAlpha)
            } else {
                val expAlpha = (((exp - 0.35f) / 0.65f) * alpha).coerceIn(0f, 1f)
                drawExpandedContent(canvas, active, expAlpha)
            }
        }

        canvas.restoreToCount(saveCount)
    }

    private fun drawCompactContent(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        if (alpha <= 0.02f) return
        val cy = pillRect.centerY()
        val pad = dpToPx(8f)
        val iconSize = min(pillRect.height() - dpToPx(10f), dpToPx(22f))
        val leftCx = pillRect.left + pad + iconSize / 2f

        when (activity) {
            is IslandActivity.Media -> {
                drawCircularBitmapOrAccent(canvas, activity.art, leftCx, cy, iconSize / 2f, activity.accentColor, alpha)
                drawWaveformBars(canvas, pillRect.right - pad - dpToPx(16f), cy, activity.accentColor, activity.isPlaying, alpha)
            }

            is IslandActivity.Charging -> {
                accentPaint.color = activity.accentColor
                accentPaint.alpha = (255 * alpha).toInt()
                canvas.drawCircle(leftCx, cy, dpToPx(5.5f), accentPaint)

                compactTextPaint.color = activity.accentColor
                compactTextPaint.alpha = (255 * alpha).toInt()
                compactTextPaint.textAlign = Paint.Align.RIGHT
                val pctText = "${activity.batteryPct}%"
                val textY = cy - (compactTextPaint.descent() + compactTextPaint.ascent()) / 2f
                canvas.drawText(pctText, pillRect.right - pad - dpToPx(2f), textY, compactTextPaint)
            }

            is IslandActivity.Ongoing -> {
                drawCircularBitmapOrAccent(canvas, activity.icon, leftCx, cy, iconSize / 2f, activity.accentColor, alpha)
                compactTextPaint.color = Color.WHITE
                compactTextPaint.alpha = (235 * alpha).toInt()
                compactTextPaint.textAlign = Paint.Align.RIGHT
                val shortLabel = TextUtils.ellipsize(
                    activity.subtitle.ifEmpty { activity.title },
                    compactTextPaint,
                    dpToPx(48f),
                    TextUtils.TruncateAt.END
                ).toString()
                val textY = cy - (compactTextPaint.descent() + compactTextPaint.ascent()) / 2f
                canvas.drawText(shortLabel, pillRect.right - pad, textY, compactTextPaint)
            }

            is IslandActivity.Alert -> {
                drawCircularBitmapOrAccent(canvas, activity.icon, leftCx, cy, iconSize / 2f, activity.accentColor, alpha)
                accentPaint.color = activity.accentColor
                accentPaint.alpha = (255 * alpha).toInt()
                canvas.drawCircle(pillRect.right - pad - dpToPx(6f), cy, dpToPx(4f), accentPaint)
            }
        }
    }

    private fun drawAlertContent(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        if (alpha <= 0.02f) return
        val alert = activity as? IslandActivity.Alert ?: return
        val cy = pillRect.centerY()
        val pad = dpToPx(14f)
        val iconSize = dpToPx(38f)

        drawRoundedBitmapOrAccent(
            canvas,
            alert.icon,
            pillRect.left + pad,
            cy - iconSize / 2f,
            iconSize,
            dpToPx(12f),
            alert.accentColor,
            alpha
        )

        val textLeft = pillRect.left + pad + iconSize + dpToPx(12f)
        val availW = max(dpToPx(60f), pillRect.right - pad - textLeft)

        titlePaint.textSize = dpToPx(13.5f)
        titlePaint.alpha = (255 * alpha).toInt()
        val title = TextUtils.ellipsize(alert.title, titlePaint, availW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(title, textLeft, cy - dpToPx(3f), titlePaint)

        subtitlePaint.textSize = dpToPx(12f)
        subtitlePaint.alpha = (185 * alpha).toInt()
        val msg = TextUtils.ellipsize(alert.message.ifEmpty { alert.appName }, subtitlePaint, availW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(msg, textLeft, cy + dpToPx(14f), subtitlePaint)
    }

    private fun drawExpandedContent(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        if (alpha <= 0.02f) return
        val pad = dpToPx(18f)
        val artSize = dpToPx(50f)
        val headerTop = pillRect.top + dpToPx(22f)

        val artBitmap: Bitmap? = when (activity) {
            is IslandActivity.Media -> activity.art
            is IslandActivity.Ongoing -> activity.icon
            is IslandActivity.Alert -> activity.icon
            is IslandActivity.Charging -> null
        }

        val titleText: String = when (activity) {
            is IslandActivity.Media -> activity.title
            is IslandActivity.Ongoing -> activity.title
            is IslandActivity.Alert -> activity.title
            is IslandActivity.Charging -> if (activity.isFast) "Hızlı Şarj Oluyor" else "Şarj Oluyor"
        }

        val subText: String = when (activity) {
            is IslandActivity.Media -> activity.artist.ifEmpty { "Medya Çalıyor" }
            is IslandActivity.Ongoing -> activity.subtitle.ifEmpty { activity.appName }
            is IslandActivity.Alert -> activity.message.ifEmpty { activity.appName }
            is IslandActivity.Charging -> "Pil seviyesi %${activity.batteryPct}"
        }

        drawRoundedBitmapOrAccent(
            canvas,
            artBitmap,
            pillRect.left + pad,
            headerTop,
            artSize,
            dpToPx(14f),
            activity.accentColor,
            alpha
        )

        val textLeft = pillRect.left + pad + artSize + dpToPx(14f)
        val textRight = pillRect.right - pad - dpToPx(22f)
        val availW = max(dpToPx(80f), textRight - textLeft)

        titlePaint.textSize = dpToPx(15.5f)
        titlePaint.alpha = (255 * alpha).toInt()
        val ellipsizedTitle = TextUtils.ellipsize(titleText, titlePaint, availW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsizedTitle, textLeft, headerTop + dpToPx(20f), titlePaint)

        subtitlePaint.textSize = dpToPx(13f)
        subtitlePaint.alpha = (185 * alpha).toInt()
        val ellipsizedSub = TextUtils.ellipsize(subText, subtitlePaint, availW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsizedSub, textLeft, headerTop + dpToPx(39f), subtitlePaint)

        if (activity is IslandActivity.Media) {
            drawWaveformBars(
                canvas,
                pillRect.right - pad - dpToPx(14f),
                headerTop + dpToPx(22f),
                activity.accentColor,
                activity.isPlaying,
                alpha
            )
        }

        val controlsY = pillRect.bottom - dpToPx(36f)
        if (activity is IslandActivity.Media) {
            val cx = pillRect.centerX()
            val btnR = dpToPx(20f)
            val gap = dpToPx(66f)

            prevBtnRect.set(cx - gap - btnR, controlsY - btnR, cx - gap + btnR, controlsY + btnR)
            playBtnRect.set(cx - btnR, controlsY - btnR, cx + btnR, controlsY + btnR)
            nextBtnRect.set(cx + gap - btnR, controlsY - btnR, cx + gap + btnR, controlsY + btnR)

            subtleButtonPaint.alpha = (36 * alpha).toInt()
            canvas.drawCircle(prevBtnRect.centerX(), prevBtnRect.centerY(), btnR, subtleButtonPaint)
            canvas.drawCircle(nextBtnRect.centerX(), nextBtnRect.centerY(), btnR, subtleButtonPaint)

            accentPaint.color = Color.parseColor("#2563EB")
            accentPaint.alpha = (255 * alpha).toInt()
            canvas.drawCircle(playBtnRect.centerX(), playBtnRect.centerY(), btnR + dpToPx(2f), accentPaint)

            iconPaint.alpha = (255 * alpha).toInt()
            drawPrevIcon(canvas, prevBtnRect.centerX(), prevBtnRect.centerY())
            drawPlayPauseIcon(canvas, playBtnRect.centerX(), playBtnRect.centerY(), activity.isPlaying)
            drawNextIcon(canvas, nextBtnRect.centerX(), nextBtnRect.centerY())
        } else {
            val btnH = dpToPx(34f)
            val btnTop = controlsY - btnH / 2f
            val midGap = dpToPx(10f)
            val halfW = (pillRect.width() - pad * 2f - midGap) / 2f

            openBtnRect.set(pillRect.left + pad, btnTop, pillRect.left + pad + halfW, btnTop + btnH)
            closeBtnRect.set(openBtnRect.right + midGap, btnTop, pillRect.right - pad, btnTop + btnH)

            accentPaint.color = Color.parseColor("#2563EB")
            accentPaint.alpha = (255 * alpha).toInt()
            canvas.drawRoundRect(openBtnRect, btnH / 2f, btnH / 2f, accentPaint)

            subtleButtonPaint.alpha = (40 * alpha).toInt()
            canvas.drawRoundRect(closeBtnRect, btnH / 2f, btnH / 2f, subtleButtonPaint)

            compactTextPaint.color = Color.WHITE
            compactTextPaint.alpha = (255 * alpha).toInt()
            compactTextPaint.textAlign = Paint.Align.CENTER
            val ty = controlsY - (compactTextPaint.descent() + compactTextPaint.ascent()) / 2f
            val openLabel = if (activity.id == "idle_peek") "Nuvra'yı Aç" else "Aç"
            canvas.drawText(openLabel, openBtnRect.centerX(), ty, compactTextPaint)
            canvas.drawText("Kapat", closeBtnRect.centerX(), ty, compactTextPaint)
        }

        if (persistentActivities.size > 1) {
            val dotR = dpToPx(2.4f)
            val dotGap = dpToPx(8f)
            val totalW = (persistentActivities.size - 1) * dotGap
            val startX = pillRect.centerX() - totalW / 2f
            val dotY = pillRect.bottom - dpToPx(8f)
            for (i in persistentActivities.indices) {
                accentPaint.color = if (i == currentIndex) Color.parseColor("#60A5FA") else Color.argb(90, 255, 255, 255)
                accentPaint.alpha = (255 * alpha).toInt()
                canvas.drawCircle(startX + i * dotGap, dotY, dotR, accentPaint)
            }
        }
    }

    private fun drawCircularBitmapOrAccent(
        canvas: Canvas,
        bmp: Bitmap?,
        cx: Float,
        cy: Float,
        radius: Float,
        accent: Int,
        alpha: Float
    ) {
        if (bmp != null && !bmp.isRecycled) {
            val save = canvas.save()
            val p = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
            canvas.clipPath(p)
            artRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.alpha = (255 * alpha).toInt()
            }
            canvas.drawBitmap(bmp, null, artRect, paint)
            canvas.restoreToCount(save)
        } else {
            accentPaint.color = accent
            accentPaint.alpha = (255 * alpha).toInt()
            canvas.drawCircle(cx, cy, radius * 0.72f, accentPaint)
        }
    }

    private fun drawRoundedBitmapOrAccent(
        canvas: Canvas,
        bmp: Bitmap?,
        left: Float,
        top: Float,
        size: Float,
        cornerRadius: Float,
        accent: Int,
        alpha: Float
    ) {
        artRect.set(left, top, left + size, top + size)
        if (bmp != null && !bmp.isRecycled) {
            val save = canvas.save()
            val p = Path().apply { addRoundRect(artRect, cornerRadius, cornerRadius, Path.Direction.CW) }
            canvas.clipPath(p)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.alpha = (255 * alpha).toInt()
            }
            canvas.drawBitmap(bmp, null, artRect, paint)
            canvas.restoreToCount(save)
        } else {
            accentPaint.color = accent
            accentPaint.alpha = (230 * alpha).toInt()
            canvas.drawRoundRect(artRect, cornerRadius, cornerRadius, accentPaint)
        }
    }

    private fun drawWaveformBars(
        canvas: Canvas,
        startX: Float,
        cy: Float,
        accent: Int,
        playing: Boolean,
        alpha: Float
    ) {
        accentPaint.color = Color.parseColor("#60A5FA")
        accentPaint.alpha = (240 * alpha).toInt()
        val barW = dpToPx(2.4f)
        val barGap = dpToPx(4.2f)
        val maxH = dpToPx(13f)
        val minH = dpToPx(3.5f)
        val phases = floatArrayOf(0f, 1.3f, 2.6f, 0.7f)

        for (i in 0..3) {
            val amp = if (playing) {
                (0.5f + 0.5f * sin(wavePhase + phases[i]).toFloat())
            } else {
                0.2f
            }
            val h = minH + (maxH - minH) * amp
            val x = startX + i * barGap
            canvas.drawRoundRect(x, cy - h / 2f, x + barW, cy + h / 2f, barW / 2f, barW / 2f, accentPaint)
        }
    }

    private fun drawPlayPauseIcon(canvas: Canvas, cx: Float, cy: Float, isPlaying: Boolean) {
        if (isPlaying) {
            val barW = dpToPx(3.6f)
            val barH = dpToPx(13f)
            val gap = dpToPx(3.2f)
            canvas.drawRoundRect(cx - gap - barW, cy - barH / 2f, cx - gap, cy + barH / 2f, dpToPx(1.5f), dpToPx(1.5f), iconPaint)
            canvas.drawRoundRect(cx + gap, cy - barH / 2f, cx + gap + barW, cy + barH / 2f, dpToPx(1.5f), dpToPx(1.5f), iconPaint)
        } else {
            val p = Path().apply {
                moveTo(cx - dpToPx(4f), cy - dpToPx(7f))
                lineTo(cx + dpToPx(7f), cy)
                lineTo(cx - dpToPx(4f), cy + dpToPx(7f))
                close()
            }
            canvas.drawPath(p, iconPaint)
        }
    }

    private fun drawPrevIcon(canvas: Canvas, cx: Float, cy: Float) {
        val barW = dpToPx(2.4f)
        val h = dpToPx(11f)
        canvas.drawRoundRect(cx - dpToPx(6.5f), cy - h / 2f, cx - dpToPx(6.5f) + barW, cy + h / 2f, dpToPx(1f), dpToPx(1f), iconPaint)
        val p = Path().apply {
            moveTo(cx + dpToPx(5.5f), cy - dpToPx(6f))
            lineTo(cx - dpToPx(3f), cy)
            lineTo(cx + dpToPx(5.5f), cy + dpToPx(6f))
            close()
        }
        canvas.drawPath(p, iconPaint)
    }

    private fun drawNextIcon(canvas: Canvas, cx: Float, cy: Float) {
        val barW = dpToPx(2.4f)
        val h = dpToPx(11f)
        canvas.drawRoundRect(cx + dpToPx(4f), cy - h / 2f, cx + dpToPx(4f) + barW, cy + h / 2f, dpToPx(1f), dpToPx(1f), iconPaint)
        val p = Path().apply {
            moveTo(cx - dpToPx(5.5f), cy - dpToPx(6f))
            lineTo(cx + dpToPx(3f), cy)
            lineTo(cx - dpToPx(5.5f), cy + dpToPx(6f))
            close()
        }
        canvas.drawPath(p, iconPaint)
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density
}
