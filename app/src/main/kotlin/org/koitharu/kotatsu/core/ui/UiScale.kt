package org.koitharu.kotatsu.core.ui

import android.content.Context
import android.content.res.Configuration
import kotlin.math.abs
import kotlin.math.roundToInt
import org.koitharu.kotatsu.core.prefs.AppSettings

/**
 * Smallest width, in dp, that the layouts are designed against — the reference device. Deliberately
 * a couple of dp below its real width so rounding can never scale the reference device itself.
 */
private const val REFERENCE_WIDTH_DP = 424

/** A little below the system's smallest "Display size" step; further makes text uncomfortable. */
private const val MIN_AUTO_SCALE = 0.80f

internal const val UI_SCALE_MIN_PERCENT = 75
internal const val UI_SCALE_MAX_PERCENT = 125

/**
 * The automatic baseline scale for a screen [smallestScreenWidthDp] dp wide: 1f on the reference
 * device and on anything wider, and progressively smaller on narrower phones so they get the same
 * usable canvas the UI was designed for. Without it, rows and top bars that just fit on the
 * reference device overflow on a common 360dp phone.
 */
internal fun autoUiScale(smallestScreenWidthDp: Int): Float {
	if (smallestScreenWidthDp <= 0) return 1f // unknown configuration - don't guess
	return (smallestScreenWidthDp / REFERENCE_WIDTH_DP.toFloat()).coerceIn(MIN_AUTO_SCALE, 1f)
}

/**
 * Applies both the automatic narrow-screen baseline scale and the user's linear percentage
 * Display size preference ([AppSettings.uiScalePercent]) by overriding [Configuration.densityDpi].
 */
internal fun applyUiScale(base: Context, settings: AppSettings): Context {
	val userPercent = settings.uiScalePercent.coerceIn(UI_SCALE_MIN_PERCENT, UI_SCALE_MAX_PERCENT)
	val baseConfig = base.resources.configuration
	val autoScale = autoUiScale(baseConfig.smallestScreenWidthDp)
	val combinedScale = autoScale * (userPercent / 100f)
	if (abs(combinedScale - 1f) < 0.005f) return base
	val baseDpi = baseConfig.densityDpi
	if (baseDpi == Configuration.DENSITY_DPI_UNDEFINED || baseDpi <= 0) return base
	val scaledDpi = (baseDpi * combinedScale).roundToInt().coerceAtLeast(120)
	if (scaledDpi == baseDpi) return base
	val overrideConfig = Configuration(baseConfig).apply {
		densityDpi = scaledDpi
	}
	return base.createConfigurationContext(overrideConfig)
}
