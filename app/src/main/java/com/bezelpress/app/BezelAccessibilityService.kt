package com.bezelpress.app

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

class BezelAccessibilityService : AccessibilityService(), IslandEventBus.Listener {

    companion object {
        @Volatile
        private var instanceRef: WeakReference<BezelAccessibilityService>? = null

        val instance: BezelAccessibilityService?
            get() = instanceRef?.get()

        fun isRunning(): Boolean = instance != null
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var cameraManager: CameraManager? = null
    private var displayManager: DisplayManager? = null
    private var lastDisplayRotation: Int = Surface.ROTATION_0

    // Bezel Press overlay
    private var bezelView: BezelOverlayView? = null
    private var bezelParams: WindowManager.LayoutParams? = null
    private var bezelConfig: BezelConfig = BezelConfig()

    // Dynamic Island overlay
    private var islandView: DynamicIslandOverlayView? = null
    private var islandParams: WindowManager.LayoutParams? = null
    private var islandConfig: IslandConfig = IslandConfig()
    private var currentIslandWindowMode: DynamicIslandOverlayView.WindowMode =
        DynamicIslandOverlayView.WindowMode.IDLE_HOLE

    private var activeTorchCameraId: String? = null

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                val rot = currentDisplayRotation()
                if (rot != lastDisplayRotation) {
                    lastDisplayRotation = rot
                    updateBezelPlacement()
                }
            }
        }
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (enabled) {
                activeTorchCameraId = cameraId
                if (islandConfig.enabled && islandConfig.showFlashlight) {
                    IslandEventBus.upsertPersistent(IslandActivity.Flashlight(cameraId = cameraId))
                }
            } else if (activeTorchCameraId == cameraId || activeTorchCameraId == null) {
                activeTorchCameraId = null
                IslandEventBus.removePersistent("system_flashlight")
            }
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val updatedBezel = BezelPrefs.load(this)
        val placementChanged = updatedBezel.isRightEdge != bezelConfig.isRightEdge ||
            updatedBezel.landscapeEnabled != bezelConfig.landscapeEnabled
        bezelConfig = updatedBezel
        bezelView?.updateConfig(bezelConfig)
        if (!bezelConfig.enabled) {
            bezelView?.releaseAllImmediately()
        }
        if (placementChanged) {
            updateBezelPlacement()
        }

        val updatedIsland = BezelPrefs.loadIsland(this)
        islandConfig = updatedIsland
        islandView?.updateConfig(islandConfig)
        if (!islandConfig.showFlashlight) {
            IslandEventBus.removePersistent("system_flashlight")
        } else if (activeTorchCameraId != null && islandConfig.enabled) {
            IslandEventBus.upsertPersistent(IslandActivity.Flashlight(cameraId = activeTorchCameraId!!))
        }
        syncDndState()
        updateIslandWindowParams(currentIslandWindowMode)
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    bezelView?.releaseAllImmediately()
                    islandView?.collapse()
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    if (islandConfig.enabled && islandConfig.showCharging) {
                        val pct = readBatteryPercent()
                        IslandEventBus.postTransient(
                            IslandActivity.Charging(batteryPct = pct, isFast = true),
                            durationMs = 3600L
                        )
                    }
                }
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                    syncDndState()
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        bezelConfig = BezelPrefs.load(this)
        islandConfig = BezelPrefs.loadIsland(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        lastDisplayRotation = currentDisplayRotation()

        BezelPrefs.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        }
        registerReceiver(systemReceiver, filter)

        try {
            cameraManager?.registerTorchCallback(torchCallback, mainHandler)
        } catch (_: Exception) {
        }
        try {
            displayManager?.registerDisplayListener(displayListener, mainHandler)
        } catch (_: Exception) {
        }

        attachBezelOverlay()
        attachIslandOverlay()
        IslandEventBus.addListener(this)
        syncDndState()
    }

    private fun currentDisplayRotation(): Int {
        return try {
            displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        } catch (_: Exception) {
            Surface.ROTATION_0
        }
    }

    private fun syncDndState() {
        if (!islandConfig.enabled || !islandConfig.showDnd) {
            IslandEventBus.removePersistent("system_dnd")
            return
        }
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val dndOn = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            if (dndOn) {
                IslandEventBus.upsertPersistent(IslandActivity.Dnd())
            } else {
                IslandEventBus.removePersistent("system_dnd")
            }
        } catch (_: Exception) {
        }
    }

    fun turnOffFlashlight(cameraId: String) {
        try {
            cameraManager?.setTorchMode(cameraId, false)
        } catch (_: Exception) {
        }
        IslandEventBus.removePersistent("system_flashlight")
    }

    private fun toggleFlashlight() {
        val cm = cameraManager ?: return
        try {
            val activeId = activeTorchCameraId
            if (activeId != null) {
                cm.setTorchMode(activeId, false)
            } else {
                val rearFlashId = cm.cameraIdList.firstOrNull { id ->
                    val chars = cm.getCameraCharacteristics(id)
                    val hasFlash = chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    val facing = chars.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
                    hasFlash && facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
                } ?: cm.cameraIdList.firstOrNull()
                if (rearFlashId != null) {
                    cm.setTorchMode(rearFlashId, true)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun performEmptyCapsuleAction(action: Int) {
        when (action) {
            BezelPrefs.IDLE_ACTION_FLASHLIGHT -> toggleFlashlight()
            BezelPrefs.IDLE_ACTION_OPEN_APP -> {
                try {
                    val intent = Intent(this, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                }
            }
            BezelPrefs.IDLE_ACTION_SCREENSHOT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    mainHandler.postDelayed({
                        performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                    }, 220L)
                }
            }
            BezelPrefs.IDLE_ACTION_LOCK_SCREEN -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                }
            }
            BezelPrefs.IDLE_ACTION_NOTIFICATIONS -> {
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            }
        }
    }

    override fun onActivitiesChanged(
        activities: List<IslandActivity>,
        transientAlert: IslandActivity?
    ) {
        islandView?.updateActivities(activities, transientAlert)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Never inspect screen content.
    }

    override fun onInterrupt() {
        bezelView?.releaseAllImmediately()
        islandView?.collapse()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val isPortrait = newConfig.orientation == Configuration.ORIENTATION_PORTRAIT
        lastDisplayRotation = currentDisplayRotation()
        updateBezelPlacement()
        islandView?.setPortrait(isPortrait)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!bezelConfig.enabled) return false

        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) {
                            bezelView?.setUpPressed(true)
                            triggerHapticIfEnabled()
                        }
                    }
                    KeyEvent.ACTION_UP -> bezelView?.setUpPressed(false)
                }
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) {
                            bezelView?.setDownPressed(true)
                            triggerHapticIfEnabled()
                        }
                    }
                    KeyEvent.ACTION_UP -> bezelView?.setDownPressed(false)
                }
            }
        }
        return false
    }

    // --- Bezel Press controls ---
    fun setBezelPreviewMode(enabled: Boolean) {
        bezelView?.setPreviewMode(enabled)
    }

    fun pulseUp() {
        bezelView?.pulseUp()
        triggerHapticIfEnabled()
    }

    fun pulseDown() {
        bezelView?.pulseDown()
        triggerHapticIfEnabled()
    }

    // --- Dynamic Island controls ---
    fun setIslandPreviewMode(enabled: Boolean) {
        islandView?.setPreviewMode(enabled)
    }

    fun expandIsland() {
        islandView?.expandNow()
    }

    fun triggerDemoMusic() {
        val sampleLyrics = listOf(
            LyricLine(0L, "Waiting in a car, waiting for a ride in the dark"),
            LyricLine(4000L, "The night city grows, look and see her eyes, they glow")
        )
        IslandEventBus.postTransient(
            IslandActivity.Media(
                id = "demo_music",
                title = "Midnight City",
                artist = "M83 • Hurry Up, We're Dreaming",
                art = null,
                isPlaying = true,
                durationMs = 243_000L,
                positionMs = 42_000L,
                positionUpdatedAtMs = SystemClock.uptimeMillis(),
                glowPrimaryColor = Color.parseColor("#EC4899"),
                glowSecondaryColor = Color.parseColor("#3B82F6"),
                lyrics = sampleLyrics,
                accentColor = Color.parseColor("#EC4899")
            ),
            durationMs = 6500L
        )
    }

    fun triggerDemoNotification() {
        IslandEventBus.postTransient(
            IslandActivity.Alert(
                id = "demo_alert",
                appName = "Mesajlar",
                title = "Nuvra Bildirim",
                message = "One UI 9.5 tarzı yumuşak yaylı bildirim adası!",
                icon = null,
                accentColor = Color.parseColor("#2563EB")
            ),
            durationMs = 4200L
        )
    }

    fun triggerDemoCharging() {
        IslandEventBus.postTransient(
            IslandActivity.Charging(
                batteryPct = readBatteryPercent(),
                isFast = true
            ),
            durationMs = 3600L
        )
    }

    private fun readBatteryPercent(): Int {
        return try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100) / scale else 85
        } catch (_: Exception) {
            85
        }
    }

    private fun attachBezelOverlay() {
        val wm = windowManager ?: return
        if (bezelView != null) return

        val rotation = currentDisplayRotation()
        lastDisplayRotation = rotation

        val view = BezelOverlayView(this).apply {
            updateConfig(bezelConfig)
            setDisplayRotation(rotation)
        }

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        val params = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            applyCutoutMode(this)
        }

        applyBezelEdgeParams(params, rotation)

        try {
            wm.addView(view, params)
            bezelView = view
            bezelParams = params
        } catch (_: Exception) {
            bezelView = null
            bezelParams = null
        }
    }

    private fun applyBezelEdgeParams(params: WindowManager.LayoutParams, rotation: Int) {
        val stripPx = (52f * resources.displayMetrics.density).toInt()
        val (edge, _) = BezelOverlayView.resolvePlacement(rotation, bezelConfig.isRightEdge)
        when (edge) {
            BezelOverlayView.ScreenEdge.RIGHT -> {
                params.width = stripPx
                params.height = WindowManager.LayoutParams.MATCH_PARENT
                params.gravity = Gravity.END or Gravity.TOP
            }
            BezelOverlayView.ScreenEdge.LEFT -> {
                params.width = stripPx
                params.height = WindowManager.LayoutParams.MATCH_PARENT
                params.gravity = Gravity.START or Gravity.TOP
            }
            BezelOverlayView.ScreenEdge.TOP -> {
                params.width = WindowManager.LayoutParams.MATCH_PARENT
                params.height = stripPx
                params.gravity = Gravity.TOP or Gravity.START
            }
            BezelOverlayView.ScreenEdge.BOTTOM -> {
                params.width = WindowManager.LayoutParams.MATCH_PARENT
                params.height = stripPx
                params.gravity = Gravity.BOTTOM or Gravity.START
            }
        }
    }

    private fun updateBezelPlacement() {
        val wm = windowManager ?: return
        val view = bezelView ?: return
        val params = bezelParams ?: return
        val rotation = currentDisplayRotation()

        view.setDisplayRotation(rotation)
        applyBezelEdgeParams(params, rotation)
        try {
            wm.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun attachIslandOverlay() {
        val wm = windowManager ?: return
        if (islandView != null) return

        val view = DynamicIslandOverlayView(
            context = this,
            useWindowPositioning = true,
            onWindowModeChanged = { winMode ->
                updateIslandWindowParams(winMode)
            },
            onEmptyCapsuleAction = { action ->
                performEmptyCapsuleAction(action)
            }
        ).apply {
            updateConfig(islandConfig)
            setPortrait(resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
        }

        currentIslandWindowMode = if (islandConfig.enabled) {
            DynamicIslandOverlayView.WindowMode.IDLE_HOLE
        } else {
            DynamicIslandOverlayView.WindowMode.DISABLED
        }

        val params = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            applyCutoutMode(this)
        }

        try {
            wm.addView(view, params)
            islandView = view
            islandParams = params
            updateIslandWindowParams(currentIslandWindowMode)
        } catch (_: Exception) {
            islandView = null
            islandParams = null
        }
    }

    private fun updateIslandWindowParams(winMode: DynamicIslandOverlayView.WindowMode) {
        currentIslandWindowMode = winMode
        val wm = windowManager ?: return
        val view = islandView ?: return
        val params = islandParams ?: return
        val density = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels

        val xPx = (islandConfig.offsetXDp * density).toInt()
        val yPx = ((islandConfig.topMarginDp - 2f).coerceAtLeast(0f) * density).toInt()

        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        when (winMode) {
            DynamicIslandOverlayView.WindowMode.DISABLED -> {
                params.x = 0
                params.y = 0
                params.width = 1
                params.height = 1
                params.flags = baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }

            DynamicIslandOverlayView.WindowMode.CLOSING -> {
                params.x = xPx
                params.y = yPx
                params.flags = baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }

            DynamicIslandOverlayView.WindowMode.IDLE_HOLE -> {
                val holePx = (islandConfig.idleHoleSizeDp * density).toInt()
                params.x = xPx
                params.y = yPx
                params.width = holePx
                params.height = holePx
                params.flags = baseFlags
            }

            DynamicIslandOverlayView.WindowMode.COMPACT -> {
                // Extra 24dp horizontal room strictly for the curved side stack peek arcs ( )
                params.x = xPx
                params.y = yPx
                params.width = ((islandConfig.pillWidthDp + 24f) * density).toInt()
                params.height = ((islandConfig.pillHeightDp + 6f) * density).toInt()
                params.flags = baseFlags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            }

            DynamicIslandOverlayView.WindowMode.ALERT -> {
                val alertW = maxOf(islandConfig.pillWidthDp, 296f) + 12f
                params.x = xPx
                params.y = yPx
                params.width = (alertW * density).toInt()
                params.height = (68f * density).toInt()
                params.flags = baseFlags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            }

            DynamicIslandOverlayView.WindowMode.EXPANDED -> {
                val expW = minOf(screenW - (16f * density).toInt(), (354f * density).toInt())
                params.x = xPx
                params.y = yPx
                params.width = expW
                params.height = (210f * density).toInt()
                params.flags = baseFlags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            }
        }

        try {
            wm.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun applyCutoutMode(params: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun detachOverlays() {
        val wm = windowManager ?: return
        bezelView?.let { try { wm.removeViewImmediate(it) } catch (_: Exception) {} }
        islandView?.let { try { wm.removeViewImmediate(it) } catch (_: Exception) {} }
        bezelView = null
        bezelParams = null
        islandView = null
        islandParams = null
    }

    private fun triggerHapticIfEnabled() {
        if (!bezelConfig.hapticEnabled) return
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (!vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(10L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        IslandEventBus.removeListener(this)
        try {
            cameraManager?.unregisterTorchCallback(torchCallback)
        } catch (_: Exception) {
        }
        try {
            displayManager?.unregisterDisplayListener(displayListener)
        } catch (_: Exception) {
        }
        try {
            BezelPrefs.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        } catch (_: Exception) {
        }
        try {
            unregisterReceiver(systemReceiver)
        } catch (_: Exception) {
        }
        detachOverlays()
    }
}
