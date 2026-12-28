package org.koitharu.kotatsu.details.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverAccentTest {
	@Test fun sampledAccentIsReadableAndMonochromeKeepsTheme() {
		val cover = Bitmap.createBitmap(16, 20, Bitmap.Config.ARGB_8888)
		try {
			for (surface in listOf(Color(0xff19151a), Color(0xfffff8f5))) {
				cover.eraseColor(android.graphics.Color.GRAY)
				assertEquals(Color.Magenta, coverAccent(cover, surface, Color.Magenta))
				for (hue in 0 until 360 step 15) {
					cover.eraseColor(ColorUtils.HSLToColor(floatArrayOf(hue.toFloat(), .9f, .55f)))
					val accent = coverAccent(cover, surface, Color.Magenta)
					assertTrue(ColorUtils.calculateContrast(accent.toArgb(), surface.toArgb()) >= 4.5)
				}
			}
		} finally {
			cover.recycle()
		}
	}
}
