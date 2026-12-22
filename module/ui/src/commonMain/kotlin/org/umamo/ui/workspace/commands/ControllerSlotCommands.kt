package org.umamo.ui.workspace.commands

import org.umamo.edit.CONTROLLER_SLOT_COUNT
import org.umamo.edit.EditorSession
import org.umamo.edit.controllerValueOf
import org.umamo.edit.nudgedValueOf
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandInput
import org.umamo.ui.action.CommandTable
import org.umamo.ui.action.ControllerInput
import org.umamo.ui.model.LiveParamsHandle
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_controller_slot

/**
 * The controller slots, a command apiece: what a knob or slider bound to a slot on the keybindings page drives.  Each
 * move previews every parameter on the slot at the value the control's position gives it ([controllerValueOf]), each
 * turn of an endless encoder previews them from where they are ([nudgedValueOf]), and the control coming to rest
 * commits the parameters it moved as one undo step, as a slider's drag does.  None applies while Edit mode pins the pose,
 * so there a knob is no command at all and ends nothing that a command would, such as a bone being extruded.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param LiveParamsHandle?   liveParams    The pose seam, or null with no posable document.
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun controllerSlotCommands(editorSession: EditorSession?, liveParams: LiveParamsHandle?, availability: SessionAvailability): List<Command> {
	// The parameters each slot's moves have previewed since its control last came to rest.
	val moved = HashMap<Int, MutableSet<ParameterId>>()

	/**
	 * Previews every parameter on [slot] at the value [valueOf] gives it, and notes it as moved.
	 *
	 * @param Int      slot    The slot.
	 * @param Function valueOf The value for a parameter, given its value now.
	 */
	fun previewSlot(slot: Int, valueOf: (Parameter, Float) -> Float) {
		val session = editorSession ?: return
		val pose = liveParams ?: return
		val slots = session.controllerSlots.value
		val onSlot = session.model.value.parameters.filter { parameter -> slots[parameter.id] == slot }

		for (parameter in onSlot) {
			pose.preview(parameter.id, valueOf(parameter, pose.values[parameter.id] ?: parameter.default))
		}

		moved.getOrPut(slot) { LinkedHashSet() }.addAll(onSlot.map { parameter -> parameter.id })
	}

	/**
	 * Previews every parameter on [slot] at the value [position] gives it.
	 *
	 * @param Int   slot     The slot.
	 * @param Float position Where the control stands.
	 */
	fun move(slot: Int, position: Float) {
		previewSlot(slot) { parameter, _ -> controllerValueOf(parameter, position) }
	}

	/**
	 * Previews every parameter on [slot] turned by [amount] from its value now.
	 *
	 * @param Int   slot   The slot.
	 * @param Float amount How far the encoder turned, as a share of each parameter's range.
	 */
	fun nudge(slot: Int, amount: Float) {
		previewSlot(slot) { parameter, current -> nudgedValueOf(parameter, current, amount) }
	}

	/**
	 * Commits what [slot]'s moves previewed as one undo step.
	 *
	 * @param Int slot The slot whose control came to rest.
	 */
	fun rest(slot: Int) {
		val previewed = moved.remove(slot)?.takeIf { parameterIds -> parameterIds.isNotEmpty() } ?: return

		liveParams?.commit(previewed)
	}

	/**
	 * The command a control bound to [slot] drives.
	 *
	 * @param Int slot The slot, 1 to [CONTROLLER_SLOT_COUNT].
	 * @return Command The command.
	 */
	fun slotCommand(slot: Int): Command =
		Command(
			"controller.slot.$slot",
			title = Res.string.cmd_controller_slot,
			labelArguments = listOf(slot),
			availability = availability.poseUnpinned,
			availableFor = { argument -> argument is ControllerInput },
			needsArgument = true,
			input = CommandInput.Value,
		) { argument ->
			when (argument) {
				is ControllerInput.Move -> {
					move(slot, argument.position)
				}

				is ControllerInput.Nudge -> {
					nudge(slot, argument.amount)
				}

				ControllerInput.End -> {
					rest(slot)
				}

				else -> {}
			}
		}

	return commandTable(CommandTable.ControllerSlot, *(1..CONTROLLER_SLOT_COUNT).map { slot -> slotCommand(slot) }.toTypedArray())
}