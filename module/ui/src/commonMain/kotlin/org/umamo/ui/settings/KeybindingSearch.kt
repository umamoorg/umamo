package org.umamo.ui.settings

import org.umamo.ui.action.CommandBind
import org.umamo.ui.kit.container.SectionVisibility
import org.umamo.ui.kit.container.sectionVisibility

/** What the keybindings page is searching for: typed text, or a chord or MIDI button the rigger pressed to look up. */
internal sealed interface KeybindingSearch {
	/**
	 * A typed query, matched against each command's name and what its chord and MIDI chips show; blank when not
	 * searching.
	 *
	 * @property String query The text in the search field.
	 */
	data class Text(val query: String) : KeybindingSearch

	/**
	 * A recorded press: the page narrows to the command that press runs.
	 *
	 * @property CommandBind bind The chord or MIDI control the rigger pressed.
	 */
	data class Bound(val bind: CommandBind) : KeybindingSearch
}

/**
 * Whether [this] search narrows the page at all.
 *
 * @return Boolean False only for a blank text query.
 */
internal fun KeybindingSearch.isActive(): Boolean =
	when (this) {
		is KeybindingSearch.Text -> query.isNotBlank()
		is KeybindingSearch.Bound -> true
	}

/**
 * One command row as the search sees it.
 *
 * @property String commandId  The command's id.
 * @property String title      The command's localized name.
 * @property List   bindLabels The text each of the command's chips shows, its chords' and its MIDI controls', or
 *   "Unbound" alone for a command with none, so a search for what any of its chips says finds the row.
 */
internal class KeybindingSearchRow(val commandId: String, val title: String, val bindLabels: List<String>)

/**
 * Which rows of one category card a search leaves standing.  Text follows the section search rule (a category
 * title match shows the whole card); a recorded chord or MIDI control keeps only the command it runs, wherever it sits.
 *
 * @param String           title           The category's localized heading.
 * @param List             rows            The card's rows, in order.
 * @param KeybindingSearch search          The current search.
 * @param String?          firingCommandId The command a recorded press runs (what dispatch resolves it to), or null when it
 *   runs none; read only for a recorded search.
 * @return SectionVisibility Whether the card shows and which rows to draw.
 */
internal fun keybindingCardVisibility(title: String, rows: List<KeybindingSearchRow>, search: KeybindingSearch, firingCommandId: String?): SectionVisibility =
	when (search) {
		is KeybindingSearch.Text -> {
			sectionVisibility(title, rows.map { row -> listOf(row.title) + row.bindLabels }, search.query)
		}

		is KeybindingSearch.Bound -> {
			val firing = rows.indices.filter { rowIndex -> rows[rowIndex].commandId == firingCommandId }

			SectionVisibility(firing.isNotEmpty(), firing)
		}
	}