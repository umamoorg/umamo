package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.transform.resetSelectedToDefaultForm
import org.umamo.ui.transform.setShownFormsAsDefault

/**
 * Default form commands: making the shape shown the one a mesh or a lattice goes back to, and going back to it.
 *
 * Both act on what the session has selected or open, so neither needs an area to run in.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun defaultFormCommands(
	editorSession: EditorSession?,
	availability: SessionAvailability,
): List<Command> =
	commandTable(
		CommandTable.DefaultForm,
		Command(
			"form.setDefault",
			title = Res.string.cmd_form_set_default,
			availability = availability.showingForms,
			group = CommandFamily.DefaultForm,
			groupLabel = Res.string.cmd_form_set_default_row,
		) {
			editorSession?.setShownFormsAsDefault()
		},
		Command(
			"form.resetToDefault",
			title = Res.string.cmd_form_reset_to_default,
			availability = availability.editingMeshesOrLattices,
			group = CommandFamily.DefaultForm,
			groupLabel = Res.string.cmd_form_reset_to_default_row,
		) {
			editorSession?.resetSelectedToDefaultForm()
		},
	)