package com.bezelpress.app

import android.content.Context
import android.content.SharedPreferences

data class BezelConfig(
    val enabled: Boolean = true,
    val isRightEdge: Boolean = true,
    val isSplitButtons: Boolean = true,
    val upYPercent: Float = 28f,
    val downYPercent: Float = 38f,
    val buttonLengthDp: Float = 54f,
    val depthDp: Float = 11f,
    val spreadDp: Float = 26f,
    val hapticEnabled: Boolean = false
)

data class IslandConfig(
    val enabled: Boolean = true,
    val topMarginDp: Float = 8f,
    val offsetXDp: Float = 0f,
    val pillWidthDp: Float = 168f,
    val pillHeightDp: Float = 34f,
    val motionFeel: Int = 1, // 0 = Silky, 1 = Balanced, 2 = Snappy
    val showMedia: Boolean = true,
    val showNotifications: Boolean = true,
    val showCharging: Boolean = true
)

object BezelPrefs {
    private const val PREFS_NAME = "bezel_press_prefs"

    // App Theme: 0 = AMOLED Dark, 1 = Light White+Blue, 2 = Follow System
    const val THEME_AMOLED = 0
    const val THEME_LIGHT = 1
    const val THEME_SYSTEM = 2
    private const val KEY_THEME_MODE = "theme_mode"

    // Bezel Press keys
    private const val KEY_BEZEL_ENABLED = "bezel_enabled"
    private const val KEY_RIGHT_EDGE = "is_right_edge"
    private const val KEY_SPLIT_BUTTONS = "is_split_buttons"
    private const val KEY_UP_Y_PERCENT = "up_y_percent"
    private const val KEY_DOWN_Y_PERCENT = "down_y_percent"
    private const val KEY_LEGACY_Y_PERCENT = "y_percent"
    private const val KEY_BUTTON_LENGTH = "button_length_dp"
    private const val KEY_DEPTH = "depth_dp"
    private const val KEY_SPREAD = "spread_dp"
    private const val KEY_HAPTIC = "haptic_enabled"

    // Dynamic Island keys
    private const val KEY_ISLAND_ENABLED = "island_enabled"
    private const val KEY_ISLAND_TOP_Y = "island_top_y_dp"
    private const val KEY_ISLAND_OFFSET_X = "island_offset_x_dp"
    private const val KEY_ISLAND_WIDTH = "island_pill_width_dp"
    private const val KEY_ISLAND_HEIGHT = "island_pill_height_dp"
    private const val KEY_ISLAND_MOTION = "island_motion_feel"
    private const val KEY_ISLAND_MEDIA = "island_show_media"
    private const val KEY_ISLAND_NOTIF = "island_show_notif"
    private const val KEY_ISLAND_CHARGE = "island_show_charge"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadThemeMode(context: Context): Int =
        prefs(context).getInt(KEY_THEME_MODE, THEME_AMOLED)

    fun saveThemeMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_THEME_MODE, mode).apply()
    }

    fun load(context: Context): BezelConfig {
        val p = prefs(context)
        val hasLegacy = p.contains(KEY_LEGACY_Y_PERCENT) && !p.contains(KEY_UP_Y_PERCENT)
        val legacyY = p.getFloat(KEY_LEGACY_Y_PERCENT, 32f)

        val defaultUp = if (hasLegacy) (legacyY - 5f).coerceIn(5f, 90f) else 28f
        val defaultDown = if (hasLegacy) (legacyY + 5f).coerceIn(5f, 90f) else 38f

        return BezelConfig(
            enabled = p.getBoolean(KEY_BEZEL_ENABLED, true),
            isRightEdge = p.getBoolean(KEY_RIGHT_EDGE, true),
            isSplitButtons = p.getBoolean(KEY_SPLIT_BUTTONS, true),
            upYPercent = p.getFloat(KEY_UP_Y_PERCENT, defaultUp).coerceIn(5f, 90f),
            downYPercent = p.getFloat(KEY_DOWN_Y_PERCENT, defaultDown).coerceIn(5f, 90f),
            buttonLengthDp = p.getFloat(KEY_BUTTON_LENGTH, 54f).coerceIn(24f, 140f),
            depthDp = p.getFloat(KEY_DEPTH, 11f).coerceIn(4f, 24f),
            spreadDp = p.getFloat(KEY_SPREAD, 26f).coerceIn(10f, 60f),
            hapticEnabled = p.getBoolean(KEY_HAPTIC, false)
        )
    }

    fun save(context: Context, config: BezelConfig) {
        prefs(context).edit()
            .putBoolean(KEY_BEZEL_ENABLED, config.enabled)
            .putBoolean(KEY_RIGHT_EDGE, config.isRightEdge)
            .putBoolean(KEY_SPLIT_BUTTONS, config.isSplitButtons)
            .putFloat(KEY_UP_Y_PERCENT, config.upYPercent.coerceIn(5f, 90f))
            .putFloat(KEY_DOWN_Y_PERCENT, config.downYPercent.coerceIn(5f, 90f))
            .putFloat(KEY_BUTTON_LENGTH, config.buttonLengthDp.coerceIn(24f, 140f))
            .putFloat(KEY_DEPTH, config.depthDp.coerceIn(4f, 24f))
            .putFloat(KEY_SPREAD, config.spreadDp.coerceIn(10f, 60f))
            .putBoolean(KEY_HAPTIC, config.hapticEnabled)
            .apply()
    }

    fun reset(context: Context): BezelConfig {
        val currentEnabled = load(context).enabled
        val defaults = BezelConfig(enabled = currentEnabled)
        save(context, defaults)
        return defaults
    }

    fun loadIsland(context: Context): IslandConfig {
        val p = prefs(context)
        return IslandConfig(
            enabled = p.getBoolean(KEY_ISLAND_ENABLED, true),
            topMarginDp = p.getFloat(KEY_ISLAND_TOP_Y, 8f).coerceIn(0f, 36f),
            offsetXDp = p.getFloat(KEY_ISLAND_OFFSET_X, 0f).coerceIn(-24f, 24f),
            pillWidthDp = p.getFloat(KEY_ISLAND_WIDTH, 168f).coerceIn(120f, 240f),
            pillHeightDp = p.getFloat(KEY_ISLAND_HEIGHT, 34f).coerceIn(26f, 44f),
            motionFeel = p.getInt(KEY_ISLAND_MOTION, 1).coerceIn(0, 2),
            showMedia = p.getBoolean(KEY_ISLAND_MEDIA, true),
            showNotifications = p.getBoolean(KEY_ISLAND_NOTIF, true),
            showCharging = p.getBoolean(KEY_ISLAND_CHARGE, true)
        )
    }

    fun saveIsland(context: Context, config: IslandConfig) {
        prefs(context).edit()
            .putBoolean(KEY_ISLAND_ENABLED, config.enabled)
            .putFloat(KEY_ISLAND_TOP_Y, config.topMarginDp.coerceIn(0f, 36f))
            .putFloat(KEY_ISLAND_OFFSET_X, config.offsetXDp.coerceIn(-24f, 24f))
            .putFloat(KEY_ISLAND_WIDTH, config.pillWidthDp.coerceIn(120f, 240f))
            .putFloat(KEY_ISLAND_HEIGHT, config.pillHeightDp.coerceIn(26f, 44f))
            .putInt(KEY_ISLAND_MOTION, config.motionFeel.coerceIn(0, 2))
            .putBoolean(KEY_ISLAND_MEDIA, config.showMedia)
            .putBoolean(KEY_ISLAND_NOTIF, config.showNotifications)
            .putBoolean(KEY_ISLAND_CHARGE, config.showCharging)
            .apply()
    }

    fun resetIsland(context: Context): IslandConfig {
        val currentEnabled = loadIsland(context).enabled
        val defaults = IslandConfig(enabled = currentEnabled)
        saveIsland(context, defaults)
        return defaults
    }
}
