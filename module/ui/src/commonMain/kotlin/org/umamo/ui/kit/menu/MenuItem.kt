package org.umamo.ui.kit.menu

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.umamo.ui.theme.UmamoIcon

/**
 * Default maximum row height for a search menu before scrolling, keeping large pickers anchored to
 * their chip rather than filling the window.
 */
val MENU_SEARCH_ROWS_MAX_HEIGHT: Dp = 320.dp

/**
 * Data model for an entry in a [Menu].  Labels are plain strings so callers can mix localized chrome
 * with verbatim user data.
 */
sealed interface MenuItem {
	/**
	 * A selectable row with an optional leading tick or [icon], the [label], and an optional right-aligned [shortcut]
	 * accelerator, running [onSelect] on click.  A disabled row renders dimmed and ignores clicks.
	 *
	 * @property String     label    The display text (already-resolved chrome or user data).
	 * @property Function   onSelect Invoked when the row is chosen.
	 * @property String?    shortcut The right-aligned accelerator hint (e.g. "Ctrl+O"), or null for none.
	 * @property Boolean    enabled  Whether the row is interactive.
	 * @property UmamoIcon? icon     The leading glyph, or null for a text-only row.
	 * @property Boolean?   checked  Whether the row is the choice in effect, ticked when true, or null for a row that
	 *                               is not a choice.  The tick takes the leading slot in place of the [icon], and a panel holding any choice
	 *                               row reserves that slot on every row, so its labels share one edge.
	 */
	data class Action(
		val label: String,
		val onSelect: () -> Unit,
		val shortcut: String? = null,
		val enabled: Boolean = true,
		val icon: UmamoIcon? = null,
		val checked: Boolean? = null,
	) : MenuItem

	/**
	 * A row that opens a nested flyout of [items], marked with a trailing arrow.  On desktop the flyout
	 * opens on hover; on a touch screen (no hover) it opens on tap.  A disabled submenu cannot open.
	 *
	 * @property String  label   The display text.
	 * @property List    items   The submenu entries.
	 * @property Boolean enabled Whether the submenu can be opened.
	 */
	data class Submenu(
		val label: String,
		val items: List<MenuItem>,
		val enabled: Boolean = true,
	) : MenuItem

	/** A horizontal rule separating groups of rows. */
	data object Separator : MenuItem

	/**
	 * An inert, single-line ellipsized muted caption over the following rows.  Excluded from the icon column.
	 *
	 * @property String label The heading text.
	 */
	data class Heading(
		val label: String,
	) : MenuItem

	/**
	 * A pinned search box above the rows (at most one per menu).  The caller owns filtering and passes
	 * a fixed [width] so the menu does not resize on every keystroke.
	 *
	 * @property String   value         The current query.
	 * @property Function onValueChange Takes the edited query; the clear affordance reports an empty string.
	 * @property Dp       width         The menu's width, which the box fills less the row inset.
	 * @property String?  placeholder   The dimmed hint while the query is empty, or null for the kit's default.
	 * @property Dp       maxRowsHeight How tall the rows grow before they scroll.
	 */
	data class Search(
		val value: String,
		val onValueChange: (String) -> Unit,
		val width: Dp,
		val placeholder: String? = null,
		val maxRowsHeight: Dp = MENU_SEARCH_ROWS_MAX_HEIGHT,
	) : MenuItem
}

/**
 * One top-level menu-bar entry.  [items] is invoked on each open so enabled states reflect current
 * document state; resolve localized labels in composition beforehand.
 *
 * @property String   label The menu-bar label.
 * @property Function items Builds the menu opened beneath the label; called as it opens.
 */
data class TopLevelMenu(
	val label: String,
	val items: () -> List<MenuItem>,
)