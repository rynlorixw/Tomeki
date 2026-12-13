package org.koitharu.kotatsu.core.ui.list.decor

import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel

/**
 * Applies Material 3 Expressive connected group corner radii (24dp outer, 4dp inner seams)
 * and 2dp vertical gaps between adjacent [MaterialCardView] items of the same adapter viewType.
 * Skips grid layouts (e.g. chapter grid view) so grid cards retain their uniform shape.
 */
class ConnectedCardItemDecoration(
	private val outerRadiusDp: Float = 24f,
	private val innerRadiusDp: Float = 4f,
	private val seamHalfGapDp: Float = 1f,
	private val groupGapDp: Float = 4f,
) : RecyclerView.ItemDecoration() {

	override fun getItemOffsets(
		outRect: Rect,
		view: View,
		parent: RecyclerView,
		state: RecyclerView.State,
	) {
		if (parent.layoutManager is GridLayoutManager) return
		if (view !is MaterialCardView) return
		val adapter = parent.adapter ?: return
		val pos = parent.getChildAdapterPosition(view)
		if (pos == RecyclerView.NO_POSITION) return

		val density = view.resources.displayMetrics.density
		val outerPx = outerRadiusDp * density
		val innerPx = innerRadiusDp * density
		val seamPx = (seamHalfGapDp * density).toInt().coerceAtLeast(1)
		val groupPx = (groupGapDp * density).toInt()

		val viewType = adapter.getItemViewType(pos)
		val hasPrev = pos > 0 && adapter.getItemViewType(pos - 1) == viewType
		val hasNext = pos < adapter.itemCount - 1 && adapter.getItemViewType(pos + 1) == viewType

		val topRadius = if (hasPrev) innerPx else outerPx
		val bottomRadius = if (hasNext) innerPx else outerPx

		view.shapeAppearanceModel = ShapeAppearanceModel.builder()
			.setTopLeftCorner(CornerFamily.ROUNDED, topRadius)
			.setTopRightCorner(CornerFamily.ROUNDED, topRadius)
			.setBottomLeftCorner(CornerFamily.ROUNDED, bottomRadius)
			.setBottomRightCorner(CornerFamily.ROUNDED, bottomRadius)
			.build()

		outRect.top = if (hasPrev) seamPx else groupPx
		outRect.bottom = if (hasNext) seamPx else groupPx
	}
}
