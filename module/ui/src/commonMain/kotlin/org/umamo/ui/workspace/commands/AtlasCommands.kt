package org.umamo.ui.workspace.commands

import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*

/**
 * The document's atlas commands: operations on the packed texture pages themselves.
 *
 * The repack handler is resolved at dispatch time; a null handler makes dispatch a no-op behind
 * the availability gate.  The handler receives the area hosting the operation settings strip
 * ([CommandRouting.operationStripArea]).
 *
 * @param SessionAvailability availability The shared document-scoped availability tiers.
 * @param CommandRouting      routing      The hovered-area resolver, read at dispatch.
 * @param Function?           repack       Launches the repack orchestration over the given area, or null
 *                                         when the shell has none to offer.
 * @return List<Command> The commands to register.
 */
internal fun atlasCommands(
	availability: SessionAvailability,
	routing: CommandRouting,
	repack: ((String?) -> Unit)?,
): List<Command> =
	commandTable(
		CommandTable.Atlas,
		Command(
			"document.repackAtlas",
			title = Res.string.cmd_document_repack_atlas,
			availability = availability.canRepackAtlas,
		) {
			repack?.invoke(routing.operationStripArea())
		},
	)