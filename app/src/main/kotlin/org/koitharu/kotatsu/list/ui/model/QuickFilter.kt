package org.koitharu.kotatsu.list.ui.model

import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.ui.ListModelDiffCallback

data class QuickFilter(
	val items: List<ChipsView.ChipModel>,
	val sortChips: List<SortChipModel> = emptyList(),
) : ListModel {

	data class SortChipModel(
		val primary: ListSortOrder,
		val reverse: ListSortOrder? = null,
		val labelResId: Int,
		val primaryDir: String = "",
		val reverseDir: String = "",
		val isPrimarySelected: Boolean = false,
		val isReverseSelected: Boolean = false,
	) {
		val isSelected: Boolean
			get() = isPrimarySelected || isReverseSelected

		fun nextOrder(): ListSortOrder = when {
			!isSelected -> primary
			reverse == null -> primary
			isPrimarySelected -> reverse
			else -> primary
		}
	}

	override fun areItemsTheSame(other: ListModel): Boolean = other is QuickFilter

	override fun getChangePayload(previousState: ListModel) = ListModelDiffCallback.PAYLOAD_NESTED_LIST_CHANGED
}
