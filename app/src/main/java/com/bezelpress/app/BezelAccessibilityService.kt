package com.bezelpress.app

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.BatteryManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.KeyEvent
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

    private var windowManager: WindowManager? = null

    // Bezel Press overlay
    private var bezelView: BezelOverlayView? = null
    private var bezelParams: WindowManager.LayoutParams? = null
    private var bezelConfig: BezelConfig = BezelConfig()

    // Dynamic Island overlay
    private var islandView: DynamicIslandOverlayView? = null
    private var islandParams: WindowManager.LayoutParams? = null
    private var islandConfig: IslandConfig = IslandConfig()

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val updatedBezel = BezelPrefs.load(this)
        val edgeChanged = updatedBezel.isRightEdge != bezelConfig.isRightEdge
        bezelConfig = updatedBezel
        bezelView?.updateConfig(bezelConfig)
        if (!bezelConfig.enabled) {
            bezelView?.releaseAllImmediately()
        }
        if (edgeChanged) {
            updateBezelGravity()
        }

        val updatedIsland = BezelPrefs.loadIsland(this)
        islandConfig = updatedIsland
        islandView?.updateConfig(islandConfig)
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
                            IslandActivity.Charging(
                                batteryPct = pct,
                                isFast = true
                            ),
                            durationMs = 3600L
                        )
                    }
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

        BezelPrefs.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
        }
        registerReceiver(systemReceiver, filter)

        attachBezelOverlay()
        attachIslandOverlay()
        IslandEventBus.addListener(this)
    }

    override fun onActivitiesChanged(
        activities: List<IslandActivity>,
        transientAlert: IslandActivity?
    ) {
        islandView?.updateActivities(activities, transientAlert)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused — we never inspect screen content.
    }

    override fun onInterrupt() {
        bezelView?.releaseAllImmediately()
        islandView?.collapse()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val isPortrait = newConfig.orientation == Configuration.ORIENTATION_PORTRAIT
        bezelView?.setPortrait(isPortrait)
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
                    KeyEvent.ACTION_UP -> {
                        bezelView?.setUpPressed(false)
                    }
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
                    KeyEvent.ACTION_UP -> {
                        bezelView?.setDownPressed(false)
                    }
                }
            }
        }
        return false
    }

    // --- Bezel Press controls for UI ---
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

    // --- Dynamic Island controls for UI ---
    fun setIslandPreviewMode(enabled: Boolean) {
        islandView?.setPreviewMode(enabled)
    }

    fun expandIsland() {
        islandView?.expandNow()
    }

    fun triggerDemoMusic() {
        IslandEventBus.postTransient(
            IslandActivity.Media(
                id = "demo_music",
                title = "Midnight City",
                artist = "M83 • Nuvra Önizleme",
                art = null,
                isPlaying = true,
                accentColor = Color.parseColor("#3B82F6")
            ),
            durationMs = 5500L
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

        val view = BezelOverlayView(this).apply {
            updateConfig(bezelConfig)
            setPortrait(resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
        }

        val stripWidthPx = (52f * resources.displayMetrics.density).toInt()
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        val params = WindowManager.LayoutParams(
            stripWidthPx,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = if (bezelConfig.isRightEdge) {
                Gravity.END or Gravity.TOP
            } else {
                Gravity.START or Gravity.TOP
            }
            applyCutoutMode(this)
        }

        try {
            wm.addView(view, params)
            bezelView = view
            bezelParams = params
        } catch (_: Exception) {
            bezelView = null
            bezelParams = null
        }
    }

    private fun attachIslandOverlay() {
        val wm = windowManager ?: return
        if (islandView != null) return

        val view = DynamicIslandOverlayView(this) { winMode ->
            updateIslandWindowParams(winMode)
        }.apply {
            updateConfig(islandConfig)
            setPortrait(resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
        }

        val density = resources.displayMetrics.density
        val initialFlags = if (islandConfig.enabled) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        }

        val params = WindowManager.LayoutParams(
            if (islandConfig.enabled) (56f * density).toInt() else WindowManager.LayoutParams.MATCH_PARENT,
            if (islandConfig.enabled) ((islandConfig.topMarginDp + 44f) * density).toInt() else 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            initialFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            applyCutoutMode(this)
        }

        try {
            wm.addView(view, params)
            islandView = view
            islandParams = params
        } catch (_: Exception) {
            islandView = null
            islandParams = null
        }
    }

    private fun updateIslandWindowParams(winMode: DynamicIslandOverlayView.WindowMode) {
        val wm = windowManager ?: return
        val view = islandView ?: return
        val params = islandParams ?: return
        val density = resources.displayMetrics.density
        val topExtraPx = (islandConfig.topMarginDp * density).toInt()

        when (winMode) {
            DynamicIslandOverlayView.WindowMode.DISABLED -> {
                params.width = WindowManager.LayoutParams.MATCH_PARENT
                params.height = 1
                params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            }

            DynamicIslandOverlayView.WindowMode.IDLE_HOLE -> {
                // Tiny invisible tap zone right over the front camera punch-hole
                params.width = (56f * density).toInt()
                params.height = topExtraPx + (44f * density).toInt()
                params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            }

            DynamicIslandOverlayView.WindowMode.COMPACT -> {
                params.width = (324f * density).toInt()
                params.height = topExtraPx + (84f * density).toInt()
                params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            }

            DynamicIslandOverlayView.WindowMode.EXPANDED -> {
                params.width = WindowManager.LayoutParams.MATCH_PARENT
                params.height = topExtraPx + (186f * density).toInt()
                params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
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

    private fun updateBezelGravity() {
        val wm = windowManager ?: return
        val view = bezelView ?: return
        val params = bezelParams ?: return

        params.gravity = if (bezelConfig.isRightEdge) {
            Gravity.END or Gravity.TOP
        } else {
            Gravity.START or Gravity.TOP
        }
        try {
            wm.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun detachOverlays() {
        val wm = windowManager ?: return
        bezelView?.let {
            try { wm.removeViewImmediate(it) } catch (_: Exception) {}
        }
        islandView?.let {
            try { wm.removeViewImmediate(it) } catch (_: Exception) {}
        }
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
