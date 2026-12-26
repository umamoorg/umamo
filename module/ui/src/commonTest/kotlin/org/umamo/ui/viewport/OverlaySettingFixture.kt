package org.umamo.ui.viewport

import org.umamo.render.ZeroWeights

/**
 * Moves one setting off its default, whichever kind it is, so a test can walk the whole catalog.
 *
 * @param OverlaySetting<*> setting The setting, which the state's surface has to offer.
 */
internal fun ViewportOverlayState.deviate(setting: OverlaySetting<*>) {
	when (setting) {
		is OverlayToggle -> this[setting] = !setting.default
		is OverlayOpacity -> this[setting] = setting.default / 2f
		is OverlayZeroWeights -> this[setting] = ZeroWeights.All
	}
}