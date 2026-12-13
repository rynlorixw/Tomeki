package org.koitharu.kotatsu.main.ui.nav

import android.content.Context
import android.util.TypedValue
import androidx.appcompat.R as appcompatR
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.R as materialR

/**
 * Builds a Material3 [ColorScheme] by resolving the host theme's colour attributes
 * (?attr/colorPrimary etc). Reading them from the host Context's theme means the user's chosen
 * colour scheme - Monet, Expressive, AMOLED, any of the named ones - carries into the Compose
 * subtree without falling back to default purple-tinted Material baseline tokens.
 */
fun composeColorSchemeFromTheme(context: Context, isDark: Boolean): ColorScheme {
	fun c(attr: Int, fallback: Color): Color {
		val tv = TypedValue()
		val resolved = context.theme.resolveAttribute(attr, tv, true)
		if (!resolved) return fallback
		val argb = if (tv.resourceId != 0) {
			ResourcesCompat.getColor(context.resources, tv.resourceId, context.theme)
		} else {
			tv.data
		}
		return Color(argb)
	}

	val base = if (isDark) darkColorScheme() else lightColorScheme()
	val primary = c(appcompatR.attr.colorPrimary, base.primary)
	val surface = c(materialR.attr.colorSurface, base.surface)
	val onSurface = c(materialR.attr.colorOnSurface, base.onSurface)
	return base.copy(
		primary = primary,
		onPrimary = c(materialR.attr.colorOnPrimary, base.onPrimary),
		primaryContainer = c(materialR.attr.colorPrimaryContainer, base.primaryContainer),
		onPrimaryContainer = c(materialR.attr.colorOnPrimaryContainer, base.onPrimaryContainer),
		inversePrimary = c(materialR.attr.colorPrimaryInverse, base.inversePrimary),
		secondary = c(materialR.attr.colorSecondary, base.secondary),
		onSecondary = c(materialR.attr.colorOnSecondary, base.onSecondary),
		secondaryContainer = c(materialR.attr.colorSecondaryContainer, base.secondaryContainer),
		onSecondaryContainer = c(materialR.attr.colorOnSecondaryContainer, base.onSecondaryContainer),
		tertiary = c(materialR.attr.colorTertiary, base.tertiary),
		onTertiary = c(materialR.attr.colorOnTertiary, base.onTertiary),
		tertiaryContainer = c(materialR.attr.colorTertiaryContainer, base.tertiaryContainer),
		onTertiaryContainer = c(materialR.attr.colorOnTertiaryContainer, base.onTertiaryContainer),
		background = c(android.R.attr.colorBackground, surface),
		onBackground = onSurface,
		surface = surface,
		onSurface = onSurface,
		surfaceVariant = c(materialR.attr.colorSurfaceVariant, base.surfaceVariant),
		onSurfaceVariant = c(materialR.attr.colorOnSurfaceVariant, base.onSurfaceVariant),
		surfaceTint = primary,
		inverseSurface = c(materialR.attr.colorSurfaceInverse, base.inverseSurface),
		inverseOnSurface = c(materialR.attr.colorOnSurfaceInverse, base.inverseOnSurface),
		error = c(appcompatR.attr.colorError, base.error),
		onError = c(materialR.attr.colorOnError, base.onError),
		errorContainer = c(materialR.attr.colorErrorContainer, base.errorContainer),
		onErrorContainer = c(materialR.attr.colorOnErrorContainer, base.onErrorContainer),
		outline = c(materialR.attr.colorOutline, base.outline),
		outlineVariant = c(materialR.attr.colorOutlineVariant, base.outlineVariant),
		surfaceBright = c(materialR.attr.colorSurfaceBright, base.surfaceBright),
		surfaceDim = c(materialR.attr.colorSurfaceDim, base.surfaceDim),
		surfaceContainer = c(materialR.attr.colorSurfaceContainer, base.surfaceContainer),
		surfaceContainerHigh = c(materialR.attr.colorSurfaceContainerHigh, base.surfaceContainerHigh),
		surfaceContainerHighest = c(materialR.attr.colorSurfaceContainerHighest, base.surfaceContainerHighest),
		surfaceContainerLow = c(materialR.attr.colorSurfaceContainerLow, base.surfaceContainerLow),
		surfaceContainerLowest = c(materialR.attr.colorSurfaceContainerLowest, base.surfaceContainerLowest),
	)
}
