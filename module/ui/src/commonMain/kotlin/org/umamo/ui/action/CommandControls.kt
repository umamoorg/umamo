package org.umamo.ui.action

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.StackPosition
import org.umamo.ui.kit.button.Button
import org.umamo.ui.kit.button.ButtonGroupItem
import org.umamo.ui.kit.button.IconButton
import org.umamo.ui.kit.button.IconButtonAppearance
import org.umamo.ui.kit.button.SEGMENT_GAP
import org.umamo.ui.kit.stackPositionOf
import org.umamo.ui.theme.UmamoIcon

/*
 * Compose buttons bound to a single command in the registry.  Availability and active state are live queries not
 * tracked by Compose snapshots, so buttons are non-skippable and callers subscribe via [ObserveForCommands].
 */

/**
 * Subscribes the calling composition to state read by a command control's availability or active-state query.
 * The passed [values] are intentionally unused.
 *
 * @param Any? values The state values read to establish snapshot subscription.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
internal fun ObserveForCommands(vararg values: Any?) {
}

/**
 * A text button bound to [commandId], enabled when the command is available.  Draws nothing if unregistered.
 * When [underHeading] is true, uses [rowLabelText] instead of [titleText].
 *
 * @param String        commandId     The command.
 * @param Modifier      modifier      The layout modifier.
 * @param Boolean       underHeading  Whether the button uses the short row label.
 * @param StackPosition stackPosition The button's place in a row of joined buttons ([CommandButtonRow]).
 */
@Composable
@NonSkippableComposable
internal fun CommandButton(
	commandId: String,
	modifier: Modifier = Modifier,
	underHeading: Boolean = false,
	stackPosition: StackPosition = StackPosition.Single,
) {
	val commands = LocalCommands.current
	val command = commands[commandId] ?: return
	Button(
		label = (if (underHeading) command.rowLabelText() else command.titleText()) ?: command.id,
		onClick = { commands.invoke(command.id) },
		modifier = modifier,
		primary = false,
		enabled = command.isAvailable(),
		stackPosition = stackPosition,
	)
}

/**
 * Related commands as one row of joined buttons, each as wide as the next.  A command that is not registered has no
 * button, and the row closes over its place.
 *
 * @param List<String> commandIds   The commands, first to last.
 * @param Modifier     modifier     The layout modifier.
 * @param Boolean      underHeading Whether the buttons use the short row labels.
 */
@Composable
@NonSkippableComposable
internal fun CommandButtonRow(commandIds: List<String>, modifier: Modifier = Modifier, underHeading: Boolean = false) {
	val commands = LocalCommands.current
	val shown = commandIds.filter { commandId -> commands[commandId] != null }

	Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SEGMENT_GAP)) {
		shown.forEachIndexed { buttonIndex, commandId ->
			CommandButton(
				commandId,
				modifier = Modifier.weight(1f),
				underHeading = underHeading,
				stackPosition = stackPositionOf(buttonIndex, shown.size),
			)
		}
	}
}

/**
 * An icon button that runs one command, by id.  Draws nothing while the command is not registered.
 *
 * @param String               commandId   The command.
 * @param Modifier             modifier    The layout modifier.
 * @param IconButtonAppearance appearance  Flat glyph, or a filled chip.
 * @param DpSize               size        The button's box.
 * @param Dp                   glyphSize   The drawn glyph size.
 * @param UmamoIcon?           icon        The glyph to wear in place of the command's, for a button whose face also says something
 *                                         the command does not know; null for the command's own.
 * @param String?              description The accessible label and hover text in place of the command's title, for a button
 *                                         whose hover text explains more than a title can; null for the title.
 * @param Function             around      Runs the dispatch it is handed, for a button that has to do something of its own around it.
 */
@Composable
@NonSkippableComposable
internal fun CommandIconButton(
	commandId: String,
	modifier: Modifier = Modifier,
	appearance: IconButtonAppearance = IconButtonAppearance.Flat,
	size: DpSize = DpSize(20.dp, 20.dp),
	glyphSize: Dp = 16.dp,
	icon: UmamoIcon? = null,
	description: String? = null,
	around: (dispatch: () -> Unit) -> Unit = { dispatch -> dispatch() },
) {
	val command = LocalCommands.current[commandId] ?: return
	CommandIconButton(command, modifier, appearance, size, glyphSize, icon, description, around)
}

/**
 * An icon button bound to [command].  Draws nothing if the command has no glyph and [icon] is null.
 *
 * @param Command              command     The command.
 * @param Modifier             modifier    The layout modifier.
 * @param IconButtonAppearance appearance  Flat glyph, or a filled chip.
 * @param DpSize               size        The button's box.
 * @param Dp                   glyphSize   The drawn glyph size.
 * @param UmamoIcon?           icon        Override glyph; null uses the command's own.
 * @param String?              description Override accessible label and tooltip; null uses the command's title.
 * @param Function             around      Wraps dispatch when the caller needs surrounding setup or teardown.
 */
@Composable
@NonSkippableComposable
internal fun CommandIconButton(
	command: Command,
	modifier: Modifier = Modifier,
	appearance: IconButtonAppearance = IconButtonAppearance.Flat,
	size: DpSize = DpSize(20.dp, 20.dp),
	glyphSize: Dp = 16.dp,
	icon: UmamoIcon? = null,
	description: String? = null,
	around: (dispatch: () -> Unit) -> Unit = { dispatch -> dispatch() },
) {
	val commands = LocalCommands.current
	val glyph = icon ?: command.icon ?: return
	// A button runs its command with no argument, so the state it shows is the one that takes none.
	val state = command.state
	val lit = state?.isOn() == true
	IconButton(
		icon = glyph,
		onClick = { around { commands.invoke(command.id) } },
		contentDescription = description ?: command.titleText() ?: command.id,
		// A command that can be the one in effect says so to assistive technology as well as by its fill.
		modifier = if (state != null) modifier.semantics { selected = lit } else modifier,
		appearance = appearance,
		size = size,
		glyphSize = glyphSize,
		active = lit,
		enabled = command.isAvailable(),
	)
}

/**
 * A command family as button-group segments, in the family's order: each wears its command's glyph, is lit while its
 * command is the one in effect, and dispatches it when picked.  A segment is its glyph, so a member with none drawn
 * has no segment.
 *
 * @param CommandFamily   family   The family the segments stand for.
 * @param CommandRegistry commands The registry the family is listed from and its segments dispatch through.
 * @param Boolean         labeled  Whether a segment shows its member's label beside the glyph, as an option list does.
 * @return List<ButtonGroupItem> The segments.
 */
@Composable
internal fun familyButtons(
	family: CommandFamily,
	commands: CommandRegistry,
	labeled: Boolean,
): List<ButtonGroupItem> =
	commands.inGroup(family).mapNotNull { member ->
		member.icon?.let { icon ->
			val label = member.rowLabelText() ?: member.id

			ButtonGroupItem(
				icon = icon,
				selected = member.isOn(),
				onClick = { commands.invoke(member.id) },
				contentDescription = label,
				label = label.takeIf { labeled },
			)
		}
	}