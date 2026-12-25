package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.structure.clearParentTargets
import org.umamo.edit.structure.deletionTargets
import org.umamo.edit.structure.setParentTargets
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.transform.deleteSelectionKeepingRest
import org.umamo.ui.transform.setParentKeepingRest

/**
 * The commands that change what the rig is made of from the object selection: Delete, which removes the selected
 * drawables and unwraps the selected warps and bones, and the Parent family, which puts the selection under the
 * active deformer or under none.  Each keeps what it re-homes where it rests.
 *
 * @param EditorSession? editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting routing       The hovered-area resolver, read at dispatch for the area a strip shows in.
 * @return List<Command> The commands to register.
 */
internal fun structureCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
): List<Command> =
	commandTable(
		CommandTable.Structure,
		Command(
			"object.delete",
			title = Res.string.cmd_object_delete,
			availability = CommandAvailability { editorSession?.deletionTargets() != null },
		) {
			editorSession?.deleteSelectionKeepingRest()
		},
		// A re-parent is a model edit that needs no area to run; the area it takes is where its operation settings
		// strip shows, since the menu or the palette may have been opened over a panel.
		Command(
			"object.setParent",
			title = Res.string.cmd_object_set_parent,
			availability = CommandAvailability { editorSession?.setParentTargets() != null },
			group = CommandFamily.Parent,
		) {
			editorSession?.let { session -> session.setParentTargets()?.let { targets -> session.setParentKeepingRest(targets, routing.operationStripArea()) } }
		},
		Command(
			"object.clearParent",
			title = Res.string.cmd_object_clear_parent,
			availability = CommandAvailability { editorSession?.clearParentTargets() != null },
			group = CommandFamily.Parent,
		) {
			editorSession?.let { session -> session.clearParentTargets()?.let { targets -> session.setParentKeepingRest(targets, routing.operationStripArea()) } }
		},
	)