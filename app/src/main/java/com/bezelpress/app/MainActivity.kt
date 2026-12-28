package com.bezelpress.app

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment

class MainActivity : AppCompatActivity(), IslandEventBus.Listener {

    private lateinit var rootContainer: FrameLayout
    private lateinit var localBezelOverlay: BezelOverlayView
    private lateinit var localIslandOverlay: DynamicIslandOverlayView

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedThemeMode()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rootContainer = findViewById(R.id.rootContainer)
        setupLocalFallbackOverlays()

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragmentContainer, HomeFragment())
                .commit()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshLocalOverlaysVisibility()
        IslandEventBus.addListener(this)
    }

    override fun onPause() {
        super.onPause()
        IslandEventBus.removeListener(this)
        // Always release calibration previews when leaving the app
        BezelAccessibilityService.instance?.setBezelPreviewMode(false)
        BezelAccessibilityService.instance?.setIslandPreviewMode(false)
        localBezelOverlay.setPreviewMode(false)
        localIslandOverlay.setPreviewMode(false)
    }

    override fun onActivitiesChanged(
        activities: List<IslandActivity>,
        transientAlert: IslandActivity?
    ) {
        if (!BezelAccessibilityService.isRunning()) {
            localIslandOverlay.updateActivities(activities, transientAlert)
        }
    }

    private fun applySavedThemeMode() {
        val mode = when (BezelPrefs.loadThemeMode(this)) {
            BezelPrefs.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            BezelPrefs.THEME_SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            else -> AppCompatDelegate.MODE_NIGHT_YES
        }
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode)
        }
    }

    fun setThemeMode(themePref: Int) {
        BezelPrefs.saveThemeMode(this, themePref)
        applySavedThemeMode()
    }

    fun navigateTo(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.slide_in_right,
                R.anim.slide_out_left,
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
            .replace(R.id.fragmentContainer, fragment)
            .addToBackStack(null)
            .commit()
    }

    private fun setupLocalFallbackOverlays() {
        val density = resources.displayMetrics.density
        val bezelConfig = BezelPrefs.load(this)
        localBezelOverlay = BezelOverlayView(this).apply {
            isClickable = false
            isFocusable = false
            updateConfig(bezelConfig)
        }
        val bezelParams = FrameLayout.LayoutParams(
            (52f * density).toInt(),
            FrameLayout.LayoutParams.MATCH_PARENT,
            if (bezelConfig.isRightEdge) Gravity.END else Gravity.START
        )
        rootContainer.addView(localBezelOverlay, bezelParams)

        val islandConfig = BezelPrefs.loadIsland(this)
        localIslandOverlay = DynamicIslandOverlayView(this).apply {
            updateConfig(islandConfig)
        }
        val islandParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            (236f * density).toInt(),
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        rootContainer.addView(localIslandOverlay, islandParams)
    }

    fun refreshLocalOverlaysVisibility() {
        val active = BezelAccessibilityService.isRunning()
        if (active) {
            localBezelOverlay.visibility = View.GONE
            localBezelOverlay.setPreviewMode(false)
            localIslandOverlay.visibility = View.GONE
            localIslandOverlay.setPreviewMode(false)
        } else {
            localBezelOverlay.visibility = View.VISIBLE
            localIslandOverlay.visibility = View.VISIBLE
        }
    }

    // --- Bezel Press bridge ---
    fun onBezelConfigChanged(config: BezelConfig) {
        localBezelOverlay.updateConfig(config)
        val params = localBezelOverlay.layoutParams as FrameLayout.LayoutParams
        params.gravity = if (config.isRightEdge) Gravity.END else Gravity.START
        localBezelOverlay.layoutParams = params
    }

    fun setBezelPreview(enabled: Boolean) {
        val svc = BezelAccessibilityService.instance
        if (svc != null) {
            localBezelOverlay.setPreviewMode(false)
            svc.setBezelPreviewMode(enabled)
        } else {
            localBezelOverlay.setPreviewMode(enabled)
        }
    }

    fun pulseBezelUp() {
        val svc = BezelAccessibilityService.instance
        if (svc != null) svc.pulseUp() else localBezelOverlay.pulseUp()
    }

    fun pulseBezelDown() {
        val svc = BezelAccessibilityService.instance
        if (svc != null) svc.pulseDown() else localBezelOverlay.pulseDown()
    }

    // --- Dynamic Island bridge ---
    fun onIslandConfigChanged(config: IslandConfig) {
        localIslandOverlay.updateConfig(config)
    }

    fun setIslandPreview(enabled: Boolean) {
        val svc = BezelAccessibilityService.instance
        if (svc != null) {
            localIslandOverlay.setPreviewMode(false)
            svc.setIslandPreviewMode(enabled)
        } else {
            localIslandOverlay.setPreviewMode(enabled)
        }
    }

    fun triggerIslandDemoMusic() {
        val svc = BezelAccessibilityService.instance
        if (svc != null) {
            svc.triggerDemoMusic()
        } else {
            IslandEventBus.postTransient(
                IslandActivity.Media(
                    id = "demo_music",
                    title = "Midnight City",
                    artist = "M83 • Hurry Up, We're Dreaming",
                    art = null,
                    isPlaying = true,
                    durationMs = 243_000L,
                    positionMs = 42_000L,
                    glowPrimaryColor = Color.parseColor("#EC4899"),
                    glowSecondaryColor = Color.parseColor("#3B82F6"),
                    lyrics = listOf(LyricLine(0L, "Waiting in a car, waiting for a ride in the dark")),
                    accentColor = Color.parseColor("#EC4899")
                ),
                durationMs = 6500L
            )
        }
    }

    fun triggerIslandDemoNotif() {
        val svc = BezelAccessibilityService.instance
        if (svc != null) {
            svc.triggerDemoNotification()
        } else {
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
    }

    fun triggerIslandDemoCharge() {
        val svc = BezelAccessibilityService.instance
        if (svc != null) {
            svc.triggerDemoCharging()
        } else {
            IslandEventBus.postTransient(
                IslandActivity.Charging(batteryPct = 88, isFast = true),
                durationMs = 3600L
            )
        }
    }

    fun expandIslandNow() {
        val svc = BezelAccessibilityService.instance
        if (svc != null) {
            svc.expandIsland()
        } else {
            localIslandOverlay.expandNow()
        }
    }

    companion object {
        fun animateStaggeredEntrance(container: ViewGroup) {
            val interp = DecelerateInterpolator(1.6f)
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i)
                child.alpha = 0f
                child.translationY = 26f
                child.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(300L)
                    .setStartDelay(i * 40L)
                    .setInterpolator(interp)
                    .start()
            }
        }
    }
}
