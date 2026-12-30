package org.umamo.ui.workspace.commands

import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.EditorSession
import org.umamo.edit.PieMenuKind
import org.umamo.edit.Selection
import org.umamo.edit.structure.clearParentTargets
import org.umamo.edit.structure.deletionTargets
import org.umamo.edit.structure.setParentTargets
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.bindTargets
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandArgumentAvailability
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.transform.bindSelectionToBones
import org.umamo.ui.transform.deleteSelectionKeepingRest
import org.umamo.ui.transform.deleteTargetsKeepingRest
import org.umamo.ui.transform.setParentKeepingRest

/**
 * Registers object-structure commands: Delete, Parent pie, Set Parent, bone binding, and Clear Parent.  Each keeps
 * affected items at their rest positions.
 *
 * @param EditorSession? editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting routing       The hovered-area resolver, read at dispatch for the area a strip shows in.
 * @return List<Command> The commands to register.
 */
internal fun structureCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
): List<Command> {
	/**
	 * Puts the selection under the active deformer.
	 */
	fun setParent() {
		editorSession?.let { session -> session.setParentTargets()?.let { targets -> session.setParentKeepingRest(targets, routing.operationStripArea()) } }
	}

	/**
	 * A command that binds the selected drawables to the selected bones and warps.
	 *
	 * @param String         id     The command's id.
	 * @param StringResource title  The command's title.
	 * @param StringResource row    Its label among the family's rows.
	 * @param BindMethod     method How the weights are worked out.
	 * @return Command The command.
	 */
	fun bind(id: String, title: StringResource, row: StringResource, method: BindMethod): Command =
		Command(
			id,
			title = title,
			availability = CommandAvailability { editorSession?.bindTargets() != null },
			group = CommandSection.ParentSet,
			groupLabel = row,
		) {
			editorSession?.bindSelectionToBones(method, routing.operationStripArea())
			editorSession?.closePieMenu()
		}

	return commandTable(
		CommandTable.Structure,
		Command(
			"object.delete",
			title = Res.string.cmd_object_delete,
			// The chord deletes the selection, in Object mode and never a part.  A list row names what it deletes, so it
			// deletes in any mode, and a part it names is ungrouped.
			availableFor = CommandArgumentAvailability { argument -> if (argument is Selection) !argument.isEmpty else editorSession?.deletionTargets() != null },
		) { argument ->
			if (argument is Selection) {
				editorSession?.deleteTargetsKeepingRest(argument.targets, cascade = false)
			} else {
				editorSession?.deleteSelectionKeepingRest()
			}
		},
		// Art selected with a bone can go under it or be bound to it, so the pie offers both.  For any other selection this
		// is Set Parent.
		Command(
			"object.parent",
			title = Res.string.cmd_object_parent,
			availability = CommandAvailability { editorSession?.let { session -> session.setParentTargets() != null || session.bindTargets()?.hasBone == true } == true },
		) {
			if (editorSession?.bindTargets()?.hasBone == true) {
				editorSession.openPieMenu(PieMenuKind.Parent)
			} else {
				setParent()
			}
		},
		// Each of these is a model edit that needs no area to run; the area it takes is where its operation settings
		// strip shows, since the menu or the palette may have been opened over a panel.
		Command(
			"object.setParent",
			title = Res.string.cmd_object_set_parent,
			availability = CommandAvailability { editorSession?.setParentTargets() != null },
			group = CommandSection.ParentSet,
		) {
			setParent()
			editorSession?.closePieMenu()
		},
		bind("object.bindAutomatic", Res.string.cmd_object_bind_automatic, Res.string.cmd_object_bind_automatic_row, BindMethod.Automatic),
		bind("object.bindEnvelope", Res.string.cmd_object_bind_envelope, Res.string.cmd_object_bind_envelope_row, BindMethod.Envelope),
		bind("object.bindEmpty", Res.string.cmd_object_bind_empty, Res.string.cmd_object_bind_empty_row, BindMethod.EmptyGroups),
		Command(
			"object.clearParent",
			title = Res.string.cmd_object_clear_parent,
			availability = CommandAvailability { editorSession?.clearParentTargets() != null },
			group = CommandSection.ParentClear,
		) {
			editorSession?.let { session -> session.clearParentTargets()?.let { targets -> session.setParentKeepingRest(targets, routing.operationStripArea()) } }
		},
	)
}