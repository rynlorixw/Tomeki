package org.koitharu.kotatsu.search.ui.suggestion.adapter

import android.graphics.Typeface
import android.widget.TextView
import com.hannesdorfmann.adapterdelegates4.dsl.adapterDelegate
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.search.ui.suggestion.model.SearchSuggestionItem

fun searchSuggestionTextAD(listener: org.koitharu.kotatsu.search.ui.suggestion.SearchSuggestionListener) = adapterDelegate<SearchSuggestionItem.Text, SearchSuggestionItem>(
	R.layout.item_search_suggestion_text,
) {

	bind {
		val tv = itemView as TextView
		tv.setOnClickListener(if (item.canExpand) android.view.View.OnClickListener { listener.showMore() } else null)
		tv.isClickable = item.canExpand
		tv.isFocusable = item.canExpand
		tv.accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
		val isError = item.error != null
		tv.setCompoundDrawablesRelativeWithIntrinsicBounds(
			if (isError) R.drawable.ic_error_small else 0,
			0,
			0,
			0,
		)
		when {
			item.titleText != null -> {
				tv.setTypeface(tv.typeface, Typeface.BOLD)
				tv.text = item.titleText
			}

			item.textResId != 0 -> {
				tv.setTypeface(null, Typeface.NORMAL)
				tv.setText(item.textResId)
			}

			else -> {
				tv.setTypeface(null, Typeface.NORMAL)
				tv.text = item.error?.getDisplayMessage(tv.resources)
			}
		}
	}
}
