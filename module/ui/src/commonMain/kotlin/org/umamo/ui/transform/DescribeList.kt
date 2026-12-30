package org.umamo.ui.transform

/** Maximum number of items listed on one log line. */
private const val NAMED_ON_A_LINE = 20

/**
 * Formats a list of names into wrapped log lines prefixed with their count.
 *
 * @param String       what  Label describing the items, placed after the count.
 * @param List<String> names The item names to format.
 * @return List<String> Formatted log lines, or empty when [names] is empty.
 */
internal fun describeList(what: String, names: List<String>): List<String> =
	names.chunked(NAMED_ON_A_LINE).mapIndexed { lineIndex, onLine -> (if (lineIndex == 0) "${names.size} $what: " else "$what, continued: ") + onLine.joinToString() }