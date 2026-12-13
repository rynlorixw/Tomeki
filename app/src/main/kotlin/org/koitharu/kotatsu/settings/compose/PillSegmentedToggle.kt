package org.koitharu.kotatsu.settings.compose

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R

/**
 * Borderless Material 3 Expressive pill-style segmented toggle matching Kuroha's
 * pill navigation & filter toggles (no outlined borders).
 */
@Composable
fun <T> PillSegmentedToggle(
	options: List<Pair<T, String>>,
	selected: T,
	onSelect: (T) -> Unit,
	modifier: Modifier = Modifier,
) {
	val cs = MaterialTheme.colorScheme
	Surface(
		shape = CircleShape,
		color = cs.surfaceContainerHighest,
		modifier = modifier.fillMaxWidth(),
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(4.dp),
			horizontalArrangement = Arrangement.spacedBy(4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			options.forEach { (value, label) ->
				val isSelected = value == selected
				val containerColor by animateColorAsState(
					targetValue = if (isSelected) cs.primary else Color.Transparent,
					animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
					label = "pillToggleContainer",
				)
				val contentColor by animateColorAsState(
					targetValue = if (isSelected) cs.onPrimary else cs.onSurfaceVariant,
					animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
					label = "pillToggleContent",
				)
				Surface(
					onClick = { onSelect(value) },
					shape = CircleShape,
					color = containerColor,
					contentColor = contentColor,
					modifier = Modifier
						.weight(1f)
						.heightIn(min = 40.dp),
				) {
					Box(
						contentAlignment = Alignment.Center,
						modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
					) {
						Text(
							text = label,
							style = MaterialTheme.typography.labelLarge,
							fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
				}
			}
		}
	}
}

/**
 * Borderless Material 3 Expressive tonal dropdown pill for category, language, and rating filters.
 */
@Composable
fun TonalFilterPill(
	selected: Boolean,
	label: String,
	@DrawableRes leadingIconRes: Int,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val cs = MaterialTheme.colorScheme
	Surface(
		onClick = onClick,
		shape = CircleShape,
		color = if (selected) cs.secondaryContainer else cs.surfaceContainerHigh,
		contentColor = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
		modifier = modifier,
	) {
		Row(
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
		) {
			Icon(
				painter = painterResource(leadingIconRes),
				contentDescription = null,
				modifier = Modifier.size(18.dp),
			)
			Text(
				text = label,
				style = MaterialTheme.typography.labelLarge,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.weight(1f, fill = false),
			)
			Icon(
				painter = painterResource(R.drawable.ic_expand_more),
				contentDescription = null,
				modifier = Modifier.size(18.dp),
			)
		}
	}
}
