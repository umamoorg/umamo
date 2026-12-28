package org.umamo.ui.transform

/** The most things one line of the log names, so that a whole puppet's worth is not one paragraph. */
private const val NAMED_ON_A_LINE = 20

/**
 * Words a list of things for the log.
 *
 * @param String       what  What they have in common, to follow their number.
 * @param List<String> names The things, each as it is named.
 * @return List<String> The lines, none for no things.
 */
internal fun describeList(what: String, names: List<String>): List<String> =
	names.chunked(NAMED_ON_A_LINE).mapIndexed { lineIndex, onLine -> (if (lineIndex == 0) "${names.size} $what: " else "$what, continued: ") + onLine.joinToString() }