package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.property.setSourceLayerDisplay
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*

/**
 * Document display commands, stored as undoable document state because source formats author them.
 *
 * The toggle records authored intent and stays available even when the renderer cannot display every
 * drawable from source artwork yet.
 *
 * @param EditorSession?      editorSession The open document's session, or null (the command then no-ops).
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun displayCommands(editorSession: EditorSession?, availability: SessionAvailability): List<Command> =
	commandTable(
		CommandTable.Display,
		Command(
			"document.toggleSourceArtworkDisplay",
			title = Res.string.cmd_document_toggle_source_artwork,
			availability = availability.hasDocument,
		) {
			editorSession?.let { session ->
				session.setSourceLayerDisplay(!session.model.value.rendersFromSourceLayers)
			}
		},
	)