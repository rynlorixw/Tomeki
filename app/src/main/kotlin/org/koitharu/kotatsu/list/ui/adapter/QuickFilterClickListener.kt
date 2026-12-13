package org.koitharu.kotatsu.list.ui.adapter

import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder

interface QuickFilterClickListener {

	fun onFilterOptionClick(option: ListFilterOption)

	fun onSortChipClick() = Unit

	fun onSortOptionClick(order: ListSortOrder) = Unit
}
