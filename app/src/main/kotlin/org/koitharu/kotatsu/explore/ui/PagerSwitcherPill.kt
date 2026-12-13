package org.koitharu.kotatsu.explore.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun PagerSwitcherPill(
	titles: List<String>,
	counts: List<Int>,
	pagerState: PagerState,
	enabled: Boolean = true,
	onLongClick: (() -> Unit)? = null,
) {
	val scope = rememberCoroutineScope()
	val scrollJobHolder = remember { arrayOf<Job?>(null) }
	val haptic = rememberHapticEffect()
	val colors = MaterialTheme.colorScheme
	val motion = MaterialTheme.motionScheme
	val selectedTab by remember(pagerState, titles.size) {
		derivedStateOf {
			(pagerState.currentPage + pagerState.currentPageOffsetFraction)
				.roundToInt()
				.coerceIn(0, (titles.size - 1).coerceAtLeast(0))
		}
	}
	val tabWidths = remember { intArrayOf(0, 0) }
	val stretchMaxPx = with(LocalDensity.current) { 6.dp.toPx() }

	Surface(
		shape = CircleShape,
		color = colors.surfaceContainer,
		modifier = Modifier.alpha(if (enabled) 1f else 0.45f),
	) {
		Layout(
			modifier = Modifier
				.padding(3.dp)
				.drawBehind {
					val w0 = tabWidths[0].toFloat()
					val w1 = tabWidths[1].toFloat()
					if (w0 <= 0f || w1 <= 0f) return@drawBehind
					val f = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 1f)
					val baseLeft = w0 * f
					val baseWidth = w0 + (w1 - w0) * f
					val stretch = sin(f * PI).toFloat() * stretchMaxPx
					val rawLeft = (baseLeft - stretch * 0.5f).coerceAtLeast(0f)
					val drawWidth = (baseWidth + stretch).coerceAtMost(size.width - rawLeft)
					val drawLeft = if (layoutDirection == LayoutDirection.Rtl) {
						size.width - rawLeft - drawWidth
					} else {
						rawLeft
					}
					val r = size.height * 0.5f
					drawRoundRect(
						color = colors.primary,
						topLeft = Offset(drawLeft, 0f),
						size = Size(drawWidth, size.height),
						cornerRadius = CornerRadius(r, r),
					)
				},
			content = {
				titles.forEachIndexed { index, title ->
					val isSelected = index == selectedTab
					val textColor by animateColorAsState(
						targetValue = if (isSelected) colors.onPrimary else colors.onSurfaceVariant,
						animationSpec = motion.fastEffectsSpec(),
						label = "tabTextColor",
					)
					val countBg by animateColorAsState(
						targetValue = if (isSelected) colors.onPrimary.copy(alpha = 0.20f) else colors.surfaceContainerHighest,
						animationSpec = motion.fastEffectsSpec(),
						label = "tabCountBg",
					)
					val count = counts.getOrElse(index) { 0 }
					Row(
						modifier = Modifier
							.height(40.dp)
							.clip(CircleShape)
							.semantics {
								role = Role.Tab
								selected = isSelected
							}
							.combinedClickable(
								enabled = enabled,
								indication = LocalIndication.current,
								interactionSource = remember { MutableInteractionSource() },
								onLongClick = onLongClick,
								onClick = {
									if (pagerState.currentPage != index || pagerState.currentPageOffsetFraction != 0f) {
										haptic(HapticEffect.LIGHT_CLICK)
										scrollJobHolder[0]?.cancel()
										scrollJobHolder[0] = scope.launch {
											pagerState.animateScrollToPage(index)
										}
									}
								},
							)
							.padding(horizontal = 16.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text(
							text = title,
							style = MaterialTheme.typography.labelLarge,
							fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
							color = textColor,
						)
						if (count > 0) {
							Spacer(Modifier.width(6.dp))
							Box(
								modifier = Modifier
									.clip(CircleShape)
									.background(countBg)
									.padding(horizontal = 7.dp, vertical = 2.dp),
								contentAlignment = Alignment.Center,
							) {
								Text(
									text = count.toString(),
									style = MaterialTheme.typography.labelSmall,
									color = textColor,
								)
							}
						}
					}
				}
			},
		) { measurables, constraints ->
			val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
			placeables.forEachIndexed { idx, p ->
				if (idx < tabWidths.size) tabWidths[idx] = p.width
			}
			val totalWidth = placeables.sumOf { it.width }
			val height = placeables.maxOfOrNull { it.height } ?: 0
			layout(totalWidth, height) {
				var x = 0
				for (p in placeables) {
					p.placeRelative(x, 0)
					x += p.width
				}
			}
		}
	}
}
