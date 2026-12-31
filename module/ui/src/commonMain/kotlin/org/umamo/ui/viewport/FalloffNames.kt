package org.umamo.ui.viewport

import org.umamo.edit.ProportionalFalloff
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.UmamoIcon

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

/**
 * The glyph a falloff's curve is shown by, for proportional editing and the brushes alike.
 *
 * @param ProportionalFalloff falloff The falloff curve.
 * @return UmamoIcon The curve's glyph.
 */
internal fun falloffIcon(falloff: ProportionalFalloff): UmamoIcon =
	when (falloff) {
		ProportionalFalloff.Smooth -> LocalUmamoIcons.falloffSmooth
		ProportionalFalloff.Sphere -> LocalUmamoIcons.falloffSphere
		ProportionalFalloff.Root -> LocalUmamoIcons.falloffRoot
		ProportionalFalloff.InverseSquare -> LocalUmamoIcons.falloffInverseSquare
		ProportionalFalloff.Sharp -> LocalUmamoIcons.falloffSharp
		ProportionalFalloff.Linear -> LocalUmamoIcons.falloffLinear
		ProportionalFalloff.Constant -> LocalUmamoIcons.falloffConstant
		ProportionalFalloff.Random -> LocalUmamoIcons.falloffRandom
	}