package org.umamo.ui.workspace.commands

import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.CONTROLLER_SLOT_COUNT
import org.umamo.edit.EditorSession
import org.umamo.edit.ParameterControl
import org.umamo.edit.parameter.resolvedLinks
import org.umamo.edit.parameter.setParameterRepeat
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*

/**
 * The commands a parameter's context menu lists: Toggle Repeat, the control the row shows, and the controller slot the
 * parameter follows.  Each runs with the parameter the menu was opened on as its argument and says so
 * (needsArgument), so it grays by that parameter and is never offered where nothing aims it: the palette, a chord, the
 * keybindings list.  Toggle Repeat is a document edit rather than a pose write, so it runs in Edit mode as a range edit
 * does; a control and a slot are the session's alone, so picking one is no undo step and no change to the document.
 * A pair's control commands run with its horizontal member, the one its row keys on; a slot is each axis's own.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun parameterCommands(editorSession: EditorSession?, availability: SessionAvailability): List<Command> {
	/**
	 * The parameter a row runs with, when there is a document holding it.
	 *
	 * @param Any? argument The row's argument.
	 * @return Parameter? The parameter, or null.
	 */
	fun parameterOf(argument: Any?): Parameter? {
		val id = argument as? ParameterId ?: return null

		return editorSession?.model?.value?.parameters?.firstOrNull { parameter -> parameter.id == id }
	}

	/**
	 * The parameter a single row's control runs with: a parameter in the document that is not a member of a resolved
	 * link, which the panel shows as a slider row.  A flat parameter counts.
	 *
	 * @param Any? argument The row's argument.
	 * @return ParameterId? The parameter, or null.
	 */
	fun ownRowOf(argument: Any?): ParameterId? {
		val parameterId = argument as? ParameterId ?: return null
		val model = editorSession?.model?.value ?: return null

		if (model.parameters.none { parameter -> parameter.id == parameterId }) {
			return null
		}

		return parameterId.takeIf { model.resolvedLinks().none { link -> link.horizontal == parameterId || link.vertical == parameterId } }
	}

	/**
	 * The member a pair's control runs with: the horizontal of a resolved link, which the panel shows as a pad keyed
	 * on that member.
	 *
	 * @param Any? argument The row's argument.
	 * @return ParameterId? The pair's horizontal member, or null.
	 */
	fun pairOf(argument: Any?): ParameterId? {
		val parameterId = argument as? ParameterId ?: return null

		return parameterId.takeIf { editorSession?.model?.value?.resolvedLinks().orEmpty().any { link -> link.horizontal == parameterId } }
	}

	/**
	 * One member of a control family: it sets [control] on the parameter or pair it runs with, and is the one in
	 * effect while that is the control it shows.
	 *
	 * Untitled: nothing shows one under a title, only its family's menu under the row label.
	 *
	 * @param String            id       The command's id.
	 * @param StringResource    label    The label of the command's row in its family.
	 * @param CommandFamily     family   The family it is a member of.
	 * @param ParameterControl? control  The control it sets, or null to follow the preference.
	 * @param Function          targetOf The parameter a row runs it with, or null where it does not apply.
	 * @return Command The command.
	 */
	fun controlCommand(id: String, label: StringResource, family: CommandFamily, control: ParameterControl?, targetOf: (Any?) -> ParameterId?): Command =
		Command(
			id,
			title = null,
			availability = availability.hasDocument,
			availableFor = { argument -> targetOf(argument) != null },
			needsArgument = true,
			group = family,
			groupLabel = label,
			stateFor = { argument -> targetOf(argument)?.let { target -> editorSession?.parameterControls?.value?.get(target) == control } == true },
		) { argument ->
			targetOf(argument)?.let { target -> editorSession?.setParameterControl(target, control) }
		}

	/**
	 * One member of the Controller Slot family: it puts the parameter it runs with on [slot], and is the one in effect
	 * while that is the slot the parameter follows.
	 *
	 * Untitled, like a control command: only its family's menu shows it.
	 *
	 * @param String         id    The command's id.
	 * @param StringResource label The label of the command's row in its family.
	 * @param Int?           slot  The slot it puts the parameter on, or null for none.
	 * @return Command The command.
	 */
	fun slotCommand(id: String, label: StringResource, slot: Int?): Command =
		Command(
			id,
			title = null,
			availability = availability.hasDocument,
			availableFor = { argument -> parameterOf(argument) != null },
			needsArgument = true,
			group = CommandFamily.ControllerSlot,
			groupLabel = label,
			labelArguments = listOfNotNull(slot),
			stateFor = { argument -> parameterOf(argument)?.let { parameter -> editorSession?.controllerSlots?.value?.get(parameter.id) == slot } == true },
		) { argument ->
			parameterOf(argument)?.let { parameter -> editorSession?.setControllerSlot(parameter.id, slot) }
		}

	val slotCommands =
		listOf(slotCommand("parameter.controllerSlot.none", Res.string.menu_controller_slot_none, null)) +
			(1..CONTROLLER_SLOT_COUNT).map { slot -> slotCommand("parameter.controllerSlot.$slot", Res.string.menu_controller_slot, slot) }

	return commandTable(
		CommandTable.Parameter,
		Command(
			"parameter.toggleRepeat",
			title = Res.string.cmd_parameter_toggle_repeat,
			availability = availability.hasDocument,
			availableFor = { argument -> parameterOf(argument) != null },
			needsArgument = true,
		) { argument ->
			parameterOf(argument)?.let { parameter -> editorSession?.setParameterRepeat(parameter.id, !parameter.repeat) }
		},
		controlCommand("parameter.control.follow", Res.string.menu_parameter_control_follow, CommandFamily.ParameterControl, null, ::ownRowOf),
		controlCommand("parameter.control.slider", Res.string.menu_parameter_control_slider, CommandFamily.ParameterControl, ParameterControl.Slider, ::ownRowOf),
		controlCommand("parameter.control.dial", Res.string.menu_parameter_control_dial, CommandFamily.ParameterControl, ParameterControl.Dial, ::ownRowOf),
		controlCommand("parameter.pairControl.follow", Res.string.menu_parameter_control_follow, CommandFamily.PairControl, null, ::pairOf),
		controlCommand("parameter.pairControl.pad", Res.string.menu_parameter_pair_control_pad, CommandFamily.PairControl, ParameterControl.Slider, ::pairOf),
		controlCommand("parameter.pairControl.dials", Res.string.menu_parameter_pair_control_dials, CommandFamily.PairControl, ParameterControl.Dial, ::pairOf),
		*slotCommands.toTypedArray(),
	)
}