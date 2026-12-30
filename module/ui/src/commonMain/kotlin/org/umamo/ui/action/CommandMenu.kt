package org.umamo.ui.action

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.kit.menu.MenuItem

/*
 * Builds menus from the command registry.  Labels and registered commands are resolved during composition;
 * availability is queried lazily when the menu opens so live snapshot-untracked predicates stay current.
 */

/** One row of an arranged menu ([rememberCommandMenu]). */
sealed interface CommandMenuRow {
	/**
	 * A command, by id, under its title.  Left out while the command is not registered.
	 *
	 * @property String commandId The command.
	 */
	data class Single(val commandId: String) : CommandMenuRow

	/**
	 * A family's or section's rows inlined using each row's group label.
	 *
	 * @property CommandListing group    The family or section.
	 * @property Any?           argument Optional argument passed to every row, overriding the menu-open argument.  The
	 *                                   rows then show no accelerator, since a chord would run on something else.
	 */
	data class Members(val group: CommandListing, val argument: Any? = null) : CommandMenuRow

	/**
	 * A family shown as a submenu with its whole menu under its heading.  Left out while none of its commands is registered.
	 *
	 * @property CommandFamily family   The family.
	 * @property String?       openerId The command that opens the family as a pie, whose title then labels the submenu and
	 *                                  without which the row is left out; null for a family nothing opens, which goes under its own heading.
	 */
	data class Family(val family: CommandFamily, val openerId: String? = null) : CommandMenuRow

	/**
	 * A named run of rows as a submenu.  Left out when none of its rows is there.
	 *
	 * @property StringResource       label The submenu's label.
	 * @property List<CommandMenuRow> rows  The rows inside it.
	 */
	data class Submenu(val label: StringResource, val rows: List<CommandMenuRow>) : CommandMenuRow

	/** A rule between groups.  One left at an end, or beside another, by rows that are not there is dropped. */
	data object Separator : CommandMenuRow
}

/** One row of a menu as the composition resolves it: what it shows, with what it does still to be asked. */
private sealed interface ResolvedRow {
	/**
	 * A command under its label.
	 *
	 * @property Command command    The command the row stands for.
	 * @property String  label      The resolved label.
	 * @property Any?    argument   What the row runs the command with, or null for none.
	 * @property Boolean checkList  Whether the row sits in a check-list family, and so carries a tick slot.
	 * @property Boolean showsChord Whether the row shows its command's chord.
	 */
	data class Of(
		val command: Command,
		val label: String,
		val argument: Any? = null,
		val checkList: Boolean = false,
		val showsChord: Boolean = true,
	) : ResolvedRow

	/**
	 * A family as a submenu.
	 *
	 * @property String            label The resolved heading.
	 * @property List<ResolvedRow> rows  The family's own rows.
	 */
	data class Submenu(val label: String, val rows: List<ResolvedRow>) : ResolvedRow

	/** A rule between two blocks. */
	data object Rule : ResolvedRow
}

/**
 * Builds a lazy menu provider for [family] from its sections, commands, and nested families.
 * Empty blocks, stranded separators, and empty submenus are omitted.
 *
 * @param CommandFamily family The family the menu stands for.
 * @return Function Builder returning menu items with availability evaluated when called.
 */
@Composable
internal fun rememberFamilyMenu(family: CommandFamily): () -> List<MenuItem> {
	val commands = LocalCommands.current
	val keymap = LocalKeymap.current
	val rows = familyRows(family, commands)

	return remember(rows, commands, keymap) { { rows.map { row -> menuItemOf(row, commands, keymap) } } }
}

/**
 * An arranged menu, as the builder to call when the menu opens: [rows] top to bottom, each read from its command.
 *
 * The composition calling this is subscribed to the registry, as [rememberFamilyMenu]'s is.
 *
 * @param List<CommandMenuRow> rows The menu's rows.
 * @return Function The builder: the menu's entries, with each row's grayed state as it is when called.
 */
@Composable
internal fun rememberCommandMenu(rows: List<CommandMenuRow>): () -> List<MenuItem> {
	val menu = rememberCommandMenuFor(rows)

	return remember(menu) { { menu(null) } }
}

/**
 * Builds a lazy menu provider for [rows] that applies an optional target argument when opened to rows without
 * an argument of their own.  Those rows show their chords whatever the menu is opened on, so that it looks the same
 * on every item of a list.
 *
 * @param List<CommandMenuRow> rows The menu's rows.
 * @return Function Builder taking an optional argument and returning menu items evaluated when called.
 */
@Composable
internal fun rememberCommandMenuFor(rows: List<CommandMenuRow>): (argument: Any?) -> List<MenuItem> {
	val commands = LocalCommands.current
	val keymap = LocalKeymap.current
	val resolved = arrangedRows(rows, commands)

	return remember(resolved, commands, keymap) { { argument -> aimedAt(argument, resolved, showsChord = true).map { row -> menuItemOf(row, commands, keymap) } } }
}

/**
 * The resolved rows of an arrangement, with the rules its absent rows left stranded taken out.
 *
 * @param List<CommandMenuRow> rows     The arrangement.
 * @param CommandRegistry      commands The registry the rows are read from.
 * @return List<ResolvedRow> The rows, top to bottom.
 */
@Composable
private fun arrangedRows(rows: List<CommandMenuRow>, commands: CommandRegistry): List<ResolvedRow> = withoutStrayRules(rows.flatMap { row -> arrangedRow(row, commands) })

/**
 * What one row of an arrangement resolves to: nothing while what it names is not registered, several rows for a
 * family listed inline.
 *
 * @param CommandMenuRow  row      The row.
 * @param CommandRegistry commands The registry the row is read from.
 * @return List<ResolvedRow> The resolved rows.
 */
@Composable
private fun arrangedRow(row: CommandMenuRow, commands: CommandRegistry): List<ResolvedRow> =
	when (row) {
		is CommandMenuRow.Single -> {
			listOfNotNull(commands[row.commandId]?.let { command -> ResolvedRow.Of(command, command.titleText() ?: command.id) })
		}

		is CommandMenuRow.Members -> {
			val members =
				when (val group = row.group) {
					is CommandFamily -> familyRows(group, commands)
					is CommandSection -> listingRows(group, commands)
				}

			aimedAt(row.argument, members, showsChord = false)
		}

		is CommandMenuRow.Family -> {
			val label =
				if (row.openerId == null) {
					stringResource(row.family.heading)
				} else {
					commands[row.openerId]?.let { opener -> opener.titleText() ?: opener.id }
				}
			val familyRows = familyRows(row.family, commands)

			if (label == null || familyRows.isEmpty()) {
				emptyList()
			} else {
				listOf(ResolvedRow.Submenu(label, familyRows))
			}
		}

		is CommandMenuRow.Submenu -> {
			val nested = arrangedRows(row.rows, commands)

			if (nested.isEmpty()) {
				emptyList()
			} else {
				listOf(ResolvedRow.Submenu(stringResource(row.label), nested))
			}
		}

		CommandMenuRow.Separator -> {
			listOf(ResolvedRow.Rule)
		}
	}

/**
 * [rows] with every command row, at any depth, that names no argument yet set to run its command with [argument].
 * A row that already names one keeps it, because the argument nearest a row is the one it runs with.
 *
 * @param Any?              argument   The argument, or null to leave every row as it is.
 * @param List<ResolvedRow> rows       The rows.
 * @param Boolean           showsChord Whether a row given the argument still shows its command's chord.
 * @return List<ResolvedRow> The rows, each command row carrying an argument where one is named for it.
 */
private fun aimedAt(argument: Any?, rows: List<ResolvedRow>, showsChord: Boolean): List<ResolvedRow> {
	if (argument == null) {
		return rows
	}

	return rows.map { row ->
		when (row) {
			is ResolvedRow.Of -> if (row.argument == null) row.copy(argument = argument, showsChord = showsChord) else row
			is ResolvedRow.Submenu -> row.copy(rows = aimedAt(argument, row.rows, showsChord))
			ResolvedRow.Rule -> row
		}
	}
}

/**
 * [rows] without the rules that separate nothing: one at either end, and all but the first of a run.
 *
 * @param List<ResolvedRow> rows The rows.
 * @return List<ResolvedRow> The rows, every rule left between two rows.
 */
private fun withoutStrayRules(rows: List<ResolvedRow>): List<ResolvedRow> {
	val kept = ArrayList<ResolvedRow>()

	for (row in rows) {
		if (row == ResolvedRow.Rule && (kept.isEmpty() || kept.last() == ResolvedRow.Rule)) {
			continue
		}

		kept.add(row)
	}

	if (kept.lastOrNull() == ResolvedRow.Rule) {
		kept.removeAt(kept.lastIndex)
	}

	return kept
}

/**
 * The rows of [family]'s menu, block by block, with a rule between two blocks that both hold a row.
 *
 * @param CommandFamily   family   The family.
 * @param CommandRegistry commands The registry the family's members are listed from.
 * @return List<ResolvedRow> The rows, top to bottom.
 */
@Composable
private fun familyRows(family: CommandFamily, commands: CommandRegistry): List<ResolvedRow> {
	val rows = ArrayList<ResolvedRow>()

	for (block in blocksOf(family)) {
		val blockRows = block.flatMap { listing -> listingRows(listing, commands) }

		if (blockRows.isEmpty()) {
			continue
		}

		if (rows.isNotEmpty()) {
			rows.add(ResolvedRow.Rule)
		}

		rows.addAll(blockRows)
	}

	return rows
}

/**
 * The blocks of [family]'s menu: its sections in declared order, each one that asks for a rule opening a block and
 * each one that does not joining the block before it.  A family with no sections is one block, itself.
 *
 * @param CommandFamily family The family.
 * @return List<List<CommandListing>> The blocks, each the listings whose rows it holds, in order.
 */
private fun blocksOf(family: CommandFamily): List<List<CommandListing>> {
	val sections = CommandSection.entries.filter { section -> section.parent == family }

	if (sections.isEmpty()) {
		return listOf(listOf(family))
	}

	val blocks = ArrayList<ArrayList<CommandListing>>()

	for (section in sections) {
		if (section.ruled || blocks.isEmpty()) {
			blocks.add(ArrayList())
		}

		blocks.last().add(section)
	}

	return blocks
}

/**
 * The rows [listing] itself holds: its own commands, each under its row label, then the families that sit inside it
 * as submenus, in the order they are declared.
 *
 * @param CommandListing  listing  A family with no sections, or a section.
 * @param CommandRegistry commands The registry the commands are listed from.
 * @return List<ResolvedRow> The rows; none while nothing under the listing is registered.
 */
@Composable
private fun listingRows(listing: CommandListing, commands: CommandRegistry): List<ResolvedRow> {
	// The check-list style is the family's to choose, and a section's rows are its family's.
	val checkList =
		when (listing) {
			is CommandFamily -> listing.checkList
			is CommandSection -> listing.parent.checkList
		}
	val own =
		commands.membersOf(listing).map { command ->
			ResolvedRow.Of(command, command.rowLabelText() ?: command.id, checkList = checkList)
		}
	val submenus =
		CommandFamily.entries.filter { nested -> nested.parent == listing }.mapNotNull { nested ->
			val nestedRows = familyRows(nested, commands)

			if (nestedRows.isEmpty()) {
				null
			} else {
				ResolvedRow.Submenu(stringResource(nested.heading), nestedRows)
			}
		}

	return own + submenus
}

/**
 * The menu entry [row] stands for, with its grayed state as it is now.
 *
 * @param ResolvedRow     row      The row.
 * @param CommandRegistry commands The registry the row dispatches through.
 * @param Keymap          keymap   The keymap the accelerator is read from.
 * @return MenuItem The entry.
 */
private fun menuItemOf(
	row: ResolvedRow,
	commands: CommandRegistry,
	keymap: Keymap,
): MenuItem =
	when (row) {
		is ResolvedRow.Of -> {
			menuItemFor(row.command, row.label, commands, keymap, row.argument, row.checkList, row.showsChord) { dispatch -> dispatch() }
		}

		is ResolvedRow.Submenu -> {
			val items = row.rows.map { nested -> menuItemOf(nested, commands, keymap) }

			MenuItem.Submenu(label = row.label, items = items, enabled = items.any { item -> item.isPickable() })
		}

		ResolvedRow.Rule -> {
			MenuItem.Separator
		}
	}

/**
 * Builds a single standalone [MenuItem] for [command] with its glyph, chord (when [argument] is null), and live
 * availability.  Does not show a check-list tick; use [rememberFamilyMenu] or a family/section row for check lists.
 *
 * @param Command         command  The command the entry stands for.
 * @param String          label    The resolved label.
 * @param CommandRegistry commands The registry to dispatch through.
 * @param Keymap          keymap   The keymap used for the accelerator.
 * @param Any?            argument Optional argument passed to the command.
 * @param Function        around   Wraps dispatch (for example, to re-publish pointer target state while a menu owns focus).
 * @return MenuItem The menu entry with current availability.
 */
internal fun commandMenuItem(
	command: Command,
	label: String,
	commands: CommandRegistry,
	keymap: Keymap,
	argument: Any? = null,
	around: (dispatch: () -> Unit) -> Unit = { dispatch -> dispatch() },
): MenuItem = menuItemFor(command, label, commands, keymap, argument, checkList = false, showsChord = argument == null, around)

/**
 * The menu entry for [command], in a check list or out of one.  In a check list the row is a choice row, ticked
 * while its command is the one in effect for the argument it runs with.
 *
 * @param Command         command    The command the entry stands for.
 * @param String          label      The entry's label, already resolved.
 * @param CommandRegistry commands   The registry the entry dispatches through.
 * @param Keymap          keymap     The keymap the accelerator is read from.
 * @param Any?            argument   What the entry runs the command with, or null for none.
 * @param Boolean         checkList  Whether the entry is a row of a check-list family's menu.
 * @param Boolean         showsChord Whether the entry shows the command's chord.
 * @param Function        around     Runs the dispatch it is handed.
 * @return MenuItem The entry, grayed when the command does not apply as this is called.
 */
private fun menuItemFor(
	command: Command,
	label: String,
	commands: CommandRegistry,
	keymap: Keymap,
	argument: Any?,
	checkList: Boolean,
	showsChord: Boolean,
	around: (dispatch: () -> Unit) -> Unit,
): MenuItem {
	val available = command.isAvailable(argument)
	val choices = command.choices

	if (choices != null) {
		val items = choices.list().map { choice -> MenuItem.Action(label = choice.label, onSelect = { around { commands.invoke(command.id, choice.argument) } }) }

		return MenuItem.Submenu(label = label, items = items, enabled = available && items.isNotEmpty())
	}

	return MenuItem.Action(
		label = label,
		onSelect = { around { commands.invoke(command.id, argument) } },
		shortcut = if (showsChord) keymap.chordFor(command.id)?.let { chord -> formatAccelerator(chord) } else null,
		enabled = available,
		icon = command.icon,
		checked = if (checkList) command.isOn(argument) else null,
	)
}

/**
 * Whether this entry, or a row somewhere under it, can be picked.
 *
 * @return Boolean True when it can.
 */
private fun MenuItem.isPickable(): Boolean =
	when (this) {
		is MenuItem.Action -> enabled
		is MenuItem.Submenu -> enabled
		is MenuItem.Heading, is MenuItem.Search, MenuItem.Separator -> false
	}