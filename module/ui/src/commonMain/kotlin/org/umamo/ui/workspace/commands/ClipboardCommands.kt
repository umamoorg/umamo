package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.canCopyObjects
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.resources.*
import org.umamo.ui.transform.cutObjects

/**
 * The clipboard commands, a block of the Edit menu.  They act on the object selection wherever the pointer is, so they
 * need no routing, and only in Object mode, where that selection is what is edited.
 *
 * None runs during a gesture, which has yet to put the objects where it shows them.
 *
 * @param EditorSession?        editorSession The open document's session, or null (the commands then no-op).
 * @param SessionAvailability   availability  The shared document-scoped availability tiers.
 * @param EditorClipboard       clipboard     The application's clipboard.
 * @param ScrubCancelController scrubCancel   Says whether a number field is being scrubbed.
 * @param Function?             pasteObjects  Pastes copied objects into the open document (pasteObjectsLauncher), handed
 *   them and whether objects can be edited at the moment it is called; null when no document is open.
 * @return List<Command> The commands to register.
 */
internal fun clipboardCommands(
	editorSession: EditorSession?,
	availability: SessionAvailability,
	clipboard: EditorClipboard,
	scrubCancel: ScrubCancelController,
	pasteObjects: ((held: ClipboardContent.Objects, editsObjects: () -> Boolean) -> Unit)?,
): List<Command> {
	/**
	 * What Paste would paste into the open document.
	 *
	 * @return ClipboardContent.Objects? The copied objects, or null when there are none or they are another document's.
	 */
	fun pasteable(): ClipboardContent.Objects? = (clipboard.content as? ClipboardContent.Objects)?.takeIf { held -> held.document === editorSession?.documentKey }

	/**
	 * Whether objects can be cut, copied, and pasted now, whatever is selected or held.
	 *
	 * @return Boolean True in Object mode with no gesture running.
	 */
	fun editsObjects(): Boolean = availability.inObjectMode.isAvailable() && !gestureRuns(editorSession, scrubCancel)

	/**
	 * Puts the selected objects on the clipboard, in place of what it held.
	 *
	 * @param EditorSession session The open document's session.
	 * @return ObjectCopy? What was put there, or null when the selection holds nothing to copy.
	 */
	fun holdSelection(session: EditorSession): ObjectCopy? {
		val selection = session.selection.value
		val objects = session.model.value.objectCopyOf(selection.targets, selection.active) ?: return null
		clipboard.content = ClipboardContent.Objects(objects, session.documentKey)

		return objects
	}

	val canCopy = CommandAvailability { editsObjects() && editorSession?.canCopyObjects() == true }

	return commandTable(
		CommandTable.Clipboard,
		Command(
			"edit.cut",
			title = Res.string.cmd_cut,
			availability = canCopy,
			group = CommandSection.EditClipboard,
		) {
			val session = editorSession ?: return@Command
			val objects = holdSelection(session) ?: return@Command
			session.cutObjects(objects)
		},
		Command(
			"edit.copy",
			title = Res.string.cmd_copy,
			availability = canCopy,
			group = CommandSection.EditClipboard,
		) {
			val session = editorSession ?: return@Command
			val objects = holdSelection(session) ?: return@Command
			session.emitNotice("notice.clipboard.copied", arguments = listOf(objects.targets.size.toString()))
		},
		Command(
			"edit.paste",
			title = Res.string.cmd_paste,
			availability = CommandAvailability { pasteObjects != null && editsObjects() && pasteable() != null },
			group = CommandSection.EditClipboard,
		) {
			val held = pasteable() ?: return@Command
			pasteObjects?.invoke(held, ::editsObjects)
		},
	)
}