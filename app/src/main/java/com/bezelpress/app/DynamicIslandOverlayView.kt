package com.bezelpress.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.Settings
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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Samsung One UI 9.5-inspired Dynamic Island centered around the front camera punch-hole,
 * powered by coupled damped spring physics (60/90/120Hz).
 *
 * Features:
 * - Curved side stack peek arcs "(" and ")" in compact pill mode when multiple live panels exist
 * - Silky horizontal swipe carousel in BOTH compact pill and expanded card modes
 * - Album art animated dual-tone aurora glow, interactive seekbar, shuffle/repeat, and 1-line synced lyrics
 * - Real hardware Flashlight off control, DND, Clock, Maps, Voice Recorder & all One UI 9.5 live modules
 * - Invisible punch-hole tap-to-expand when idle (zero dead touch area anywhere on screen)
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

    // Touch & Seekbar scrubbing state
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
    private val artRect = RectF()
    private val arcRect = RectF()

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    // Paints
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(52, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1f)
    }

    private val previewBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 59, 130, 246)
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.6f)
    }

    private val sideArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dpToPx(3.6f)
    }

    private val sideArcRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dpToPx(4.8f)
    }

    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3B82F6")
        style = Paint.Style.FILL
    }

    private val subtleButtonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(34, 255, 255, 255)
        style = Paint.Style.FILL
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
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 226, 232, 240)
        textSize = dpToPx(12.5f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private val lyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 241, 245, 249)
        textSize = dpToPx(12.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.ITALIC)
    }

    private val timeStampPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 226, 232, 240)
        textSize = dpToPx(10.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val compactTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dpToPx(12f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val autoCollapseRunnable = Runnable {
        if (mode == DisplayMode.EXPANDED && !isScrubbingSeekbar) {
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
            val needsContinuous = (isLiveMedia || isLiveRecorder || (previewMode && mode == DisplayMode.COMPACT)) &&
                alphaSpring.value > 0.05f && isPortrait && config.enabled

            if (needsContinuous) {
                wavePhase = (wavePhase + dt * 6.5f) % (2f * PI.toFloat())
                glowPhase = (glowPhase + dt * 1.15f) % (2f * PI.toFloat())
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
        setMode(DisplayMode.EXPANDED)
        scheduleAutoCollapse()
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
            } else if (mode == DisplayMode.EXPANDED && !forceCollapse) {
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
                val maxW = min(screenW - dpToPx(20f), dpToPx(344f))
                val active = activeActivity()
                val expandedH = if (active is IslandActivity.Media) dpToPx(212f) else dpToPx(148f)
                widthSpring.target = max(dpToPx(284f), maxW)
                heightSpring.target = expandedH
                radiusSpring.target = dpToPx(34f)
                alphaSpring.target = 1f
                expandSpring.target = 1f
                notifyWindowMode(WindowMode.EXPANDED)
            }
        }
        updateArcTargets()
        startLoopIfNeeded()
    }

    private fun scheduleAutoCollapse() {
        removeCallbacks(autoCollapseRunnable)
        postDelayed(autoCollapseRunnable, 7000L)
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

        // Invisible punch-hole tap when idle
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

        val active = activeActivity()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downInTarget = pillRect.contains(downX, downY)
                if (!downInTarget) {
                    if (mode == DisplayMode.EXPANDED) collapse()
                    return false
                }

                // Check if user grabbed the interactive seekbar in expanded media mode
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
                    scheduleAutoCollapse()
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

                // Horizontal swipe carousel in BOTH compact AND expanded modes!
                if (abs(dx) > dpToPx(26f) && abs(dx) > abs(dy) && persistentActivities.size > 1) {
                    val dir = if (dx < 0) 1 else -1
                    val nextIdx = (currentIndex + dir + persistentActivities.size) % persistentActivities.size
                    switchPanelAnimated(nextIdx, dir)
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
        // Smooth horizontal slide + crossfade carousel animation
        contentSlideSpring.value = direction * dpToPx(58f)
        contentSlideSpring.target = 0f
        contentFadeSpring.value = 0.15f
        contentFadeSpring.target = 1f
        // Subtle elastic pill bounce
        widthSpring.velocity += dpToPx(210f)
        if (mode == DisplayMode.EXPANDED) {
            val active = activeActivity()
            heightSpring.target = if (active is IslandActivity.Media) dpToPx(212f) else dpToPx(148f)
            scheduleAutoCollapse()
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
        val active = activeActivity()

        if (mode == DisplayMode.COMPACT || mode == DisplayMode.ALERT) {
            setMode(DisplayMode.EXPANDED)
            scheduleAutoCollapse()
            return
        }

        if (mode == DisplayMode.EXPANDED) {
            scheduleAutoCollapse()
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
                    if (y < pillRect.top + dpToPx(84f)) {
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
                        if (!launchIntent(active)) openNuvraApp()
                        collapse()
                        return
                    }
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

    private fun toggleMediaShuffle(media: IslandActivity.Media) {
        val next = !media.shuffleEnabled
        // Try player's real custom shuffle action if exposed (Spotify, YT Music, Samsung Music, etc.)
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

        pillRect.set(centerX - w / 2f, topY, centerX + w / 2f, topY + h)

        // Draw One UI 9.5 curved side stack peek arcs "(" and ")" outside the compact pill
        val exp = expandSpring.value.coerceIn(0f, 1f)
        if (exp < 0.2f) {
            val arcBaseAlpha = (1f - exp / 0.2f) * alpha
            drawCurvedSideArcs(canvas, r, arcBaseAlpha)
        }

        val saveCount = canvas.save()
        bgPaint.alpha = (255 * alpha).toInt()
        canvas.drawRoundRect(pillRect, r, r, bgPaint)

        // Clip inner aurora glow + content to the morphing rounded rectangle
        clipPath.reset()
        clipPath.addRoundRect(pillRect, r, r, Path.Direction.CW)
        canvas.clipPath(clipPath)

        val active = activeActivity() ?: if (previewMode) {
            IslandActivity.Media(
                id = "preview",
                title = "Nuvra Dynamic Island",
                artist = "Kamera deliğine hizala",
                art = null,
                isPlaying = true,
                durationMs = 210_000L,
                positionMs = 64_000L
            )
        } else if (mode == DisplayMode.EXPANDED) {
            val nowTime = timeFormat.format(Date())
            val pct = readBatteryPct()
            IslandActivity.Ongoing(
                id = "idle_peek",
                kind = OngoingKind.GENERIC,
                appName = "Nuvra",
                title = "Nuvra • $nowTime",
                subtitle = "Pil %$pct • Aktif etkinlik yok",
                icon = null,
                accentColor = Color.parseColor("#3B82F6")
            )
        } else {
            null
        }

        // Album-art / module ambient aurora glow inside the expanded card
        if (active != null && exp > 0.25f) {
            drawAmbientAuroraGlow(canvas, active, ((exp - 0.25f) / 0.75f) * alpha)
        }

        // Apply horizontal carousel slide + crossfade to inner content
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

        // Subtle One UI 9.5 glass rim on top of the clipped body
        val rimPaint = if (previewMode) previewBorderPaint else borderPaint
        rimPaint.alpha = ((if (previewMode) 220 else if (mode == DisplayMode.EXPANDED) 65 else 42) * alpha).toInt()
        canvas.drawRoundRect(pillRect, r, r, rimPaint)
    }

    /**
     * Draws the signature One UI 9.5 curved side slivers "(" on left / ")" on right
     * indicating additional live panels accessible via horizontal swipe.
     */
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
            sideArcRimPaint.alpha = (95 * rightA).toInt()
            sideArcPaint.alpha = (235 * rightA).toInt()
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
            sideArcRimPaint.alpha = (95 * leftA).toInt()
            sideArcPaint.alpha = (235 * leftA).toInt()
            canvas.drawArc(arcRect, 146f, 68f, false, sideArcRimPaint)
            canvas.drawArc(arcRect, 146f, 68f, false, sideArcPaint)
        }
    }

    /**
     * Renders a soft, organically drifting dual-tone aurora halo behind the expanded card
     * using the album cover's extracted dominant colors (or module accent).
     */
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

        val pAlpha1 = (88 * alpha).toInt().coerceIn(0, 255)
        val c1Start = Color.argb(pAlpha1, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
        glowPaint.shader = RadialGradient(gx1, gy1, max(10f, r1), c1Start, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(pillRect, glowPaint)

        val gx2 = pillRect.right - pillRect.width() * 0.22f - driftX * 0.8f
        val gy2 = pillRect.bottom - pillRect.height() * 0.24f - driftY * 0.8f
        val r2 = pillRect.width() * 0.56f

        val pAlpha2 = (74 * alpha).toInt().coerceIn(0, 255)
        val c2Start = Color.argb(pAlpha2, Color.red(secondaryColor), Color.green(secondaryColor), Color.blue(secondaryColor))
        glowPaint.shader = RadialGradient(gx2, gy2, max(10f, r2), c2Start, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(pillRect, glowPaint)
        glowPaint.shader = null
    }

    private fun drawCompactContent(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        if (alpha <= 0.02f) return
        val cy = pillRect.centerY()
        val pad = dpToPx(8f)
        val iconSize = min(pillRect.height() - dpToPx(10f), dpToPx(22f))
        val leftCx = pillRect.left + pad + iconSize / 2f

        when (activity) {
            is IslandActivity.Media -> {
                drawCircularBitmapOrAccent(canvas, activity.art, leftCx, cy, iconSize / 2f, activity.glowPrimaryColor, alpha)
                drawWaveformBars(canvas, pillRect.right - pad - dpToPx(16f), cy, activity.glowPrimaryColor, activity.isPlaying, alpha)
            }

            is IslandActivity.Flashlight -> {
                accentPaint.color = activity.accentColor
                accentPaint.alpha = (255 * alpha).toInt()
                canvas.drawCircle(leftCx, cy, dpToPx(6f), accentPaint)
                drawCompactBadge(canvas, "Fener", activity.accentColor, pillRect.right - pad, cy, alpha)
            }

            is IslandActivity.Dnd -> {
                accentPaint.color = activity.accentColor
                accentPaint.alpha = (255 * alpha).toInt()
                canvas.drawCircle(leftCx, cy, dpToPx(6f), accentPaint)
                drawCompactBadge(canvas, "Sessiz", activity.accentColor, pillRect.right - pad, cy, alpha)
            }

            is IslandActivity.Charging -> {
                accentPaint.color = activity.accentColor
                accentPaint.alpha = (255 * alpha).toInt()
                canvas.drawCircle(leftCx, cy, dpToPx(5.5f), accentPaint)
                drawCompactBadge(canvas, "${activity.batteryPct}%", activity.accentColor, pillRect.right - pad, cy, alpha)
            }

            is IslandActivity.Ongoing -> {
                if (activity.kind == OngoingKind.RECORDER) {
                    accentPaint.color = Color.parseColor("#EF4444")
                    accentPaint.alpha = ((170 + 85 * sin(wavePhase)).toInt() * alpha).toInt().coerceIn(0, 255)
                    canvas.drawCircle(leftCx, cy, dpToPx(5.5f), accentPaint)
                    drawWaveformBars(canvas, pillRect.right - pad - dpToPx(16f), cy, Color.parseColor("#EF4444"), true, alpha)
                } else {
                    drawCircularBitmapOrAccent(canvas, activity.icon, leftCx, cy, iconSize / 2f, activity.accentColor, alpha)
                    val label = activity.compactBadge.ifEmpty { activity.subtitle.ifEmpty { activity.title } }
                    drawCompactBadge(canvas, label, Color.WHITE, pillRect.right - pad, cy, alpha)
                }
            }

            is IslandActivity.Alert -> {
                drawCircularBitmapOrAccent(canvas, activity.icon, leftCx, cy, iconSize / 2f, activity.accentColor, alpha)
                accentPaint.color = activity.accentColor
                accentPaint.alpha = (255 * alpha).toInt()
                canvas.drawCircle(pillRect.right - pad - dpToPx(6f), cy, dpToPx(4f), accentPaint)
            }
        }
    }

    private fun drawCompactBadge(canvas: Canvas, text: String, color: Int, rightX: Float, cy: Float, alpha: Float) {
        compactTextPaint.color = color
        compactTextPaint.alpha = (245 * alpha).toInt()
        compactTextPaint.textAlign = Paint.Align.RIGHT
        val shortLabel = TextUtils.ellipsize(text, compactTextPaint, dpToPx(54f), TextUtils.TruncateAt.END).toString()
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
            iconSize, dpToPx(12f), alert.accentColor, alpha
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

        if (activity is IslandActivity.Media) {
            drawExpandedMediaCard(canvas, activity, alpha)
        } else {
            drawExpandedGenericCard(canvas, activity, alpha)
        }

        // Page indicator dots when multiple live panels exist
        if (persistentActivities.size > 1 && transientActivity == null) {
            val dotR = dpToPx(2.3f)
            val dotGap = dpToPx(8f)
            val totalW = (persistentActivities.size - 1) * dotGap
            val startX = pillRect.centerX() - totalW / 2f
            val dotY = pillRect.bottom - dpToPx(8f)
            for (i in persistentActivities.indices) {
                accentPaint.color = if (i == currentIndex) Color.WHITE else Color.argb(80, 255, 255, 255)
                accentPaint.alpha = (240 * alpha).toInt()
                canvas.drawCircle(startX + i * dotGap, dotY, dotR, accentPaint)
            }
        }
    }

    private fun drawExpandedMediaCard(canvas: Canvas, media: IslandActivity.Media, alpha: Float) {
        val pad = dpToPx(18f)
        val artSize = dpToPx(50f)
        val headerTop = pillRect.top + dpToPx(20f)

        // Album Art
        drawRoundedBitmapOrAccent(
            canvas, media.art, pillRect.left + pad, headerTop,
            artSize, dpToPx(14f), media.glowPrimaryColor, alpha
        )

        // Song Title & Artist
        val textLeft = pillRect.left + pad + artSize + dpToPx(13f)
        val textRight = pillRect.right - pad - dpToPx(24f)
        val availW = max(dpToPx(80f), textRight - textLeft)

        titlePaint.textSize = dpToPx(15.5f)
        titlePaint.alpha = (255 * alpha).toInt()
        val titleStr = TextUtils.ellipsize(media.title, titlePaint, availW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(titleStr, textLeft, headerTop + dpToPx(19f), titlePaint)

        subtitlePaint.textSize = dpToPx(12.5f)
        subtitlePaint.alpha = (190 * alpha).toInt()
        val artistStr = TextUtils.ellipsize(media.artist.ifEmpty { "Medya Çalıyor" }, subtitlePaint, availW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(artistStr, textLeft, headerTop + dpToPx(38f), subtitlePaint)

        // Top-right equalizer tinted with album color
        drawWaveformBars(
            canvas, pillRect.right - pad - dpToPx(14f),
            headerTop + dpToPx(22f), media.glowPrimaryColor, media.isPlaying, alpha
        )

        // 1-Line Synced Live Lyric (if enabled & available)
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
            lyricSlideSpring.value = dpToPx(8f)
            lyricSlideSpring.target = 0f
            lyricAlphaSpring.value = 0f
            lyricAlphaSpring.target = 1f
            startLoopIfNeeded()
        }

        val lyricY = headerTop + artSize + dpToPx(18f)
        if (!activeLyric.isNullOrBlank()) {
            val lAlpha = (alpha * lyricAlphaSpring.value.coerceIn(0f, 1f))
            lyricPaint.alpha = (230 * lAlpha).toInt()
            val lyricW = pillRect.width() - pad * 2f
            val ellipLyric = TextUtils.ellipsize("♪ $activeLyric", lyricPaint, lyricW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(ellipLyric, pillRect.left + pad, lyricY + lyricSlideSpring.value, lyricPaint)
        }

        // Interactive Seekbar (Kaydırma Çubuğu)
        val seekY = lyricY + dpToPx(18f)
        val trackH = dpToPx(4.5f)
        val trackLeft = pillRect.left + pad
        val trackRight = pillRect.right - pad
        seekBarDrawRect.set(trackLeft, seekY - trackH / 2f, trackRight, seekY + trackH / 2f)
        seekBarTouchRect.set(trackLeft - dpToPx(8f), seekY - dpToPx(14f), trackRight + dpToPx(8f), seekY + dpToPx(14f))

        val progressFrac = when {
            isScrubbingSeekbar -> scrubFraction
            media.durationMs > 0L -> (currentPosMs.toFloat() / media.durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

        // Track background
        subtleButtonPaint.alpha = (55 * alpha).toInt()
        canvas.drawRoundRect(seekBarDrawRect, trackH / 2f, trackH / 2f, subtleButtonPaint)

        // Track filled progress
        val fillX = trackLeft + seekBarDrawRect.width() * progressFrac
        accentPaint.color = media.glowPrimaryColor
        accentPaint.alpha = (255 * alpha).toInt()
        if (fillX > trackLeft + dpToPx(1f)) {
            canvas.drawRoundRect(trackLeft, seekBarDrawRect.top, fillX, seekBarDrawRect.bottom, trackH / 2f, trackH / 2f, accentPaint)
        }

        // Scrub thumb knob
        val knobR = if (isScrubbingSeekbar) dpToPx(6.8f) else dpToPx(4.8f)
        iconPaint.alpha = (255 * alpha).toInt()
        canvas.drawCircle(fillX, seekY, knobR, iconPaint)

        // Elapsed & Total timestamps
        val tsY = seekY + dpToPx(15f)
        timeStampPaint.alpha = (165 * alpha).toInt()
        timeStampPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(formatDuration(currentPosMs), trackLeft, tsY, timeStampPaint)
        timeStampPaint.textAlign = Paint.Align.RIGHT
        val durLabel = if (media.durationMs > 0L) formatDuration(media.durationMs) else "--:--"
        canvas.drawText(durLabel, trackRight, tsY, timeStampPaint)

        // 5-Button Media Controls: [Shuffle] [Prev] [Play/Pause] [Next] [Repeat]
        val controlsY = pillRect.bottom - dpToPx(36f)
        val cx = pillRect.centerX()
        val playR = dpToPx(21f)
        val navR = dpToPx(18f)
        val sideR = dpToPx(16f)
        val navGap = dpToPx(56f)
        val sideGap = dpToPx(108f)

        shuffleBtnRect.set(cx - sideGap - sideR, controlsY - sideR, cx - sideGap + sideR, controlsY + sideR)
        prevBtnRect.set(cx - navGap - navR, controlsY - navR, cx - navGap + navR, controlsY + navR)
        playBtnRect.set(cx - playR, controlsY - playR, cx + playR, controlsY + playR)
        nextBtnRect.set(cx + navGap - navR, controlsY - navR, cx + navGap + navR, controlsY + navR)
        repeatBtnRect.set(cx + sideGap - sideR, controlsY - sideR, cx + sideGap + sideR, controlsY + sideR)

        subtleButtonPaint.alpha = (34 * alpha).toInt()
        canvas.drawCircle(prevBtnRect.centerX(), prevBtnRect.centerY(), navR, subtleButtonPaint)
        canvas.drawCircle(nextBtnRect.centerX(), nextBtnRect.centerY(), navR, subtleButtonPaint)

        accentPaint.color = media.glowPrimaryColor
        accentPaint.alpha = (255 * alpha).toInt()
        canvas.drawCircle(playBtnRect.centerX(), playBtnRect.centerY(), playR, accentPaint)

        iconPaint.alpha = (255 * alpha).toInt()
        drawPrevIcon(canvas, prevBtnRect.centerX(), prevBtnRect.centerY())
        drawPlayPauseIcon(canvas, playBtnRect.centerX(), playBtnRect.centerY(), media.isPlaying)
        drawNextIcon(canvas, nextBtnRect.centerX(), nextBtnRect.centerY())

        drawShuffleIcon(canvas, shuffleBtnRect.centerX(), shuffleBtnRect.centerY(), media.shuffleEnabled, media.glowPrimaryColor, alpha)
        drawRepeatIcon(canvas, repeatBtnRect.centerX(), repeatBtnRect.centerY(), media.repeatMode, media.glowPrimaryColor, alpha)
    }

    private fun drawExpandedGenericCard(canvas: Canvas, activity: IslandActivity, alpha: Float) {
        val pad = dpToPx(18f)
        val artSize = dpToPx(48f)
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
            artSize, dpToPx(14f), activity.accentColor, alpha
        )

        val textLeft = pillRect.left + pad + artSize + dpToPx(14f)
        val availW = max(dpToPx(80f), pillRect.right - pad - textLeft)

        titlePaint.textSize = dpToPx(15.5f)
        titlePaint.alpha = (255 * alpha).toInt()
        canvas.drawText(
            TextUtils.ellipsize(titleText, titlePaint, availW, TextUtils.TruncateAt.END).toString(),
            textLeft, headerTop + dpToPx(19f), titlePaint
        )

        subtitlePaint.textSize = dpToPx(13f)
        subtitlePaint.alpha = (185 * alpha).toInt()
        canvas.drawText(
            TextUtils.ellipsize(subText, subtitlePaint, availW, TextUtils.TruncateAt.END).toString(),
            textLeft, headerTop + dpToPx(38f), subtitlePaint
        )

        val controlsY = pillRect.bottom - dpToPx(36f)
        val btnH = dpToPx(34f)
        val btnTop = controlsY - btnH / 2f
        val midGap = dpToPx(10f)
        val halfW = (pillRect.width() - pad * 2f - midGap) / 2f

        openBtnRect.set(pillRect.left + pad, btnTop, pillRect.left + pad + halfW, btnTop + btnH)
        closeBtnRect.set(openBtnRect.right + midGap, btnTop, pillRect.right - pad, btnTop + btnH)

        accentPaint.color = if (activity is IslandActivity.Flashlight) Color.parseColor("#F59E0B") else Color.parseColor("#2563EB")
        accentPaint.alpha = (255 * alpha).toInt()
        canvas.drawRoundRect(openBtnRect, btnH / 2f, btnH / 2f, accentPaint)

        subtleButtonPaint.alpha = (42 * alpha).toInt()
        canvas.drawRoundRect(closeBtnRect, btnH / 2f, btnH / 2f, subtleButtonPaint)

        compactTextPaint.color = Color.WHITE
        compactTextPaint.alpha = (255 * alpha).toInt()
        compactTextPaint.textAlign = Paint.Align.CENTER
        val ty = controlsY - (compactTextPaint.descent() + compactTextPaint.ascent()) / 2f

        val primaryLabel = when (activity) {
            is IslandActivity.Flashlight -> "Feneri Kapat"
            is IslandActivity.Dnd -> "Ayarlar"
            else -> if (activity.id == "idle_peek") "Nuvra'yı Aç" else "Aç"
        }
        canvas.drawText(primaryLabel, openBtnRect.centerX(), ty, compactTextPaint)
        canvas.drawText("Kapat", closeBtnRect.centerX(), ty, compactTextPaint)
    }

    private fun drawShuffleIcon(canvas: Canvas, cx: Float, cy: Float, active: Boolean, activeColor: Int, alpha: Float) {
        iconStrokePaint.color = if (active) activeColor else Color.argb(175, 255, 255, 255)
        iconStrokePaint.alpha = ((if (active) 255 else 170) * alpha).toInt()
        val s = dpToPx(5.5f)
        // Crossing arrows
        canvas.drawLine(cx - s, cy - s * 0.7f, cx + s, cy + s * 0.7f, iconStrokePaint)
        canvas.drawLine(cx - s, cy + s * 0.7f, cx + s, cy - s * 0.7f, iconStrokePaint)
        // Small arrowheads on right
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
        iconStrokePaint.color = if (active) activeColor else Color.argb(175, 255, 255, 255)
        iconStrokePaint.alpha = ((if (active) 255 else 170) * alpha).toInt()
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
        return String.format(Locale.getDefault(), "%d:%02d", mins, secs)
    }

    private fun drawCircularBitmapOrAccent(
        canvas: Canvas, bmp: Bitmap?, cx: Float, cy: Float, radius: Float, accent: Int, alpha: Float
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
        canvas: Canvas, bmp: Bitmap?, left: Float, top: Float, size: Float, cornerRadius: Float, accent: Int, alpha: Float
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
        canvas: Canvas, startX: Float, cy: Float, tintColor: Int, playing: Boolean, alpha: Float
    ) {
        accentPaint.color = if (tintColor == Color.BLACK) Color.parseColor("#60A5FA") else tintColor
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
