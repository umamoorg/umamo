package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.canCopyObjects
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandArgumentAvailability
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
 * need no routing, and only in Object mode, where that selection is what is edited.  Run with an object, as an Outliner
 * row's menu runs them, they act on that one instead.
 *
 * None runs during a gesture, which has yet to put the objects where it shows them.
 *
 * @param EditorSession?        editorSession The open document's session, or null (the commands then no-op).
 * @param SessionAvailability   availability  The shared document-scoped availability tiers.
 * @param EditorClipboard       clipboard     The application's clipboard.
 * @param ScrubCancelController scrubCancel   Says whether a number field is being scrubbed.
 * @param Function?             pasteObjects  Pastes copied objects into the open document (pasteObjectsLauncher), handed
 *   them, the Outliner row Paste was picked on or null to go by the active object, and whether objects can be edited at
 *   the moment it is called; null when no document is open.
 * @return List<Command> The commands to register.
 */
internal fun clipboardCommands(
	editorSession: EditorSession?,
	availability: SessionAvailability,
	clipboard: EditorClipboard,
	scrubCancel: ScrubCancelController,
	pasteObjects: ((held: ClipboardContent.Objects, clickedRow: SelectionTarget?, editsObjects: () -> Boolean) -> Unit)?,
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
	 * Copies the objects a command acts on to the clipboard, in place of what it held.
	 *
	 * @param EditorSession session  The open document's session.
	 * @param Any?          argument What the command was run with.
	 * @return ObjectCopy? What was put there, or null when there is nothing to copy.
	 */
	fun hold(session: EditorSession, argument: Any?): ObjectCopy? {
		val selection = selectionFor(argument, session)
		val objects = session.model.value.objectCopyOf(selection.targets, selection.active) ?: return null
		clipboard.content = ClipboardContent.Objects(objects, session.documentKey)

		return objects
	}

	val whileObjectsAreEdited = CommandAvailability(::editsObjects)
	val withSomethingToCopy =
		CommandArgumentAvailability { argument -> editorSession != null && editorSession.model.value.canCopyObjects(selectionFor(argument, editorSession).targets) }

	return commandTable(
		CommandTable.Clipboard,
		Command(
			"edit.cut",
			title = Res.string.cmd_cut,
			availability = whileObjectsAreEdited,
			availableFor = withSomethingToCopy,
			group = CommandSection.EditClipboard,
		) { argument ->
			val session = editorSession ?: return@Command
			val objects = hold(session, argument) ?: return@Command
			session.cutObjects(objects)
		},
		Command(
			"edit.copy",
			title = Res.string.cmd_copy,
			availability = whileObjectsAreEdited,
			availableFor = withSomethingToCopy,
			group = CommandSection.EditClipboard,
		) { argument ->
			val session = editorSession ?: return@Command
			val objects = hold(session, argument) ?: return@Command
			session.emitNotice("notice.clipboard.copied", arguments = listOf(objects.targets.size.toString()))
		},
		Command(
			"edit.paste",
			title = Res.string.cmd_paste,
			availability = CommandAvailability { pasteObjects != null && editsObjects() && pasteable() != null },
			// A paste goes to a place in the parts tree, which a warp or bone is not, and never picks a parent deformer.
			availableFor = { argument -> argument !is SelectionTarget.Deformer },
			group = CommandSection.EditClipboard,
		) { argument ->
			val held = pasteable() ?: return@Command
			pasteObjects?.invoke(held, argument as? SelectionTarget, ::editsObjects)
		},
	)
}