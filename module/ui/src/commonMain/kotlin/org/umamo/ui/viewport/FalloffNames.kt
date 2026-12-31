package org.umamo.ui.viewport

import org.umamo.edit.ProportionalFalloff

/**
 * A falloff's name where one is stored: the document's proportional editing state and the application's brush settings.
 *
 * @param ProportionalFalloff falloff The falloff.
 * @return String The stored name.
 */
internal fun falloffWireName(falloff: ProportionalFalloff): String =
	// UMA §7.4: `proportional.falloff`.
	when (falloff) {
		ProportionalFalloff.Smooth -> "smooth"
		ProportionalFalloff.Sphere -> "sphere"
		ProportionalFalloff.Root -> "root"
		ProportionalFalloff.InverseSquare -> "inverseSquare"
		ProportionalFalloff.Sharp -> "sharp"
		ProportionalFalloff.Linear -> "linear"
		ProportionalFalloff.Constant -> "constant"
		ProportionalFalloff.Random -> "random"
	}

/**
 * The falloff stored under [wireName].
 *
 * @param String wireName The stored name.
 * @return ProportionalFalloff? The falloff, or null when no falloff has that name.
 */
internal fun falloffNamed(wireName: String): ProportionalFalloff? =
	ProportionalFalloff.entries.firstOrNull { falloff -> falloffWireName(falloff) == wireName }