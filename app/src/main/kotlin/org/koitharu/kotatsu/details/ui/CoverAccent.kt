package org.koitharu.kotatsu.details.ui

import android.graphics.Bitmap
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** Sample a small grid from the image Coil already decoded. Never cache the cover in theme state. */
internal fun coverAccent(bitmap: Bitmap, surface: Color, fallback: Color): Color {
	if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) return fallback
	val weights = FloatArray(24)
	val hsl = FloatArray(3)
	for (y in 0..11) for (x in 0..11) {
		val pixel = bitmap.getPixel((2 * x + 1) * bitmap.width / 24, (2 * y + 1) * bitmap.height / 24)
		if (android.graphics.Color.alpha(pixel) < 192) continue
		ColorUtils.colorToHSL(pixel, hsl)
		if (hsl[1] >= .25f && hsl[2] in .12f.. .9f) weights[(hsl[0] / 15).toInt() % 24] += hsl[1]
	}
	val bucket = weights.indices.maxBy { weights[it] }
	if (weights[bucket] < 3f) return fallback
	val bg = surface.copy(alpha = 1f).toArgb()
	val dark = ColorUtils.calculateLuminance(bg) < .4
	for (step in 0..10) {
		val lightness = if (dark) .65f + .03f * step else .43f - .03f * step
		val tint = ColorUtils.HSLToColor(floatArrayOf(bucket * 15f + 7.5f, .62f, lightness))
		if (ColorUtils.calculateContrast(tint, bg) >= 5.5) return Color(tint)
	}
	return fallback
}
