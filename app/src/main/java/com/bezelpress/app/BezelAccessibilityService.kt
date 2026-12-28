package com.bezelpress.app

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

class BezelAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var instanceRef: WeakReference<BezelAccessibilityService>? = null

        val instance: BezelAccessibilityService?
            get() = instanceRef?.get()

        fun isRunning(): Boolean = instance != null
    }

    private var windowManager: WindowManager? = null
    private var overlayView: BezelOverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var config: BezelConfig = BezelConfig()

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val updated = BezelPrefs.load(this)
        val edgeChanged = updated.isRightEdge != config.isRightEdge
        config = updated
        overlayView?.updateConfig(config)
        if (edgeChanged) {
            updateOverlayGravity()
        }
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                overlayView?.releaseAllImmediately()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        config = BezelPrefs.load(this)

        BezelPrefs.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))

        attachOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused — we do not inspect screen content.
    }

    override fun onInterrupt() {
        overlayView?.releaseAllImmediately()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val isPortrait = newConfig.orientation == Configuration.ORIENTATION_PORTRAIT
        overlayView?.setPortrait(isPortrait)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) {
                            overlayView?.setUpPressed(true)
                            triggerHapticIfEnabled()
                        }
                    }
                    KeyEvent.ACTION_UP -> {
                        overlayView?.setUpPressed(false)
                    }
                }
            }

            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) {
                            overlayView?.setDownPressed(true)
                            triggerHapticIfEnabled()
                        }
                    }
                    KeyEvent.ACTION_UP -> {
                        overlayView?.setDownPressed(false)
                    }
                }
            }
        }
        // Always return false so Android handles normal volume adjustment undisturbed.
        return false
    }

    fun setPreviewMode(enabled: Boolean) {
        overlayView?.setPreviewMode(enabled)
    }

    fun pulseUp() {
        overlayView?.pulseUp()
        triggerHapticIfEnabled()
    }

    fun pulseDown() {
        overlayView?.pulseDown()
        triggerHapticIfEnabled()
    }

    private fun attachOverlay() {
        if (overlayView != null) return

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val view = BezelOverlayView(this).apply {
            updateConfig(config)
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
            gravity = if (config.isRightEdge) {
                Gravity.END or Gravity.TOP
            } else {
                Gravity.START or Gravity.TOP
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            wm.addView(view, params)
            overlayView = view
            layoutParams = params
        } catch (_: Exception) {
            overlayView = null
            layoutParams = null
        }
    }

    private fun updateOverlayGravity() {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return

        params.gravity = if (config.isRightEdge) {
            Gravity.END or Gravity.TOP
        } else {
            Gravity.START or Gravity.TOP
        }
        try {
            wm.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun detachOverlay() {
        val wm = windowManager
        val view = overlayView
        if (wm != null && view != null) {
            try {
                wm.removeViewImmediate(view)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        layoutParams = null
    }

    private fun triggerHapticIfEnabled() {
        if (!config.hapticEnabled) return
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
        try {
            BezelPrefs.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        } catch (_: Exception) {
        }
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: Exception) {
        }
        detachOverlay()
    }
}
