package org.umamo.ui.action

import org.jetbrains.compose.resources.StringResource
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.workspace.SpaceScope

/** Receives a command invocation. */
fun interface CommandHandler {
	/**
	 * Runs the command.
	 *
	 * @param Any? argument Optional context the caller passes (e.g. a target area id); null for nullary commands.
	 */
	fun run(argument: Any?)
}

/**
 * Reports whether a command currently applies, evaluated fresh on each query for palette filtering
 * and the dispatch guard in [CommandRegistry.invoke].
 */
fun interface CommandAvailability {
	/**
	 * Reports whether the command currently applies.
	 *
	 * @return Boolean True when the command may be shown and invoked.
	 */
	fun isAvailable(): Boolean

	companion object {
		/** The default availability, always applicable (context-free commands like palette.toggle). */
		val Always: CommandAvailability = CommandAvailability { true }
	}
}

/** Reports whether a command applies when run with a given argument, evaluated fresh on each query. */
fun interface CommandArgumentAvailability {
	/**
	 * Reports whether the command applies when run with [argument].
	 *
	 * @param Any? argument What the command would run with, or null for none (a chord, the palette).
	 * @return Boolean True when it may be shown enabled and invoked so.
	 */
	fun isAvailableFor(argument: Any?): Boolean
}

/**
 * Reports whether a command is currently active (for toggled buttons and checked menu items).
 * Evaluated fresh on each query; callers must also observe whatever state the lambda reads.
 */
fun interface CommandState {
	/**
	 * Reports whether the command is the one in effect.
	 *
	 * @return Boolean True while it is.
	 */
	fun isOn(): Boolean
}

/** Argument-aware counterpart to [CommandState], evaluated fresh on each query. */
fun interface CommandArgumentState {
	/**
	 * Reports whether the command is the one in effect for [argument].
	 *
	 * @param Any? argument What the command would run with, or null for none.
	 * @return Boolean True while it is.
	 */
	fun isOnFor(argument: Any?): Boolean
}

/**
 * Supplies dynamic argument rows for commands rendered as a submenu (such as Open Recent).
 * Evaluated fresh each time the menu opens.
 */
fun interface CommandChoices {
	/**
	 * Lists the arguments on offer.
	 *
	 * @return List<CommandChoice> One entry per row, in the order shown; empty when there is nothing to offer.
	 */
	fun list(): List<CommandChoice>
}

/**
 * One argument row offered by a [CommandChoices] provider.
 *
 * @property String label    Display label, shown verbatim (user data, not a resource).
 * @property Any?   argument Argument passed to the command when picked.
 */
data class CommandChoice(val label: String, val argument: Any?)

/**
 * A named, invokable editor operation dispatched through [CommandRegistry].
 * Menus, headers, the palette, and keybindings all resolve to a [Command] by its dotted [id].
 *
 * @property String                       id             Stable dotted identifier used for lookup and keybindings.
 * @property StringResource?              title          Localized menu/palette label, or null for non-UI commands.
 * @property CommandAvailability          availability   Whether the command currently applies (palette filter and
 *                                                       dispatch guard); defaults to always.
 * @property CommandArgumentAvailability? availableFor   Additional argument-level availability check, or null.
 *                                                       Queried with null for chords, the palette, and the status bar.
 * @property Boolean                      needsArgument  True if the command requires an argument from a row or control;
 *                                                       excluded from chords, the palette, the status bar, and the keybindings list.
 * @property SpaceScope                   spaces         Editor spaces for palette filtering and status bar hints
 *                                                       (never a dispatch guard).  Must match what the handler's routing accepts.
 * @property CommandHint?                 hint           Status bar suggestion metadata, or null.  A hinted command's
 *                                                       [availability] must depend only on the document and mode.
 * @property CommandTable?                table          Owning table assigned by `commandTable`, or null.
 * @property CommandListing?              group          Family or section where the command is shown, or null.
 * @property StringResource?              groupLabel     Row label under the family heading, or null to use [title].
 * @property List<Any>                    labelArguments Format arguments for [title] and [groupLabel].  Read through
 *                                                       [titleText] and [rowLabelText].
 * @property KeymapCategory?              keymapCategory Keybindings page category override, or null to use the table's.
 * @property UmamoIcon?                   icon           Glyph shown in pies, menus, and chips, or null.
 * @property CommandState?                state          Whether the command is currently active (UI only), or null.
 * @property CommandArgumentState?        stateFor       Argument-aware active state in place of [state], or null.
 * @property CommandChoices?              choices        Dynamic argument rows for submenu display, or null.
 * @property CommandInput                 input          Trigger kind: press or continuous control value.
 *                                                       [CommandInput.Value] commands require [needsArgument].
 * @property CommandHandler               handler        Operation executed when invoked.
 */
data class Command(
	val id: String,
	val title: StringResource?,
	val availability: CommandAvailability = CommandAvailability.Always,
	val availableFor: CommandArgumentAvailability? = null,
	val needsArgument: Boolean = false,
	val spaces: SpaceScope = SpaceScope.Everywhere,
	val hint: CommandHint? = null,
	val table: CommandTable? = null,
	val group: CommandListing? = null,
	val groupLabel: StringResource? = null,
	val labelArguments: List<Any> = emptyList(),
	val keymapCategory: KeymapCategory? = null,
	val icon: UmamoIcon? = null,
	val state: CommandState? = null,
	val stateFor: CommandArgumentState? = null,
	val choices: CommandChoices? = null,
	val input: CommandInput = CommandInput.Press,
	val handler: CommandHandler,
) {
	init {
		require(groupLabel == null || group != null) { "Command $id has a group label and no group to show it under" }
		// A command no family shows may go unlabeled (the palette hides it); a family is a list of rows.
		require(group == null || rowLabel != null) { "Command $id is a member of $group with no label for its row" }
		require(state == null || stateFor == null) { "Command $id reports its state both with and without an argument" }
		// A position is an argument, so a command a control drives is never run with none.
		require(input == CommandInput.Press || needsArgument) { "Command $id is driven by a control and runs with no argument" }
	}

	/** The label of the command's row in a listing of its group: its [groupLabel], else its [title]. */
	val rowLabel: StringResource? get() = groupLabel ?: title

	/**
	 * The category the keybindings page lists the command under: its own [keymapCategory], else its table's, else
	 * [KeymapCategory.Other] for a command built outside every table.
	 */
	val shownKeymapCategory: KeymapCategory get() = keymapCategory ?: table?.keymapCategory ?: KeymapCategory.Other

	/**
	 * Whether the command applies when run with [argument]: its [availability], its [availableFor] over that
	 * argument, and an argument at all where it [needsArgument].
	 *
	 * @param Any? argument What it would run with, or null for none.
	 * @return Boolean True when it may be shown enabled and invoked so.
	 */
	fun isAvailable(argument: Any? = null): Boolean = (argument != null || !needsArgument) && availability.isAvailable() && availableFor?.isAvailableFor(argument) != false

	/**
	 * Reports whether the command is the one in effect, run with [argument].
	 *
	 * @param Any? argument What it would run with, or null for none.
	 * @return Boolean True while its [state], or its [stateFor] over that argument, reports on; false for a command
	 *                 that reports no state.
	 */
	fun isOn(argument: Any? = null): Boolean = state?.isOn() ?: stateFor?.isOnFor(argument) ?: false
}