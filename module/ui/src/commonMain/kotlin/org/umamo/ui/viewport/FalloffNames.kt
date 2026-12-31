package org.umamo.ui.viewport

import org.umamo.edit.ProportionalFalloff
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.UmamoIcon

/**
 * Returns the serialized name for [falloff] used in document proportional-edit state and brush settings.
 *
 * @param ProportionalFalloff falloff The falloff curve.
 * @return String The serialized name.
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
 * Parses a serialized falloff name back to its [ProportionalFalloff].
 *
 * @param String wireName The serialized name.
 * @return ProportionalFalloff? The matching falloff, or null if unrecognized.
 */
internal fun falloffNamed(wireName: String): ProportionalFalloff? =
	ProportionalFalloff.entries.firstOrNull { falloff -> falloffWireName(falloff) == wireName }

/**
 * Returns the icon representing [falloff] for proportional editing and brush controls.
 *
 * @param ProportionalFalloff falloff The falloff curve.
 * @return UmamoIcon The curve icon.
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