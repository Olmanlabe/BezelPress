package com.bezelpress.app

import android.content.Context
import android.content.SharedPreferences

data class BezelConfig(
    val enabled: Boolean = true,
    val landscapeEnabled: Boolean = true,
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
    val pillWidthDp: Float = 176f,
    val pillHeightDp: Float = 34f,
    val motionFeel: Int = 1, // 0 = Silky, 1 = Balanced, 2 = Snappy
    val idleHoleSizeDp: Float = 38f, // 20..72 dp adjustable invisible camera tap area
    val idleTapAction: Int = 0, // 0=None, 1=Flashlight, 2=Open Nuvra, 3=Screenshot, 4=Lock Screen, 5=Notifications
    // Media extras
    val showMedia: Boolean = true,
    val showLyrics: Boolean = true,
    val albumGlow: Boolean = true,
    // Alerts & System
    val showNotifications: Boolean = true,
    val showCharging: Boolean = true,
    // One UI 9.5 Live Notification Modules
    val showClock: Boolean = true,
    val showMaps: Boolean = true,
    val showVoiceRecorder: Boolean = true,
    val showFlashlight: Boolean = true,
    val showDnd: Boolean = true,
    val showCurrentMode: Boolean = true,
    val showHealth: Boolean = true,
    val showSports: Boolean = true,
    val showFinance: Boolean = true,
    val showNotes: Boolean = true,
    val showInterpreter: Boolean = true,
    val showBixby: Boolean = true,
    val showEmergency: Boolean = true,
    val showAudioBroadcast: Boolean = true
)

object BezelPrefs {
    private const val PREFS_NAME = "bezel_press_prefs"

    const val THEME_AMOLED = 0
    const val THEME_LIGHT = 1
    const val THEME_SYSTEM = 2
    private const val KEY_THEME_MODE = "theme_mode"

    const val IDLE_ACTION_NONE = 0
    const val IDLE_ACTION_FLASHLIGHT = 1
    const val IDLE_ACTION_OPEN_APP = 2
    const val IDLE_ACTION_SCREENSHOT = 3
    const val IDLE_ACTION_LOCK_SCREEN = 4
    const val IDLE_ACTION_NOTIFICATIONS = 5

    // Bezel Press keys
    private const val KEY_BEZEL_ENABLED = "bezel_enabled"
    private const val KEY_BEZEL_LANDSCAPE = "bezel_landscape_enabled"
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
    private const val KEY_ISLAND_HOLE_SIZE = "island_idle_hole_size_dp"
    private const val KEY_ISLAND_IDLE_ACTION = "island_idle_tap_action"
    private const val KEY_ISLAND_MEDIA = "island_show_media"
    private const val KEY_ISLAND_LYRICS = "island_show_lyrics"
    private const val KEY_ISLAND_GLOW = "island_album_glow"
    private const val KEY_ISLAND_NOTIF = "island_show_notif"
    private const val KEY_ISLAND_CHARGE = "island_show_charge"

    // One UI 9.5 Live modules
    private const val KEY_MOD_CLOCK = "island_mod_clock"
    private const val KEY_MOD_MAPS = "island_mod_maps"
    private const val KEY_MOD_RECORDER = "island_mod_recorder"
    private const val KEY_MOD_FLASHLIGHT = "island_mod_flashlight"
    private const val KEY_MOD_DND = "island_mod_dnd"
    private const val KEY_MOD_MODE = "island_mod_current_mode"
    private const val KEY_MOD_HEALTH = "island_mod_health"
    private const val KEY_MOD_SPORTS = "island_mod_sports"
    private const val KEY_MOD_FINANCE = "island_mod_finance"
    private const val KEY_MOD_NOTES = "island_mod_notes"
    private const val KEY_MOD_INTERPRETER = "island_mod_interpreter"
    private const val KEY_MOD_BIXBY = "island_mod_bixby"
    private const val KEY_MOD_EMERGENCY = "island_mod_emergency"
    private const val KEY_MOD_BROADCAST = "island_mod_broadcast"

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
            landscapeEnabled = p.getBoolean(KEY_BEZEL_LANDSCAPE, true),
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
            .putBoolean(KEY_BEZEL_LANDSCAPE, config.landscapeEnabled)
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
            pillWidthDp = p.getFloat(KEY_ISLAND_WIDTH, 176f).coerceIn(120f, 240f),
            pillHeightDp = p.getFloat(KEY_ISLAND_HEIGHT, 34f).coerceIn(26f, 44f),
            motionFeel = p.getInt(KEY_ISLAND_MOTION, 1).coerceIn(0, 2),
            idleHoleSizeDp = p.getFloat(KEY_ISLAND_HOLE_SIZE, 38f).coerceIn(20f, 72f),
            idleTapAction = p.getInt(KEY_ISLAND_IDLE_ACTION, IDLE_ACTION_NONE).coerceIn(0, 5),
            showMedia = p.getBoolean(KEY_ISLAND_MEDIA, true),
            showLyrics = p.getBoolean(KEY_ISLAND_LYRICS, true),
            albumGlow = p.getBoolean(KEY_ISLAND_GLOW, true),
            showNotifications = p.getBoolean(KEY_ISLAND_NOTIF, true),
            showCharging = p.getBoolean(KEY_ISLAND_CHARGE, true),
            showClock = p.getBoolean(KEY_MOD_CLOCK, true),
            showMaps = p.getBoolean(KEY_MOD_MAPS, true),
            showVoiceRecorder = p.getBoolean(KEY_MOD_RECORDER, true),
            showFlashlight = p.getBoolean(KEY_MOD_FLASHLIGHT, true),
            showDnd = p.getBoolean(KEY_MOD_DND, true),
            showCurrentMode = p.getBoolean(KEY_MOD_MODE, true),
            showHealth = p.getBoolean(KEY_MOD_HEALTH, true),
            showSports = p.getBoolean(KEY_MOD_SPORTS, true),
            showFinance = p.getBoolean(KEY_MOD_FINANCE, true),
            showNotes = p.getBoolean(KEY_MOD_NOTES, true),
            showInterpreter = p.getBoolean(KEY_MOD_INTERPRETER, true),
            showBixby = p.getBoolean(KEY_MOD_BIXBY, true),
            showEmergency = p.getBoolean(KEY_MOD_EMERGENCY, true),
            showAudioBroadcast = p.getBoolean(KEY_MOD_BROADCAST, true)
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
            .putFloat(KEY_ISLAND_HOLE_SIZE, config.idleHoleSizeDp.coerceIn(20f, 72f))
            .putInt(KEY_ISLAND_IDLE_ACTION, config.idleTapAction.coerceIn(0, 5))
            .putBoolean(KEY_ISLAND_MEDIA, config.showMedia)
            .putBoolean(KEY_ISLAND_LYRICS, config.showLyrics)
            .putBoolean(KEY_ISLAND_GLOW, config.albumGlow)
            .putBoolean(KEY_ISLAND_NOTIF, config.showNotifications)
            .putBoolean(KEY_ISLAND_CHARGE, config.showCharging)
            .putBoolean(KEY_MOD_CLOCK, config.showClock)
            .putBoolean(KEY_MOD_MAPS, config.showMaps)
            .putBoolean(KEY_MOD_RECORDER, config.showVoiceRecorder)
            .putBoolean(KEY_MOD_FLASHLIGHT, config.showFlashlight)
            .putBoolean(KEY_MOD_DND, config.showDnd)
            .putBoolean(KEY_MOD_MODE, config.showCurrentMode)
            .putBoolean(KEY_MOD_HEALTH, config.showHealth)
            .putBoolean(KEY_MOD_SPORTS, config.showSports)
            .putBoolean(KEY_MOD_FINANCE, config.showFinance)
            .putBoolean(KEY_MOD_NOTES, config.showNotes)
            .putBoolean(KEY_MOD_INTERPRETER, config.showInterpreter)
            .putBoolean(KEY_MOD_BIXBY, config.showBixby)
            .putBoolean(KEY_MOD_EMERGENCY, config.showEmergency)
            .putBoolean(KEY_MOD_BROADCAST, config.showAudioBroadcast)
            .apply()
    }

    fun resetIsland(context: Context): IslandConfig {
        val currentEnabled = loadIsland(context).enabled
        val defaults = IslandConfig(enabled = currentEnabled)
        saveIsland(context, defaults)
        return defaults
    }
}
