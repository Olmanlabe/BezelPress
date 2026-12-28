package com.bezelpress.app

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * Lightweight, zero-dependency dominant palette extractor for album art ambient glow.
 * Downsamples to 12x12 and picks two harmonious vibrant colors in <0.5ms.
 */
object AlbumColorExtractor {

    fun extractColors(bitmap: Bitmap?, fallback: Int = Color.parseColor("#3B82F6")): Pair<Int, Int> {
        if (bitmap == null || bitmap.isRecycled) {
            return fallback to shiftHue(fallback, 38f)
        }
        return try {
            val scaled = Bitmap.createScaledBitmap(bitmap, 12, 12, true)
            val hsv = FloatArray(3)
            var bestPrimary = fallback
            var bestPrimaryScore = -1f
            var bestSecondary = shiftHue(fallback, 42f)
            var bestSecondaryScore = -1f
            var primaryHue = 215f

            for (y in 0 until scaled.height) {
                for (x in 0 until scaled.width) {
                    val px = scaled.getPixel(x, y)
                    if (Color.alpha(px) < 180) continue
                    Color.colorToHSV(px, hsv)
                    val sat = hsv[1]
                    val value = hsv[2]
                    // Prefer rich, vibrant mid-to-bright colors that glow nicely on OLED black
                    if (value < 0.18f || value > 0.97f && sat < 0.1f) continue
                    val score = sat * 1.4f + value * 0.6f
                    if (score > bestPrimaryScore) {
                        bestPrimaryScore = score
                        bestPrimary = boostForGlow(hsv)
                        primaryHue = hsv[0]
                    }
                }
            }

            // Second pass: find a secondary color with distinct hue for dual-tone aurora shimmer
            for (y in 0 until scaled.height) {
                for (x in 0 until scaled.width) {
                    val px = scaled.getPixel(x, y)
                    if (Color.alpha(px) < 180) continue
                    Color.colorToHSV(px, hsv)
                    val sat = hsv[1]
                    val value = hsv[2]
                    if (value < 0.18f) continue
                    val hueDiff = minHueDistance(hsv[0], primaryHue)
                    if (hueDiff < 28f) continue
                    val score = sat * 1.3f + value * 0.5f + (hueDiff / 180f) * 0.4f
                    if (score > bestSecondaryScore) {
                        bestSecondaryScore = score
                        bestSecondary = boostForGlow(hsv)
                    }
                }
            }

            if (scaled != bitmap) scaled.recycle()
            if (bestPrimaryScore < 0f) {
                fallback to shiftHue(fallback, 38f)
            } else {
                bestPrimary to bestSecondary
            }
        } catch (_: Exception) {
            fallback to shiftHue(fallback, 38f)
        }
    }

    private fun boostForGlow(hsv: FloatArray): Int {
        val boosted = floatArrayOf(
            hsv[0],
            hsv[1].coerceIn(0.45f, 0.92f),
            hsv[2].coerceIn(0.55f, 0.95f)
        )
        return Color.HSVToColor(boosted)
    }

    private fun shiftHue(color: Int, delta: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + delta) % 360f
        hsv[1] = hsv[1].coerceIn(0.45f, 0.9f)
        hsv[2] = hsv[2].coerceIn(0.55f, 0.95f)
        return Color.HSVToColor(hsv)
    }

    private fun minHueDistance(h1: Float, h2: Float): Float {
        val diff = abs(h1 - h2)
        return if (diff > 180f) 360f - diff else diff
    }
}
