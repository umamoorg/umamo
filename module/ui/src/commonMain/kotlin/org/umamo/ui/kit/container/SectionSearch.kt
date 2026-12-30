package org.umamo.ui.kit.container

/*
 * Shared search matching for stacks of SectionCards (Properties panel, keybindings page).
 */

/**
 * Reports whether any string in [haystack] contains [query] (case-insensitive); a blank query matches everything.
 *
 * @param List   haystack The already-resolved localized strings to test.
 * @param String query    The user's search text.
 * @return Boolean True when the query is blank or any haystack entry contains it.
 */
fun matchesQuery(haystack: List<String>, query: String): Boolean {
	val trimmed = query.trim()

	if (trimmed.isEmpty()) {
		return true
	}

	return haystack.any { candidate -> candidate.contains(trimmed, ignoreCase = true) }
}

/**
 * Visibility of a section and its matching rows for a search query.
 *
 * @property Boolean shown             Whether the section appears at all.
 * @property List    visibleRowIndices The indices (into the section's row list) to draw, in order.
 */
class SectionVisibility(val shown: Boolean, val visibleRowIndices: List<Int>)

/**
 * Resolves per-row search visibility for one section from its already-localized [title] and [rowTerms] (one term
 * list per row).
 *
 * @param String title    The section's localized heading.
 * @param List   rowTerms Each row's localized search terms, in row order.
 * @param String query    The user's search text.
 * @return SectionVisibility Whether the section shows and which rows to draw.
 */
fun sectionVisibility(title: String, rowTerms: List<List<String>>, query: String): SectionVisibility {
	// Never surface an empty card even when its title matches.
	if (rowTerms.isEmpty()) {
		return SectionVisibility(false, emptyList())
	}

	val trimmed = query.trim()
	val allRows = rowTerms.indices.toList()

	if (trimmed.isEmpty() || matchesQuery(listOf(title), trimmed)) {
		return SectionVisibility(true, allRows)
	}

	val matching = allRows.filter { index -> matchesQuery(rowTerms[index], trimmed) }

	return SectionVisibility(matching.isNotEmpty(), matching)
}