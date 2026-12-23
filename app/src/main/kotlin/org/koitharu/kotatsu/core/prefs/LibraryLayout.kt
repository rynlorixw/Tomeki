package org.koitharu.kotatsu.core.prefs

enum class LibraryLayout(val label: String, val columns: Int) {
    GRID("Grid", 3), LITE("Lite Grid", 4), LIST("List", 1), ICONS("Icons", 5),
    COMPACT("Compact", 1), ENLARGED("Enlarged", 2);

    val mode get() = if (columns == 1) ListMode.LIST else ListMode.GRID
}
