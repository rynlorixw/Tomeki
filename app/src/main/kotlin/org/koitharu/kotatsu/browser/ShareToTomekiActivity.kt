package org.koitharu.kotatsu.browser

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import org.koitharu.kotatsu.R

/** Only pass plain editable text to the private browser activity. Never forward grants, URIs or flags. */
class ShareToTomekiActivity : Activity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val text = runCatching {
			if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
				intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let(::sharedDraft)
			} else null
		}.getOrNull()
		if (text == null) {
			Toast.makeText(this, R.string.tmk_invalid_share, Toast.LENGTH_SHORT).show()
		} else {
			startActivity(Intent(this, BrowserActivity::class.java)
				.putExtra(BrowserActivity.SMART, true)
				.putExtra(BrowserActivity.PREFILL, text))
		}
		finish()
	}
}

internal fun sharedDraft(value: String): String? {
	val text = value.trim()
	if (text.length !in 1..8192 || text.any { it == '\u0000' || it in '\u202a'..'\u202e' }) return null
	// Browsers often share a document title followed by a URL.
	val urls = text.split(Regex("\\s+")).filter { it.startsWith("https://", true) || it.startsWith("http://", true) }
	if (urls.size == 1) return urls.single()
	return text.replace(Regex("\\s+"), " ")
}
