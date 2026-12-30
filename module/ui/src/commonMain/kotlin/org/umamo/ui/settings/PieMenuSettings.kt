package org.umamo.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import org.umamo.ui.kit.menu.PieMenuNumbering
import org.umamo.ui.rememberStringSetting

/** Settings keys and defaults for the pie menus. */
internal object PieMenuSettings {
	const val NUMBERING_KEY = "interface.pieMenu.numbering"

	/** The fallback for a missing or unknown value, kept in lockstep with defaultSettings.json. */
	val NUMBERING_DEFAULT: PieMenuNumbering = PieMenuNumbering.Sequential

	/**
	 * The numbering a stored key names, or the bundled default for an unknown or missing key.
	 *
	 * @param String? key The stored key.
	 * @return PieMenuNumbering The numbering.
	 */
	fun numberingFromKey(key: String?): PieMenuNumbering = PieMenuNumbering.entries.firstOrNull { numbering -> numbering.key == key } ?: NUMBERING_DEFAULT
}

/**
 * The numbering the rigger chose for the pie menus, following changes made in Preferences.
 *
 * @return PieMenuNumbering The numbering.
 */
@Composable
internal fun rememberPieMenuNumbering(): PieMenuNumbering {
	val storedKey by rememberStringSetting(PieMenuSettings.NUMBERING_KEY, PieMenuSettings.NUMBERING_DEFAULT.key)

	return PieMenuSettings.numberingFromKey(storedKey)
}