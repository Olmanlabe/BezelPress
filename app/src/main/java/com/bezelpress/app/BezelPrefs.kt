package com.bezelpress.app

import android.content.Context
import android.content.SharedPreferences

data class BezelConfig(
    val isRightEdge: Boolean = true,
    val isSplitButtons: Boolean = true,
    val yPercent: Float = 32f,
    val buttonLengthDp: Float = 54f,
    val buttonGapDp: Float = 6f,
    val depthDp: Float = 11f,
    val spreadDp: Float = 26f,
    val hapticEnabled: Boolean = false
)

object BezelPrefs {
    private const val PREFS_NAME = "bezel_press_prefs"

    private const val KEY_RIGHT_EDGE = "is_right_edge"
    private const val KEY_SPLIT_BUTTONS = "is_split_buttons"
    private const val KEY_Y_PERCENT = "y_percent"
    private const val KEY_BUTTON_LENGTH = "button_length_dp"
    private const val KEY_BUTTON_GAP = "button_gap_dp"
    private const val KEY_DEPTH = "depth_dp"
    private const val KEY_SPREAD = "spread_dp"
    private const val KEY_HAPTIC = "haptic_enabled"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): BezelConfig {
        val p = prefs(context)
        return BezelConfig(
            isRightEdge = p.getBoolean(KEY_RIGHT_EDGE, true),
            isSplitButtons = p.getBoolean(KEY_SPLIT_BUTTONS, true),
            yPercent = p.getFloat(KEY_Y_PERCENT, 32f).coerceIn(5f, 90f),
            buttonLengthDp = p.getFloat(KEY_BUTTON_LENGTH, 54f).coerceIn(24f, 140f),
            buttonGapDp = p.getFloat(KEY_BUTTON_GAP, 6f).coerceIn(0f, 32f),
            depthDp = p.getFloat(KEY_DEPTH, 11f).coerceIn(4f, 24f),
            spreadDp = p.getFloat(KEY_SPREAD, 26f).coerceIn(10f, 60f),
            hapticEnabled = p.getBoolean(KEY_HAPTIC, false)
        )
    }

    fun save(context: Context, config: BezelConfig) {
        prefs(context).edit()
            .putBoolean(KEY_RIGHT_EDGE, config.isRightEdge)
            .putBoolean(KEY_SPLIT_BUTTONS, config.isSplitButtons)
            .putFloat(KEY_Y_PERCENT, config.yPercent.coerceIn(5f, 90f))
            .putFloat(KEY_BUTTON_LENGTH, config.buttonLengthDp.coerceIn(24f, 140f))
            .putFloat(KEY_BUTTON_GAP, config.buttonGapDp.coerceIn(0f, 32f))
            .putFloat(KEY_DEPTH, config.depthDp.coerceIn(4f, 24f))
            .putFloat(KEY_SPREAD, config.spreadDp.coerceIn(10f, 60f))
            .putBoolean(KEY_HAPTIC, config.hapticEnabled)
            .apply()
    }

    fun reset(context: Context): BezelConfig {
        val defaults = BezelConfig()
        save(context, defaults)
        return defaults
    }
}
