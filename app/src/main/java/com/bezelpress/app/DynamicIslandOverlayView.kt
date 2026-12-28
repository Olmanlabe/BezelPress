package com.bezelpress.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.provider.Settings
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Authentic Samsung One UI 9.5 Dynamic Island design powered by fluid damped spring physics (60/90/120Hz).
 *
 * Visual Language:
 * - Smoked dark One UI glass pill with crisp frosted white rim & squircle left badges
 * - Curved side stack peek arcs "(" and ")" indicating swipeable live panels
 * - Full-bleed album-art card background with dark scrim, album aurora glow, animated wavy seekbar,
 *   frosted glass media buttons, and 1-line synced lyrics
 * - Tapping the hidden camera punch-hole opens a clean, empty, text-free capsule whose tap action
 *   is configurable by the user (None / Flashlight / Open Nuvra / Screenshot / Lock / Notifications)
 */
class DynamicIslandOverlayView(
    context: Context,
    private val useWindowPositioning: Boolean = false,
    private val onWindowModeChanged: ((WindowMode) -> Unit)? = null,
    private val onEmptyCapsuleAction: ((Int) -> Unit)? = null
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
        EMPTY_CAPSULE,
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

    // Coupled spring channels
    private val widthSpring = Spring(dpToPx(22f))
    private val heightSpring = Spring(dpToPx(22f))
    private val radiusSpring = Spring(dpToPx(11f))
    private val alphaSpring = UnitSpring(0f)
    private val expandSpring = UnitSpring(0f)
    private val pressScaleSpring = UnitSpring(1f)
    private val swipeOffsetSpring = Spring(0f)
    private val contentSlideSpring = Spring(0f)
    private val contentFadeSpring = UnitSpring(1f)
    private val leftArcSpring = UnitSpring(0f)
    private val rightArcSpring = UnitSpring(0f)
    private val lyricSlideSpring = Spring(0f)
    private val lyricAlphaSpring = UnitSpring(1f)

    private var wavePhase = 0f
    private var glowPhase = 0f
    private var lastDisplayedLyric: String? = null
    private var isLoopRunning = false
    private var lastFrameNanos = 0L
    private var lastReportedWindowMode: WindowMode? = null

    // Touch & Seekbar scrubbing
    private var downX = 0f
    private var downY = 0f
    private var downInTarget = false
    private var isScrubbingSeekbar = false
    private var scrubFraction = 0f

    // Hit-test rectangles
    private val pillRect = RectF()
    private val holeTapRect = RectF()
    private val seekBarTouchRect = RectF()
    private val seekBarDrawRect = RectF()
    private val shuffleBtnRect = RectF()
    private val prevBtnRect = RectF()
    private val playBtnRect = RectF()
    private val nextBtnRect = RectF()
    private val repeatBtnRect = RectF()
    private val openBtnRect = RectF()
    private val closeBtnRect = RectF()
    private val clipPath = Path()
    private val wavyPath = Path()
    private val artRect = RectF()
    private val srcRect = Rect()
    private val arcRect = RectF()

    // Samsung One UI 9.5 Paints
    private val glassBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(236, 24, 27, 34) // Smoked dark One UI glass
        style = Paint.Style.FILL
    }

    private val expandedBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(244, 18, 20, 26)
        style = Paint.Style.FILL
    }

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // Signature Samsung One UI 9.5 bright frosted white rim
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.2f)
    }

    private val previewBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 59, 130, 246)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.6f)
    }

    private val previewHoleGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 96, 165, 250)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.2f)
        pathEffect = DashPathEffect(floatArrayOf(dpToPx(4f), dpToPx(3f)), 0f)
    }

    private val sideArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(232, 24, 27, 34)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dpToPx(3.4f)
    }

    private val sideArcRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(135, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dpToPx(5.0f)
    }

    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3B82F6")
        style = Paint.Style.FILL
    }

    // Samsung frosted dark control circle
    private val frostedCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val frostedCircleRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(55, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(0.9f)
    }

    private val wavySeekPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dpToPx(3.4f)
    }

    private val trackRestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dpToPx(3.0f)
    }

    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dpToPx(1.8f)
    }

    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dpToPx(15.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 241, 245, 249)
        textSize = dpToPx(12.5f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private val lyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 248, 250, 252)
        textSize = dpToPx(12f)
        typeface = Typeface.create("sans-serif-medium", Typeface.ITALIC)
    }

    private val timeStampPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(195, 241, 245, 249)
        textSize = dpToPx(11f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val compactTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dpToPx(13f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private val autoCollapseRunnable = Runnable {
        if ((mode == DisplayMode.EXPANDED || mode == DisplayMode.EMPTY_CAPSULE) && !isScrubbingSeekbar) {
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
            moving = contentSlideSpring.step(dt, 400f, 0.78f) or moving
            moving = contentFadeSpring.step(dt, 360f, 0.9f) or moving
            moving = leftArcSpring.step(dt, 420f, 0.78f) or moving
            moving = rightArcSpring.step(dt, 420f, 0.78f) or moving
            moving = lyricSlideSpring.step(dt, 360f, 0.82f) or moving
            moving = lyricAlphaSpring.step(dt, 340f, 0.9f) or moving

            val active = activeActivity()
            val isLiveMedia = active is IslandActivity.Media && active.isPlaying
            val isLiveRecorder = active is IslandActivity.Ongoing && active.kind == OngoingKind.RECORDER
            val needsContinuous = (isLiveMedia || isLiveRecorder) &&
                alphaSpring.value > 0.05f && isPortrait && config.enabled

            if (needsContinuous) {
                wavePhase = (wavePhase + dt * 5.2f) % (2f * PI.toFloat())
                glowPhase = (glowPhase + dt * 1.1f) % (2f * PI.toFloat())
                moving = true
            } else if (mode == DisplayMode.EXPANDED && config.albumGlow && active is IslandActivity.Media) {
                glowPhase = (glowPhase + dt * 0.85f) % (2f * PI.toFloat())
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
        updateArcTargets()
        refreshTargetMode()
    }

    fun expandNow() {
        if (!isPortrait || (!config.enabled && !previewMode)) return
        if (activeActivity() == null && !previewMode) {
            openEmptyCapsule()
        } else {
            setMode(DisplayMode.EXPANDED)
            scheduleAutoCollapse(7000L)
        }
    }

    fun openEmptyCapsule() {
        if (!isPortrait || (!config.enabled && !previewMode)) return
        setMode(DisplayMode.EMPTY_CAPSULE)
        scheduleAutoCollapse(4500L)
    }

    fun collapse() {
        removeCallbacks(autoCollapseRunnable)
        isScrubbingSeekbar = false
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

    private fun updateArcTargets() {
        val showStackArcs = mode == DisplayMode.COMPACT && transientActivity == null &&
            (persistentActivities.size > 1 || previewMode)
        if (!showStackArcs) {
            leftArcSpring.target = 0f
            rightArcSpring.target = 0f
        } else if (previewMode && persistentActivities.size <= 1) {
            leftArcSpring.target = 0f
            rightArcSpring.target = 1f
        } else {
            leftArcSpring.target = if (currentIndex > 0) 1f else 0f
            rightArcSpring.target = if (currentIndex < persistentActivities.lastIndex) 1f else 0f
        }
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
            } else if (mode == DisplayMode.EMPTY_CAPSULE && !forceCollapse) {
                setMode(DisplayMode.EMPTY_CAPSULE)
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
            is IslandActivity.Media,
            is IslandActivity.Ongoing,
            is IslandActivity.Flashlight,
            is IslandActivity.Dnd -> setMode(DisplayMode.COMPACT)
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
                    notifyWindowMode(WindowMode.CLOSING)
                    postDelayed(finishHideRunnable, 380L)
                }
            }

            DisplayMode.EMPTY_CAPSULE -> {
                // Clean, empty, text-free Samsung pill when tapping idle camera punch-hole
                widthSpring.target = pillW
                heightSpring.target = pillH
                radiusSpring.target = pillH / 2f
                alphaSpring.target = 1f
                expandSpring.target = 0f
                notifyWindowMode(WindowMode.COMPACT)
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
                radiusSpring.target = dpToPx(26f)
                alphaSpring.target = 1f
                expandSpring.target = 0.45f
                notifyWindowMode(WindowMode.ALERT)
            }

            DisplayMode.EXPANDED -> {
                val screenW = resources.displayMetrics.widthPixels.toFloat()
                val maxW = min(screenW - dpToPx(20f), dpToPx(348f))
                val active = activeActivity()
                val expandedH = if (active is IslandActivity.Media) dpToPx(198f) else dpToPx(144f)
                widthSpring.target = max(dpToPx(286f), maxW)
                heightSpring.target = expandedH
                radiusSpring.target = dpToPx(28f) // Signature Samsung One UI squircle card radius
                alphaSpring.target = 1f
                expandSpring.target = 1f
                notifyWindowMode(WindowMode.EXPANDED)
            }
        }
        updateArcTargets()
        startLoopIfNeeded()
    }

    private fun scheduleAutoCollapse(delayMs: Long) {
        removeCallbacks(autoCollapseRunnable)
        postDelayed(autoCollapseRunnable, delayMs)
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
            val half = dpToPx(config.idleHoleSizeDp) / 2f
            holeTapRect.set(cx - half, max(0f, topY - dpToPx(2f)), cx + half, topY + dpToPx(config.idleHoleSizeDp))
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isPortrait || (!config.enabled && !previewMode)) return false

        if (event.action == MotionEvent.ACTION_OUTSIDE) {
            if (mode == DisplayMode.EXPANDED || mode == DisplayMode.EMPTY_CAPSULE) {
                collapse()
            }
            return false
        }

        // Invisible punch-hole tap when idle -> opens EMPTY CAPSULE (not expanded card!)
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
                            openEmptyCapsule()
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

        val active = activeActivity()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downInTarget = pillRect.contains(downX, downY)
                if (!downInTarget) {
                    if (mode == DisplayMode.EXPANDED || mode == DisplayMode.EMPTY_CAPSULE) collapse()
                    return false
                }

                if (mode == DisplayMode.EXPANDED && active is IslandActivity.Media &&
                    active.durationMs > 0L && seekBarTouchRect.contains(downX, downY)
                ) {
                    isScrubbingSeekbar = true
                    removeCallbacks(autoCollapseRunnable)
                    updateScrubFraction(downX)
                    invalidate()
                    return true
                }

                pressScaleSpring.target = 0.96f
                startLoopIfNeeded()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (isScrubbingSeekbar) {
                    updateScrubFraction(event.x)
                    invalidate()
                    return true
                }
                if (downInTarget && persistentActivities.size > 1 &&
                    (mode == DisplayMode.COMPACT || mode == DisplayMode.EXPANDED)
                ) {
                    val dx = (event.x - downX).coerceIn(-dpToPx(42f), dpToPx(42f))
                    if (mode == DisplayMode.COMPACT) {
                        swipeOffsetSpring.target = dx * 0.55f
                    } else {
                        contentSlideSpring.target = dx * 0.85f
                    }
                    startLoopIfNeeded()
                }
                return downInTarget
            }

            MotionEvent.ACTION_UP -> {
                if (isScrubbingSeekbar) {
                    isScrubbingSeekbar = false
                    if (active is IslandActivity.Media && active.durationMs > 0L) {
                        val newPos = (scrubFraction * active.durationMs).toLong().coerceIn(0L, active.durationMs)
                        active.controller?.transportControls?.seekTo(newPos)
                        IslandEventBus.updateMediaState(active.id) {
                            it.copy(positionMs = newPos, positionUpdatedAtMs = SystemClock.uptimeMillis())
                        }
                    }
                    scheduleAutoCollapse(7000L)
                    invalidate()
                    return true
                }

                pressScaleSpring.target = 1f
                swipeOffsetSpring.target = 0f
                contentSlideSpring.target = 0f
                startLoopIfNeeded()

                if (!downInTarget) return false
                val dx = event.x - downX
                val dy = event.y - downY

                // Horizontal swipe carousel in BOTH compact & expanded modes
                if (abs(dx) > dpToPx(26f) && abs(dx) > abs(dy) && persistentActivities.size > 1) {
                    val dir = if (dx < 0) 1 else -1
                    val nextIdx = (currentIndex + dir + persistentActivities.size) % persistentActivities.size
                    switchPanelAnimated(nextIdx, dir)
                    return true
                }

                // Swipe up to collapse or dismiss
                if (dy < -dpToPx(22f) && abs(dy) > abs(dx)) {
                    if (mode == DisplayMode.EXPANDED || mode == DisplayMode.EMPTY_CAPSULE) {
                        collapse()
                    } else if (transientActivity != null) {
                        IslandEventBus.dismissTransient()
                    }
                    return true
                }

                // Single tap
                if (abs(dx) < dpToPx(16f) && abs(dy) < dpToPx(16f)) {
                    handleTap(event.x, event.y)
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                isScrubbingSeekbar = false
                pressScaleSpring.target = 1f
                swipeOffsetSpring.target = 0f
                contentSlideSpring.target = 0f
                startLoopIfNeeded()
                downInTarget = false
                return false
            }
        }
        return false
    }

    private fun switchPanelAnimated(newIndex: Int, direction: Int) {
        currentIndex = newIndex
        contentSlideSpring.value = direction * dpToPx(58f)
        contentSlideSpring.target = 0f
        contentFadeSpring.value = 0.15f
        contentFadeSpring.target = 1f
        widthSpring.velocity += dpToPx(210f)
        if (mode == DisplayMode.EXPANDED) {
            val active = activeActivity()
            heightSpring.target = if (active is IslandActivity.Media) dpToPx(198f) else dpToPx(144f)
            scheduleAutoCollapse(7000L)
        }
        updateArcTargets()
        startLoopIfNeeded()
    }

    private fun updateScrubFraction(touchX: Float) {
        val trackW = seekBarDrawRect.width()
        if (trackW > 1f) {
            scrubFraction = ((touchX - seekBarDrawRect.left) / trackW).coerceIn(0f, 1f)
        }
    }

    private fun handleTap(x: Float, y: Float) {
        // User tapped the empty idle capsule -> run their chosen custom action!
        if (mode == DisplayMode.EMPTY_CAPSULE) {
            val action = config.idleTapAction
            if (action == BezelPrefs.IDLE_ACTION_NONE) {
                // Purely aesthetic / no-op: soft spring feedback & refresh timer
                pressScaleSpring.velocity -= 1.3f
                scheduleAutoCollapse(4500L)
                startLoopIfNeeded()
            } else {
                collapse()
                onEmptyCapsuleAction?.invoke(action)
            }
            return
        }

        val active = activeActivity()

        if (mode == DisplayMode.COMPACT || mode == DisplayMode.ALERT) {
            setMode(DisplayMode.EXPANDED)
            scheduleAutoCollapse(7000L)
            return
        }

        if (mode == DisplayMode.EXPANDED) {
            scheduleAutoCollapse(7000L)
            when (active) {
                is IslandActivity.Media -> {
                    when {
                        shuffleBtnRect.contains(x, y) -> {
                            toggleMediaShuffle(active)
                            pressScaleSpring.velocity -= 1.0f
                            startLoopIfNeeded()
                            return
                        }
                        prevBtnRect.contains(x, y) -> {
                            active.controller?.transportControls?.skipToPrevious()
                            pressScaleSpring.velocity -= 1.2f
                            startLoopIfNeeded()
                            return
                        }
                        playBtnRect.contains(x, y) -> {
                            val tc = active.controller?.transportControls
                            if (active.isPlaying) tc?.pause() else tc?.play()
                            IslandEventBus.updateMediaState(active.id) {
                                it.copy(
                                    isPlaying = !it.isPlaying,
                                    positionMs = it.estimatedPositionMs(),
                                    positionUpdatedAtMs = SystemClock.uptimeMillis()
                                )
                            }
                            pressScaleSpring.velocity -= 1.5f
                            startLoopIfNeeded()
                            return
                        }
                        nextBtnRect.contains(x, y) -> {
                            active.controller?.transportControls?.skipToNext()
                            pressScaleSpring.velocity -= 1.2f
                            startLoopIfNeeded()
                            return
                        }
                        repeatBtnRect.contains(x, y) -> {
                            toggleMediaRepeat(active)
                            pressScaleSpring.velocity -= 1.0f
                            startLoopIfNeeded()
                            return
                        }
                    }
                    if (y < pillRect.top + dpToPx(72f)) {
                        launchIntent(active)
                        collapse()
                    }
                    return
                }

                is IslandActivity.Flashlight -> {
                    if (openBtnRect.contains(x, y)) {
                        BezelAccessibilityService.instance?.turnOffFlashlight(active.cameraId)
                        collapse()
                        return
                    }
                    if (closeBtnRect.contains(x, y)) {
                        collapse()
                        return
                    }
                }

                is IslandActivity.Dnd -> {
                    if (openBtnRect.contains(x, y)) {
                        try {
                            val i = Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(i)
                        } catch (_: Exception) {
                        }
                        collapse()
                        return
                    }
                    if (closeBtnRect.contains(x, y)) {
                        collapse()
                        return
                    }
                }

                else -> {
                    if (closeBtnRect.contains(x, y)) {
                        if (transientActivity != null) IslandEventBus.dismissTransient()
                        collapse()
                        return
                    }
                    if (openBtnRect.contains(x, y)) {
                        launchIntent(active)
                        collapse()
                        return
                    }
                }
            }

            if (y < pillRect.top + dpToPx(76f)) {
                launchIntent(active)
                collapse()
            } else {
                collapse()
            }
        }
    }

    private fun toggleMediaShuffle(media: IslandActivity.Media) {
        val next = !media.shuffleEnabled
        try {
            val actions = media.controller?.playbackState?.customActions.orEmpty()
            val match = actions.firstOrNull {
                it.action.contains("shuffle", ignoreCase = true) ||
                    it.name.toString().contains("shuffle", ignoreCase = true) ||
                    it.name.toString().contains("karıştır", ignoreCase = true)
            }
            if (match != null) {
                media.controller?.transportControls?.sendCustomAction(match, match.extras)
            }
        } catch (_: Exception) {
        }
        IslandEventBus.updateMediaState(media.id) { it.copy(shuffleEnabled = next) }
    }

    private fun toggleMediaRepeat(media: IslandActivity.Media) {
        val next = (media.repeatMode + 1) % 3
        try {
            val actions = media.controller?.playbackState?.customActions.orEmpty()
            val match = actions.firstOrNull {
                it.action.contains("repeat", ignoreCase = true) ||
                    it.name.toString().contains("repeat", ignoreCase = true) ||
                    it.name.toString().contains("tekrar", ignoreCase = true)
            }
            if (match != null) {
                media.controller?.transportControls?.sendCustomAction(match, match.extras)
            }
        } catch (_: Exception) {
        }
        IslandEventBus.updateMediaState(media.id) { it.copy(repeatMode = next) }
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

        pillRect.set(centerX - w / 2f, topY, centerX + w / 2f, topY + h)

        val exp = expandSpring.value.coerceIn(0f, 1f)
        if (exp < 0.2f) {
            val arcBaseAlpha = (1f - exp / 0.2f) * alpha
            drawCurvedSideArcs(canvas, r, arcBaseAlpha)
        }

        val saveCount = canvas.save()

        // Clip rounded pill / One UI squircle card
        clipPath.reset()
        clipPath.addRoundRect(pillRect, r, r, Path.Direction.CW)
        canvas.clipPath(clipPath)

        // Base One UI smoked dark glass fill
        val basePaint = if (exp > 0.35f) expandedBgPaint else glassBgPaint
        basePaint.alpha = ((if (exp > 0.35f) 244 else 234) * alpha).toInt()
        canvas.drawRoundRect(pillRect, r, r, basePaint)

        // Empty capsule mode: intentionally completely blank (zero text, zero icons!)
        val active = if (mode == DisplayMode.EMPTY_CAPSULE) {
            null
        } else {
            activeActivity() ?: if (previewMode) {
                IslandActivity.Media(
                    id = "preview",
                    title = "MONTAGEM PEGADORA",
                    artist = "Nuvra • One UI 9.5",
                    art = null,
                    isPlaying = true,
                    durationMs = 210_000L,
                    positionMs = 68_000L,
                    glowPrimaryColor = Color.parseColor("#EC4899"),
                    glowSecondaryColor = Color.parseColor("#3B82F6")
                )
            } else {
                null
            }
        }

        // Full-bleed album artwork + aurora glow for Expanded One UI 9.5 Media Card (Image 4!)
        if (active != null && exp > 0.25f) {
            val bgAlpha = ((exp - 0.25f) / 0.75f) * alpha
            if (active is IslandActivity.Media && active.art != null && !active.art.isRecycled) {
                drawFullBleedAlbumBackdrop(canvas, active.art, bgAlpha)
            }
            drawAmbientAuroraGlow(canvas, active, bgAlpha)
        }

        if (active != null) {
            val contentSave = canvas.save()
            canvas.translate(contentSlideSpring.value, 0f)
            val cFade = contentFadeSpring.value.coerceIn(0f, 1f)

            if (exp < 0.35f) {
                val compactAlpha = ((1f - exp / 0.35f) * alpha * cFade).coerceIn(0f, 1f)
                drawCompactContent(canvas, active, compactAlpha)
            } else if (mode == DisplayMode.ALERT && exp < 0.75f) {
                val alertAlpha = (((exp - 0.2f) / 0.25f) * alpha * cFade).coerceIn(0f, 1f)
                drawAlertContent(canvas, active, alertAlpha)
            } else {
                val expAlpha = (((exp - 0.35f) / 0.65f) * alpha * cFade).coerceIn(0f, 1f)
                drawExpandedContent(canvas, active, expAlpha)
            }
            canvas.restoreToCount(contentSave)
        }

        canvas.restoreToCount(saveCount)

        // Signature Samsung One UI 9.5 crisp frosted white rim
        val rimPaint = if (previewMode) previewBorderPaint else borderPaint
        rimPaint.alpha = ((if (previewMode) 220 else if (mode == DisplayMode.EXPANDED) 95 else 125) * alpha).toInt()
        canvas.drawRoundRect(pillRect, r, r, rimPaint)

        // During calibration preview, also draw a subtle dashed guide showing the hidden camera-hole tap area!
        if (previewMode && exp < 0.2f) {
            val holeHalf = dpToPx(config.idleHoleSizeDp) / 2f
            val holeRect = RectF(
                centerX - holeHalf,
                topY,
                centerX + holeHalf,
                topY + dpToPx(config.idleHoleSizeDp)
            )
            canvas.drawRoundRect(holeRect, dpToPx(10f), dpToPx(10f), previewHoleGuidePaint)
        }
    }

    /**
     * Samsung One UI 9.5 style full-bleed center-cropped album artwork backdrop with dark gradient scrim.
     */
    private fun drawFullBleedAlbumBackdrop(canvas: Canvas, bmp: Bitmap, alpha: Float) {
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        val rw = pillRect.width()
        val rh = pillRect.height()
        if (bw <= 0f || bh <= 0f || rw <= 0f || rh <= 0f) return

        val scale = max(rw / bw, rh / bh)
        val srcW = (rw / scale).toInt().coerceIn(1, bmp.width)
        val srcH = (rh / scale).toInt().coerceIn(1, bmp.height)
        val srcL = ((bmp.width - srcW) / 2).coerceAtLeast(0)
        val srcT = ((bmp.height - srcH) / 2).coerceAtLeast(0)
        srcRect.set(srcL, srcT, srcL + srcW, srcT + srcH)

        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.alpha = (165 * alpha).toInt()
        }
        canvas.drawBitmap(bmp, srcRect, pillRect, bmpPaint)

        // Rich Samsung dark gradient scrim from top-subtle to deep-bottom for crisp readability
        scrimPaint.shader = LinearGradient(
            pillRect.left, pillRect.top,
            pillRect.left, pillRect.bottom,
            intArrayOf(
                Color.argb((125 * alpha).toInt(), 8, 10, 14),
                Color.argb((175 * alpha).toInt(), 8, 10, 14),
                Color.argb((232 * alpha).toInt(), 6, 8, 12)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(pillRect, scrimPaint)
        scrimPaint.shader = null
    }

    private fun drawCurvedSideArcs(canvas: Canvas, pillRadius: Float, baseAlpha: Float) {
        val gap = dpToPx(4.2f)
        val arcDiameter = pillRadius * 2f
        val leftA = (leftArcSpring.value * baseAlpha).coerceIn(0f, 1f)
        val rightA = (rightArcSpring.value * baseAlpha).coerceIn(0f, 1f)

        if (rightA > 0.02f) {
            arcRect.set(
                pillRect.right - arcDiameter + gap,
                pillRect.top + dpToPx(2.5f),
                pillRect.right + gap,
                pillRect.bottom - dpToPx(2.5f)
            )
            sideArcRimPaint.alpha = (130 * rightA).toInt()
            sideArcPaint.alpha = (232 * rightA).toInt()
            canvas.drawArc(arcRect, -34f, 68f, false, sideArcRimPaint)
            canvas.drawArc(arcRect, -34f, 68f, false, sideArcPaint)
        }

        if (leftA > 0.02f) {
            arcRect.set(
                pillRect.left - gap,
                pillRect.top + dpToPx(2.5f),
                pillRect.left + arcDiameter - gap,
                pillRect.bottom - dpToPx(2.5f)
            )
            sideArcRimPaint.alpha = (130 * leftA).toInt()
            sideArcPaint.alpha = (232 * leftA).toInt()
            canvas.drawArc(arcRect, 146f, 68f, false, sideArcRimPaint)
            canvas.drawArc(arcRect, 146f, 68f, false, sideArcPaint)
        }
    }

    private fun drawAmbientAuroraGlow(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        if (alpha <= 0.02f) return
        if (activity is IslandActivity.Media && !config.albumGlow) return

        val primaryColor = when (activity) {
            is IslandActivity.Media -> activity.glowPrimaryColor
            else -> activity.accentColor
        }
        val secondaryColor = when (activity) {
            is IslandActivity.Media -> activity.glowSecondaryColor
            else -> Color.parseColor("#1D4ED8")
        }

        val driftX = sin(glowPhase) * dpToPx(26f)
        val driftY = cos(glowPhase * 0.8f) * dpToPx(14f)

        val gx1 = pillRect.left + pillRect.width() * 0.25f + driftX
        val gy1 = pillRect.top + pillRect.height() * 0.30f + driftY
        val r1 = pillRect.width() * 0.62f

        val pAlpha1 = (84 * alpha).toInt().coerceIn(0, 255)
        val c1Start = Color.argb(pAlpha1, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
        glowPaint.shader = RadialGradient(gx1, gy1, max(10f, r1), c1Start, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(pillRect, glowPaint)

        val gx2 = pillRect.right - pillRect.width() * 0.22f - driftX * 0.8f
        val gy2 = pillRect.bottom - pillRect.height() * 0.24f - driftY * 0.8f
        val r2 = pillRect.width() * 0.56f

        val pAlpha2 = (70 * alpha).toInt().coerceIn(0, 255)
        val c2Start = Color.argb(pAlpha2, Color.red(secondaryColor), Color.green(secondaryColor), Color.blue(secondaryColor))
        glowPaint.shader = RadialGradient(gx2, gy2, max(10f, r2), c2Start, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(pillRect, glowPaint)
        glowPaint.shader = null
    }

    private fun drawCompactContent(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        if (alpha <= 0.02f) return
        val cy = pillRect.centerY()
        val pad = dpToPx(4.5f)
        val badgeH = pillRect.height() - pad * 2f

        when (activity) {
            is IslandActivity.Media -> {
                // Samsung One UI 9.5 left rounded-rectangle album art fill + bold short title on right (Image 2!)
                val artW = min(badgeH * 1.25f, dpToPx(34f))
                drawRoundedBitmapOrAccent(
                    canvas, activity.art,
                    pillRect.left + pad, cy - badgeH / 2f,
                    artW, badgeH, dpToPx(9f),
                    activity.glowPrimaryColor, alpha
                )
                val shortTitle = activity.title.uppercase(Locale.getDefault()).take(5)
                drawCompactBadge(canvas, shortTitle, Color.WHITE, pillRect.right - dpToPx(10f), cy, alpha)
            }

            is IslandActivity.Flashlight -> {
                drawSquircleBadge(canvas, pillRect.left + pad, cy - badgeH / 2f, badgeH, activity.accentColor, alpha)
                drawCompactBadge(canvas, "Fener", Color.WHITE, pillRect.right - dpToPx(10f), cy, alpha)
            }

            is IslandActivity.Dnd -> {
                drawSquircleBadge(canvas, pillRect.left + pad, cy - badgeH / 2f, badgeH, activity.accentColor, alpha)
                drawCompactBadge(canvas, "Sessiz", Color.WHITE, pillRect.right - dpToPx(10f), cy, alpha)
            }

            is IslandActivity.Charging -> {
                drawSquircleBadge(canvas, pillRect.left + pad, cy - badgeH / 2f, badgeH, activity.accentColor, alpha)
                drawCompactBadge(canvas, "${activity.batteryPct}%", activity.accentColor, pillRect.right - dpToPx(10f), cy, alpha)
            }

            is IslandActivity.Ongoing -> {
                if (activity.kind == OngoingKind.RECORDER) {
                    drawSquircleBadge(canvas, pillRect.left + pad, cy - badgeH / 2f, badgeH, Color.parseColor("#EF4444"), alpha)
                    drawWaveformBars(canvas, pillRect.right - dpToPx(24f), cy, Color.parseColor("#EF4444"), true, alpha)
                } else {
                    // Samsung One UI 9.5 squircle icon badge on left + crisp bold text/time on right (Images 1 & 3!)
                    drawRoundedBitmapOrAccent(
                        canvas, activity.icon,
                        pillRect.left + pad, cy - badgeH / 2f,
                        badgeH, badgeH, dpToPx(9f),
                        activity.accentColor, alpha
                    )
                    val label = activity.compactBadge.ifEmpty { activity.subtitle.ifEmpty { activity.title } }
                    drawCompactBadge(canvas, label, Color.WHITE, pillRect.right - dpToPx(10f), cy, alpha)
                }
            }

            is IslandActivity.Alert -> {
                drawRoundedBitmapOrAccent(
                    canvas, activity.icon,
                    pillRect.left + pad, cy - badgeH / 2f,
                    badgeH, badgeH, dpToPx(9f),
                    activity.accentColor, alpha
                )
                drawCompactBadge(canvas, activity.appName.take(6), Color.WHITE, pillRect.right - dpToPx(10f), cy, alpha)
            }
        }
    }

    private fun drawSquircleBadge(canvas: Canvas, left: Float, top: Float, size: Float, color: Int, alpha: Float) {
        artRect.set(left, top, left + size, top + size)
        accentPaint.color = color
        accentPaint.alpha = (235 * alpha).toInt()
        canvas.drawRoundRect(artRect, dpToPx(9f), dpToPx(9f), accentPaint)
        iconPaint.alpha = (240 * alpha).toInt()
        canvas.drawCircle(artRect.centerX(), artRect.centerY(), size * 0.22f, iconPaint)
    }

    private fun drawCompactBadge(canvas: Canvas, text: String, color: Int, rightX: Float, cy: Float, alpha: Float) {
        compactTextPaint.color = color
        compactTextPaint.alpha = (250 * alpha).toInt()
        compactTextPaint.textAlign = Paint.Align.RIGHT
        val shortLabel = TextUtils.ellipsize(text, compactTextPaint, dpToPx(56f), TextUtils.TruncateAt.END).toString()
        val textY = cy - (compactTextPaint.descent() + compactTextPaint.ascent()) / 2f
        canvas.drawText(shortLabel, rightX, textY, compactTextPaint)
    }

    private fun drawAlertContent(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        if (alpha <= 0.02f) return
        val alert = activity as? IslandActivity.Alert ?: return
        val cy = pillRect.centerY()
        val pad = dpToPx(14f)
        val iconSize = dpToPx(38f)

        drawRoundedBitmapOrAccent(
            canvas, alert.icon, pillRect.left + pad, cy - iconSize / 2f,
            iconSize, iconSize, dpToPx(11f), alert.accentColor, alpha
        )

        val textLeft = pillRect.left + pad + iconSize + dpToPx(12f)
        val availW = max(dpToPx(60f), pillRect.right - pad - textLeft)

        titlePaint.textSize = dpToPx(13.5f)
        titlePaint.alpha = (255 * alpha).toInt()
        val title = TextUtils.ellipsize(alert.title, titlePaint, availW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(title, textLeft, cy - dpToPx(3f), titlePaint)

        subtitlePaint.textSize = dpToPx(12f)
        subtitlePaint.alpha = (195 * alpha).toInt()
        val msg = TextUtils.ellipsize(alert.message.ifEmpty { alert.appName }, subtitlePaint, availW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(msg, textLeft, cy + dpToPx(14f), subtitlePaint)
    }

    private fun drawExpandedContent(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        if (alpha <= 0.02f) return

        if (activity is IslandActivity.Media) {
            drawExpandedSamsungMediaCard(canvas, activity, alpha)
        } else {
            drawExpandedGenericCard(canvas, activity, alpha)
        }

        if (persistentActivities.size > 1 && transientActivity == null) {
            val dotR = dpToPx(2.2f)
            val dotGap = dpToPx(8f)
            val totalW = (persistentActivities.size - 1) * dotGap
            val startX = pillRect.centerX() - totalW / 2f
            val dotY = pillRect.bottom - dpToPx(7f)
            for (i in persistentActivities.indices) {
                accentPaint.color = if (i == currentIndex) Color.WHITE else Color.argb(85, 255, 255, 255)
                accentPaint.alpha = (240 * alpha).toInt()
                canvas.drawCircle(startX + i * dotGap, dotY, dotR, accentPaint)
            }
        }
    }

    /**
     * Samsung One UI 9.5 Expanded Media Player (matching Reference Image 4):
     * - Top small artist/device line + audio icon
     * - Bold single-line track title with small badge
     * - 1-line synced lyric
     * - Animated Wavy/Squiggly Seekbar with white-ringed glowing thumb + timestamps
     * - 5 frosted dark circular buttons: [Shuffle] [Prev] [Play/Pause] [Next] [Repeat]
     */
    private fun drawExpandedSamsungMediaCard(canvas: Canvas, media: IslandActivity.Media, alpha: Float) {
        val pad = dpToPx(18f)
        val topRowY = pillRect.top + dpToPx(26f)
        val availTopW = pillRect.width() - pad * 2f - dpToPx(28f)

        // Row 1: Small artist/output line (like "Rajesh's OnePlus Buds 3" in Image 4)
        subtitlePaint.textSize = dpToPx(12.5f)
        subtitlePaint.alpha = (210 * alpha).toInt()
        val topLabel = TextUtils.ellipsize(
            media.artist.ifEmpty { "Medya Oynatıcı" },
            subtitlePaint, availTopW, TextUtils.TruncateAt.END
        ).toString()
        canvas.drawText(topLabel, pillRect.left + pad, topRowY, subtitlePaint)

        // Top-right mini animated waveform
        drawWaveformBars(
            canvas, pillRect.right - pad - dpToPx(16f),
            topRowY - dpToPx(4f), Color.WHITE, media.isPlaying, alpha
        )

        // Row 2: Small badge + Bold Samsung One UI Track Title
        val titleRowY = topRowY + dpToPx(23f)
        val miniBadgeR = dpToPx(7.5f)
        accentPaint.color = media.glowPrimaryColor
        accentPaint.alpha = (245 * alpha).toInt()
        canvas.drawCircle(pillRect.left + pad + miniBadgeR, titleRowY - dpToPx(5f), miniBadgeR, accentPaint)

        val titleLeft = pillRect.left + pad + miniBadgeR * 2f + dpToPx(8f)
        val titleW = max(dpToPx(80f), pillRect.right - pad - titleLeft)
        titlePaint.textSize = dpToPx(15.5f)
        titlePaint.alpha = (255 * alpha).toInt()
        val titleStr = TextUtils.ellipsize(media.title, titlePaint, titleW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(titleStr, titleLeft, titleRowY, titlePaint)

        // Row 3: Optional 1-Line Synced Live Lyric
        val currentPosMs = if (isScrubbingSeekbar && media.durationMs > 0L) {
            (scrubFraction * media.durationMs).toLong()
        } else {
            media.estimatedPositionMs()
        }

        val activeLyric = if (config.showLyrics && media.lyrics.isNotEmpty()) {
            LyricsFetcher.findActiveLine(media.lyrics, currentPosMs)
        } else {
            null
        }

        if (activeLyric != lastDisplayedLyric) {
            lastDisplayedLyric = activeLyric
            lyricSlideSpring.value = dpToPx(7f)
            lyricSlideSpring.target = 0f
            lyricAlphaSpring.value = 0f
            lyricAlphaSpring.target = 1f
            startLoopIfNeeded()
        }

        val lyricY = titleRowY + dpToPx(19f)
        if (!activeLyric.isNullOrBlank()) {
            val lAlpha = (alpha * lyricAlphaSpring.value.coerceIn(0f, 1f))
            lyricPaint.alpha = (225 * lAlpha).toInt()
            val ellipLyric = TextUtils.ellipsize("♪ $activeLyric", lyricPaint, pillRect.width() - pad * 2f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(ellipLyric, pillRect.left + pad, lyricY + lyricSlideSpring.value, lyricPaint)
        }

        // Row 4: Samsung One UI Wavy / Squiggly Seekbar (exact match to Image 4!)
        val seekY = lyricY + dpToPx(18f)
        val trackLeft = pillRect.left + pad
        val trackRight = pillRect.right - pad
        seekBarDrawRect.set(trackLeft, seekY - dpToPx(3f), trackRight, seekY + dpToPx(3f))
        seekBarTouchRect.set(trackLeft - dpToPx(8f), seekY - dpToPx(15f), trackRight + dpToPx(8f), seekY + dpToPx(15f))

        val progressFrac = when {
            isScrubbingSeekbar -> scrubFraction
            media.durationMs > 0L -> (currentPosMs.toFloat() / media.durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
        val fillX = trackLeft + seekBarDrawRect.width() * progressFrac

        // Unfilled straight track
        if (fillX < trackRight - dpToPx(2f)) {
            trackRestPaint.alpha = (100 * alpha).toInt()
            canvas.drawLine(fillX, seekY, trackRight, seekY, trackRestPaint)
        }

        // Filled animated wavy line
        if (fillX > trackLeft + dpToPx(2f)) {
            wavySeekPaint.color = media.glowPrimaryColor
            wavySeekPaint.alpha = (255 * alpha).toInt()
            wavyPath.reset()
            val amp = if (media.isPlaying && !isScrubbingSeekbar) dpToPx(2.4f) else dpToPx(0.8f)
            val waveLen = dpToPx(18f)
            val step = dpToPx(2.5f)
            var x = trackLeft
            var first = true
            while (x <= fillX) {
                val y = seekY + sin(((x - trackLeft) / waveLen) * 2f * PI.toFloat() - wavePhase) * amp
                if (first) {
                    wavyPath.moveTo(x, y)
                    first = false
                } else {
                    wavyPath.lineTo(x, y)
                }
                x += step
            }
            wavyPath.lineTo(fillX, seekY)
            canvas.drawPath(wavyPath, wavySeekPaint)
        }

        // Samsung white-ringed glowing thumb circle (like Image 4)
        val knobR = if (isScrubbingSeekbar) dpToPx(7.5f) else dpToPx(5.8f)
        accentPaint.color = media.glowPrimaryColor
        accentPaint.alpha = (255 * alpha).toInt()
        canvas.drawCircle(fillX, seekY, knobR, accentPaint)
        iconStrokePaint.color = Color.WHITE
        iconStrokePaint.strokeWidth = dpToPx(2.2f)
        iconStrokePaint.alpha = (255 * alpha).toInt()
        canvas.drawCircle(fillX, seekY, knobR, iconStrokePaint)
        iconStrokePaint.strokeWidth = dpToPx(1.8f)

        // Timestamps below seekbar
        val tsY = seekY + dpToPx(17f)
        timeStampPaint.color = Color.argb((200 * alpha).toInt(), 241, 245, 249)
        timeStampPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(formatDuration(currentPosMs), trackLeft, tsY, timeStampPaint)
        timeStampPaint.textAlign = Paint.Align.RIGHT
        val durLabel = if (media.durationMs > 0L) formatDuration(media.durationMs) else "--:--"
        canvas.drawText(durLabel, trackRight, tsY, timeStampPaint)

        // Row 5: Samsung Frosted Glass Control Circles [Shuffle] [Prev] [Pause/Play] [Next] [Repeat]
        val controlsY = pillRect.bottom - dpToPx(34f)
        val cx = pillRect.centerX()
        val playR = dpToPx(22f)
        val navR = dpToPx(18.5f)
        val sideR = dpToPx(16f)
        val navGap = dpToPx(56f)
        val sideGap = dpToPx(108f)

        shuffleBtnRect.set(cx - sideGap - sideR, controlsY - sideR, cx - sideGap + sideR, controlsY + sideR)
        prevBtnRect.set(cx - navGap - navR, controlsY - navR, cx - navGap + navR, controlsY + navR)
        playBtnRect.set(cx - playR, controlsY - playR, cx + playR, controlsY + playR)
        nextBtnRect.set(cx + navGap - navR, controlsY - navR, cx + navGap + navR, controlsY + navR)
        repeatBtnRect.set(cx + sideGap - sideR, controlsY - sideR, cx + sideGap + sideR, controlsY + sideR)

        frostedCirclePaint.alpha = (115 * alpha).toInt()
        frostedCircleRimPaint.alpha = (55 * alpha).toInt()

        for (rect in listOf(prevBtnRect, playBtnRect, nextBtnRect)) {
            val rad = rect.width() / 2f
            canvas.drawCircle(rect.centerX(), rect.centerY(), rad, frostedCirclePaint)
            canvas.drawCircle(rect.centerX(), rect.centerY(), rad, frostedCircleRimPaint)
        }

        iconPaint.alpha = (255 * alpha).toInt()
        drawPrevIcon(canvas, prevBtnRect.centerX(), prevBtnRect.centerY())
        drawPlayPauseIcon(canvas, playBtnRect.centerX(), playBtnRect.centerY(), media.isPlaying)
        drawNextIcon(canvas, nextBtnRect.centerX(), nextBtnRect.centerY())

        drawShuffleIcon(canvas, shuffleBtnRect.centerX(), shuffleBtnRect.centerY(), media.shuffleEnabled, media.glowPrimaryColor, alpha)
        drawRepeatIcon(canvas, repeatBtnRect.centerX(), repeatBtnRect.centerY(), media.repeatMode, media.glowPrimaryColor, alpha)
    }

    private fun drawExpandedGenericCard(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        val pad = dpToPx(18f)
        val artSize = dpToPx(46f)
        val headerTop = pillRect.top + dpToPx(20f)

        val artBitmap: Bitmap? = when (activity) {
            is IslandActivity.Ongoing -> activity.icon
            is IslandActivity.Alert -> activity.icon
            else -> null
        }

        val titleText: String = when (activity) {
            is IslandActivity.Ongoing -> activity.title
            is IslandActivity.Alert -> activity.title
            is IslandActivity.Charging -> if (activity.isFast) "Hızlı Şarj Oluyor" else "Şarj Oluyor"
            is IslandActivity.Flashlight -> "El Feneri Açık"
            is IslandActivity.Dnd -> "Rahatsız Etme Açık"
            else -> "Nuvra"
        }

        val subText: String = when (activity) {
            is IslandActivity.Ongoing -> activity.subtitle.ifEmpty { activity.appName }
            is IslandActivity.Alert -> activity.message.ifEmpty { activity.appName }
            is IslandActivity.Charging -> "Pil seviyesi %${activity.batteryPct}"
            is IslandActivity.Flashlight -> "Kapatmak için aşağıdaki butona dokun"
            is IslandActivity.Dnd -> "Bildirim sesleri susturuldu"
            else -> ""
        }

        drawRoundedBitmapOrAccent(
            canvas, artBitmap, pillRect.left + pad, headerTop,
            artSize, artSize, dpToPx(13f), activity.accentColor, alpha
        )

        val textLeft = pillRect.left + pad + artSize + dpToPx(14f)
        val availW = max(dpToPx(80f), pillRect.right - pad - textLeft)

        titlePaint.textSize = dpToPx(15.5f)
        titlePaint.alpha = (255 * alpha).toInt()
        canvas.drawText(
            TextUtils.ellipsize(titleText, titlePaint, availW, TextUtils.TruncateAt.END).toString(),
            textLeft, headerTop + dpToPx(18f), titlePaint
        )

        subtitlePaint.textSize = dpToPx(12.5f)
        subtitlePaint.alpha = (195 * alpha).toInt()
        canvas.drawText(
            TextUtils.ellipsize(subText, subtitlePaint, availW, TextUtils.TruncateAt.END).toString(),
            textLeft, headerTop + dpToPx(37f), subtitlePaint
        )

        val controlsY = pillRect.bottom - dpToPx(34f)
        val btnH = dpToPx(34f)
        val btnTop = controlsY - btnH / 2f
        val midGap = dpToPx(10f)
        val halfW = (pillRect.width() - pad * 2f - midGap) / 2f

        openBtnRect.set(pillRect.left + pad, btnTop, pillRect.left + pad + halfW, btnTop + btnH)
        closeBtnRect.set(openBtnRect.right + midGap, btnTop, pillRect.right - pad, btnTop + btnH)

        accentPaint.color = if (activity is IslandActivity.Flashlight) Color.parseColor("#F59E0B") else Color.parseColor("#2563EB")
        accentPaint.alpha = (255 * alpha).toInt()
        canvas.drawRoundRect(openBtnRect, btnH / 2f, btnH / 2f, accentPaint)

        frostedCirclePaint.alpha = (95 * alpha).toInt()
        canvas.drawRoundRect(closeBtnRect, btnH / 2f, btnH / 2f, frostedCirclePaint)

        compactTextPaint.color = Color.WHITE
        compactTextPaint.alpha = (255 * alpha).toInt()
        compactTextPaint.textAlign = Paint.Align.CENTER
        val ty = controlsY - (compactTextPaint.descent() + compactTextPaint.ascent()) / 2f

        val primaryLabel = when (activity) {
            is IslandActivity.Flashlight -> "Feneri Kapat"
            is IslandActivity.Dnd -> "Ayarlar"
            else -> "Aç"
        }
        canvas.drawText(primaryLabel, openBtnRect.centerX(), ty, compactTextPaint)
        canvas.drawText("Kapat", closeBtnRect.centerX(), ty, compactTextPaint)
    }

    private fun drawShuffleIcon(canvas: Canvas, cx: Float, cy: Float, active: Boolean, activeColor: Int, alpha: Float) {
        iconStrokePaint.color = if (active) activeColor else Color.argb(190, 255, 255, 255)
        iconStrokePaint.alpha = ((if (active) 255 else 185) * alpha).toInt()
        val s = dpToPx(5.5f)
        canvas.drawLine(cx - s, cy - s * 0.7f, cx + s, cy + s * 0.7f, iconStrokePaint)
        canvas.drawLine(cx - s, cy + s * 0.7f, cx + s, cy - s * 0.7f, iconStrokePaint)
        canvas.drawLine(cx + s - dpToPx(3f), cy - s * 0.7f, cx + s, cy - s * 0.7f, iconStrokePaint)
        canvas.drawLine(cx + s - dpToPx(3f), cy + s * 0.7f, cx + s, cy + s * 0.7f, iconStrokePaint)
        if (active) {
            accentPaint.color = activeColor
            accentPaint.alpha = (255 * alpha).toInt()
            canvas.drawCircle(cx, cy + dpToPx(10f), dpToPx(2f), accentPaint)
        }
    }

    private fun drawRepeatIcon(canvas: Canvas, cx: Float, cy: Float, repeatMode: Int, activeColor: Int, alpha: Float) {
        val active = repeatMode > 0
        iconStrokePaint.color = if (active) activeColor else Color.argb(190, 255, 255, 255)
        iconStrokePaint.alpha = ((if (active) 255 else 185) * alpha).toInt()
        val rx = dpToPx(6.2f)
        val ry = dpToPx(4.2f)
        val rect = RectF(cx - rx, cy - ry, cx + rx, cy + ry)
        canvas.drawRoundRect(rect, dpToPx(3f), dpToPx(3f), iconStrokePaint)
        if (repeatMode == 2) {
            timeStampPaint.color = activeColor
            timeStampPaint.alpha = (255 * alpha).toInt()
            timeStampPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("1", cx, cy + dpToPx(3.5f), timeStampPaint)
        }
        if (active) {
            accentPaint.color = activeColor
            accentPaint.alpha = (255 * alpha).toInt()
            canvas.drawCircle(cx, cy + dpToPx(10f), dpToPx(2f), accentPaint)
        }
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
    }

    private fun drawRoundedBitmapOrAccent(
        canvas: Canvas, bmp: Bitmap?, left: Float, top: Float, width: Float, height: Float,
        cornerRadius: Float, accent: Int, alpha: Float
    ) {
        artRect.set(left, top, left + width, top + height)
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
            accentPaint.alpha = (235 * alpha).toInt()
            canvas.drawRoundRect(artRect, cornerRadius, cornerRadius, accentPaint)
        }
    }

    private fun drawWaveformBars(
        canvas: Canvas, startX: Float, cy: Float, tintColor: Int, playing: Boolean, alpha: Float
    ) {
        accentPaint.color = if (tintColor == Color.BLACK) Color.WHITE else tintColor
        accentPaint.alpha = (240 * alpha).toInt()
        val barW = dpToPx(2.4f)
        val barGap = dpToPx(4.2f)
        val maxH = dpToPx(13f)
        val minH = dpToPx(3.5f)
        val phases = floatArrayOf(0f, 1.3f, 2.6f, 0.7f)

        for (i in 0..3) {
            val amp = if (playing) (0.5f + 0.5f * sin(wavePhase + phases[i]).toFloat()) else 0.2f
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
