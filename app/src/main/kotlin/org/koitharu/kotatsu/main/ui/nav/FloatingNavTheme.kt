package org.koitharu.kotatsu.main.ui.nav

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.koitharu.kotatsu.settings.compose.GoogleSans
import org.koitharu.kotatsu.settings.compose.KurohaTheme

/**
 * Only the styles the floating bar actually draws with are overridden; the rest fall back to the
 * Material defaults so this stays a nav-bar concern rather than an app-wide typography change.
 */
private fun navTypography(family: FontFamily): Typography {
	val noPadding = PlatformTextStyle(includeFontPadding = false)
	val base = Typography()
	return base.copy(
		labelLarge = base.labelLarge.copy(
			fontFamily = family,
			fontWeight = FontWeight.Medium,
			fontSize = 14.sp,
			lineHeight = 20.sp,
			letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		labelMedium = base.labelMedium.copy(
			fontFamily = family,
			fontWeight = FontWeight.Medium,
			fontSize = 12.sp,
			lineHeight = 16.sp,
			letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
		labelSmall = base.labelSmall.copy(
			fontFamily = family,
			fontWeight = FontWeight.Medium,
			fontSize = 11.sp,
			lineHeight = 16.sp,
			letterSpacing = 0.sp,
			platformStyle = noPadding,
		),
	)
}

private val FloatingNavTypography = navTypography(GoogleSans)

/**
 * MaterialTheme wrapper for Compose subtrees hosted inside the existing View hierarchy, so they
 * inherit the colours of whichever theme the user picked.
 */
@Composable
fun FloatingNavTheme(content: @Composable () -> Unit) {
	KurohaTheme {
		MaterialTheme(typography = FloatingNavTypography, content = content)
	}
}
