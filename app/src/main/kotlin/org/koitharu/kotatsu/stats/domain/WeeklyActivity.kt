package org.koitharu.kotatsu.stats.domain

import java.time.LocalDate

data class WeeklyActivity(
	val chaptersPerWeek: List<Pair<LocalDate, Int>>,
	val currentStreak: Int,
	val bestStreak: Int,
)
