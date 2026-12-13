package org.koitharu.kotatsu.favourites.ui.categories.edit

import android.os.Bundle
import android.view.View
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ext.consumeAllSystemBarsInsets
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getSerializableCompat
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.databinding.ActivityCategoryEditBinding
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.settings.compose.KurohaTheme

@AndroidEntryPoint
class FavouritesCategoryEditActivity :
	BaseActivity<ActivityCategoryEditBinding>(),
	View.OnClickListener {

	private val viewModel by viewModels<FavouritesCategoryEditViewModel>()

	private val name = mutableStateOf("")
	private val sortOrder = mutableStateOf(ListSortOrder.NEWEST)
	private val enabledSortChips = mutableStateOf<Set<String>>(emptySet())
	private val isTrackerEnabled = mutableStateOf(true)
	private val isShelfEnabled = mutableStateOf(true)
	private val error = mutableStateOf<String?>(null)
	private val bottomInset = mutableIntStateOf(0)

	private var isSeeded = false
	private var baseline = FormState()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		if (savedInstanceState == null) {
			val initialChips = viewModel.initialSortChips
			enabledSortChips.value = initialChips
			baseline = baseline.copy(enabledSortChips = initialChips)
		}
		setContentView(ActivityCategoryEditBinding.inflate(layoutInflater))
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = true)
		viewBinding.buttonDone.setOnClickListener(this)
		viewBinding.composeView.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)
		viewBinding.composeView.setContent {
			KurohaTheme {
				val density = LocalDensity.current
				val isLoading by viewModel.isLoading.collectAsState()
				val isTrackerSectionVisible by viewModel.isTrackerEnabled.collectAsState()

				FavouritesCategoryEditScreen(
					name = name.value,
					onNameChange = {
						name.value = it
						updateDoneButton()
					},
					enabledSortChips = enabledSortChips.value,
					onToggleSortChip = { chipName ->
						val next = enabledSortChips.value.toMutableSet()
						if (!next.add(chipName)) {
							next.remove(chipName)
						}
						enabledSortChips.value = next
						updateDoneButton()
					},
					isTrackerSectionVisible = isTrackerSectionVisible,
					isTrackerEnabled = isTrackerEnabled.value,
					onTrackerChange = {
						isTrackerEnabled.value = it
						updateDoneButton()
					},
					isShelfEnabled = isShelfEnabled.value,
					onShelfChange = {
						isShelfEnabled.value = it
						updateDoneButton()
					},
					error = error.value,
					enabled = !isLoading,
					bottomInset = with(density) { bottomInset.intValue.toDp() },
				)
			}
		}

		viewModel.onSaved.observeEvent(this) { finishAfterTransition() }
		viewModel.category.observe(this, ::onCategoryChanged)
		viewModel.isLoading.observe(this) { updateDoneButton() }
		viewModel.onError.observeEvent(this) { e ->
			error.value = e.getDisplayMessage(resources)
		}
	}

	override fun onApplyWindowInsets(
		v: View,
		insets: WindowInsetsCompat
	): WindowInsetsCompat {
		val barsInsets = insets.systemBarsInsets
		viewBinding.root.setPadding(barsInsets.left, barsInsets.top, barsInsets.right, 0)
		bottomInset.intValue = barsInsets.bottom
		return insets.consumeAllSystemBarsInsets()
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putString(KEY_NAME, name.value)
		outState.putSerializable(KEY_SORT_ORDER, sortOrder.value)
		outState.putBoolean(KEY_TRACKER, isTrackerEnabled.value)
		outState.putBoolean(KEY_SHELF, isShelfEnabled.value)
	}

	override fun onRestoreInstanceState(savedInstanceState: Bundle) {
		super.onRestoreInstanceState(savedInstanceState)
		name.value = savedInstanceState.getString(KEY_NAME).orEmpty()
		savedInstanceState.getSerializableCompat<ListSortOrder>(KEY_SORT_ORDER)?.let {
			sortOrder.value = it
		}
		isTrackerEnabled.value = savedInstanceState.getBoolean(KEY_TRACKER, true)
		isShelfEnabled.value = savedInstanceState.getBoolean(KEY_SHELF, true)
		isSeeded = true
		updateDoneButton()
	}

	override fun onClick(v: View) {
		when (v.id) {
			R.id.button_done -> viewModel.save(
				title = name.value.trim(),
				sortOrder = sortOrder.value,
				isTrackerEnabled = isTrackerEnabled.value,
				isVisibleOnShelf = isShelfEnabled.value,
				enabledSortChips = enabledSortChips.value,
			)
		}
	}

	private fun onCategoryChanged(category: FavouriteCategory?) {
		setTitle(if (category == null) R.string.create_category else R.string.edit_category)
		if (category == null) {
			return
		}
		baseline = FormState(
			name = category.title,
			sortOrder = category.order,
			isTrackerEnabled = category.isTrackingEnabled,
			isShelfEnabled = category.isVisibleInLibrary,
			enabledSortChips = viewModel.initialSortChips,
		)
		if (!isSeeded) {
			isSeeded = true
			name.value = baseline.name
			sortOrder.value = baseline.sortOrder
			isTrackerEnabled.value = baseline.isTrackerEnabled
			isShelfEnabled.value = baseline.isShelfEnabled
			enabledSortChips.value = baseline.enabledSortChips
		}
		updateDoneButton()
	}

	private fun currentFormState() = FormState(
		name = name.value.trim(),
		sortOrder = sortOrder.value,
		isTrackerEnabled = isTrackerEnabled.value,
		isShelfEnabled = isShelfEnabled.value,
		enabledSortChips = enabledSortChips.value,
	)

	private fun updateDoneButton() {
		viewBinding.buttonDone.isEnabled = name.value.isNotBlank() &&
			!viewModel.isLoading.value &&
			currentFormState() != baseline
	}

	private data class FormState(
		val name: String = "",
		val sortOrder: ListSortOrder = ListSortOrder.NEWEST,
		val isTrackerEnabled: Boolean = true,
		val isShelfEnabled: Boolean = true,
		val enabledSortChips: Set<String> = emptySet(),
	)

	companion object {

		const val NO_ID = -1L
		private const val KEY_SORT_ORDER = "sort"
		private const val KEY_NAME = "name"
		private const val KEY_TRACKER = "tracker"
		private const val KEY_SHELF = "shelf"
	}
}
