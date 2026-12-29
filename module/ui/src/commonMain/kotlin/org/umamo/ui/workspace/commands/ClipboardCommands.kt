package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyCopy
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.PastedKeys
import org.umamo.edit.clipboard.canCopyObjects
import org.umamo.edit.clipboard.cutKeys
import org.umamo.edit.clipboard.hasIndicesOf
import org.umamo.edit.clipboard.keyCopyOf
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.pasteKeys
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.meshOf
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandArgumentAvailability
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.resources.*
import org.umamo.ui.transform.copySelectedVertices
import org.umamo.ui.transform.cutObjects
import org.umamo.ui.transform.pasteVertices
import org.umamo.ui.transform.reportKeysPasted
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import org.umamo.ui.workspace.spaces.keyformsheet.SheetKeys
import org.umamo.ui.workspace.spaces.keyformsheet.sheetKeyRefOf

/**
 * The clipboard commands, a block of the Edit menu.
 *
 * Over a keyform sheet, Cut and Copy act on the selected keys, in the modes that edit keys.  Anywhere else they act on
 * the selected objects, in Object mode alone, where those are what is edited.  A menu opened on something runs them with
 * it: the objects of an Outliner row's menu (a [Selection] with the row as the active one), or the keys of a sheet's
 * mark ([SheetKeys]).
 *
 * In Edit mode over meshes, Copy and Paste act on the active mesh's vertices, except over a keyform sheet or on an
 * Outliner row.  Cut does not apply there, since vertices cannot be deleted.
 *
 * Outside Edit mode, Paste goes by what was copied, wherever the pointer is.  Keys from another document go to the
 * selected objects, or to the ones Paste is picked on, so there it needs one.  Pasted keys are scrolled to in the keyform
 * sheet.
 *
 * None runs during a gesture, which has yet to put what it moves where it shows it.
 *
 * @param EditorSession?        editorSession The open document's session, or null (the commands then no-op).
 * @param SessionAvailability   availability  The shared document-scoped availability tiers.
 * @param EditorClipboard       clipboard     The application's clipboard.
 * @param ScrubCancelController scrubCancel   Says whether a number field is being scrubbed.
 * @param CommandRouting        routing       Says whether the pointer is over a keyform sheet, and where a paste of keys shows
 *   its settings.
 * @param KeyformSheetViews     keyformSheets The open keyform sheets.
 * @param SourceArtRasters?     art           The open document's art, or null when it keeps none.
 * @param Function?             pasteObjects  Pastes copied objects into the open document (pasteObjectsLauncher), handed
 *   them, the Outliner row Paste was picked on or null to go by the active object, the area to show the paste's settings
 *   in or null for none, and whether objects can be edited at the moment it is called; null when no document is open.
 * @return List<Command> The commands to register.
 */
internal fun clipboardCommands(
	editorSession: EditorSession?,
	availability: SessionAvailability,
	clipboard: EditorClipboard,
	scrubCancel: ScrubCancelController,
	routing: CommandRouting,
	keyformSheets: KeyformSheetViews,
	art: SourceArtRasters?,
	pasteObjects: ((held: ClipboardContent.Objects, clickedRow: SelectionTarget?, areaId: String?, editsObjects: () -> Boolean) -> Unit)?,
): List<Command> {
	/**
	 * Whether no gesture is running, over the document or in a keyform sheet.
	 *
	 * @return Boolean True while none is.
	 */
	fun noGestureRuns(): Boolean = !gestureRuns(editorSession, scrubCancel) && !keyformSheets.pointerHeld()

	/**
	 * Whether objects can be cut, copied, and pasted now, whatever is selected or held.
	 *
	 * @return Boolean True in Object mode with no gesture running.
	 */
	fun editsObjects(): Boolean = availability.inObjectMode.isAvailable() && noGestureRuns()

	/**
	 * Whether keys can be cut, copied, and pasted now, whatever is selected or held.
	 *
	 * @return Boolean True in a mode that edits keys with no gesture running.
	 */
	fun editsKeys(): Boolean = availability.canEditKeys.isAvailable() && noGestureRuns()

	/**
	 * Whether vertices can be copied and pasted now, whatever is selected or held.
	 *
	 * @param Any? argument What the command is run with.
	 * @return Boolean True in Edit mode over meshes with no gesture running, away from what stands for keys or objects.
	 */
	fun editsVertices(argument: Any?): Boolean =
		argument == null && availability.inEditMode.isAvailable() && editorSession?.meshSelection?.value?.editsMeshes == true && noGestureRuns() && routing.areaOf(SpaceKind.KeyformSheet) == null

	/**
	 * Whether the active mesh is the one some vertices were copied from, and still has them where they were in it.
	 *
	 * @param ClipboardContent.Vertices held The copied vertices.
	 * @return Boolean True when they can be pasted into it.
	 */
	fun isTheirMeshActive(held: ClipboardContent.Vertices): Boolean {
		val session = editorSession?.takeIf { live -> live.documentKey === held.document } ?: return false
		val activeMesh = session.meshSelection.value.activeDrawableId?.takeIf { active -> active == held.vertices.drawableId }?.let(session.model.value::meshOf)

		return activeMesh != null && held.vertices.hasIndicesOf(activeMesh)
	}

	/**
	 * The keys Cut and Copy act on.
	 *
	 * @param Any? argument What the command was run with.
	 * @return List<Triple<KeyformTrackRef, Parameter, Int>>? The keys, none when the sheet under the pointer has none
	 *   selected, or null when the command acts on objects.
	 */
	fun keysFor(argument: Any?): List<Triple<KeyformTrackRef, Parameter, Int>>? =
		when (argument) {
			is SheetKeys -> argument.keys
			null -> routing.areaOf(SpaceKind.KeyformSheet)?.let { areaId -> keyformSheets.resolve(areaId)?.selectedTracks().orEmpty() }
			else -> null
		}

	/**
	 * Copies keys to the clipboard, in place of what it held.
	 *
	 * @param EditorSession session The open document's session.
	 * @param List          keys    The keys.
	 * @return KeyCopy? What was put there, or null when there is nothing to copy.
	 */
	fun holdKeys(session: EditorSession, keys: List<Triple<KeyformTrackRef, Parameter, Int>>): KeyCopy? {
		val copy = session.model.value.keyCopyOf(keys, session.shownPose, session.selection.value.targets) ?: return null
		clipboard.content = ClipboardContent.Keys(copy, session.documentKey)

		return copy
	}

	/**
	 * Copies the objects a command acts on to the clipboard, in place of what it held.
	 *
	 * @param EditorSession session  The open document's session.
	 * @param Any?          argument What the command was run with.
	 * @return ObjectCopy? What was put there, or null when there is nothing to copy.
	 */
	fun holdObjects(session: EditorSession, argument: Any?): ObjectCopy? {
		val selection = selectionFor(argument, session)
		val objects = session.model.value.objectCopyOf(selection.targets, selection.active) ?: return null
		clipboard.content = ClipboardContent.Objects(objects, session.documentKey, art ?: SourceArtRasters { null })

		return objects
	}

	/**
	 * Copies the active mesh's selected vertices to the clipboard, in place of what it held, and says how many.
	 *
	 * @param EditorSession session The open document's session.
	 */
	fun copyVertices(session: EditorSession) {
		val copy = session.copySelectedVertices() ?: return
		clipboard.content = ClipboardContent.Vertices(copy, session.documentKey)
		session.emitNotice("notice.clipboard.copiedVertices", arguments = listOf(copy.vertices.size.toString()))
	}

	val withSomethingToCut =
		CommandArgumentAvailability { argument ->
			val keys = keysFor(argument)

			when {
				editorSession == null -> false
				keys != null -> editsKeys() && keys.isNotEmpty()
				else -> editsObjects() && editorSession.model.value.canCopyObjects(selectionFor(argument, editorSession).targets)
			}
		}
	val withSomethingToCopy =
		CommandArgumentAvailability { argument ->
			val hasVertices = editorSession?.meshSelection?.value?.let { elements -> elements.activeOwner?.let(elements::elementsOf) }.orEmpty().isNotEmpty()

			withSomethingToCut.isAvailableFor(argument) || (hasVertices && editsVertices(argument))
		}

	return commandTable(
		CommandTable.Clipboard,
		Command(
			"edit.cut",
			title = Res.string.cmd_cut,
			availableFor = withSomethingToCut,
			group = CommandSection.EditClipboard,
		) { argument ->
			val session = editorSession ?: return@Command
			val keys = keysFor(argument)

			if (keys == null) {
				holdObjects(session, argument)?.let { objects -> session.cutObjects(objects) }

				return@Command
			}

			val copy = holdKeys(session, keys) ?: return@Command
			val cutCount = session.cutKeys(keys, keys.mapTo(HashSet()) { (track, parameter, keyIndex) -> sheetKeyRefOf(track, parameter, keyIndex) })

			// Nothing goes from a track with forms missing, which Delete leaves too.
			if (cutCount == 0) {
				session.emitNotice("notice.clipboard.copiedKeys", arguments = listOf(copy.count.toString()))
			} else {
				session.emitNotice("notice.clipboard.cutKeys", arguments = listOf(cutCount.toString()))
			}
		},
		Command(
			"edit.copy",
			title = Res.string.cmd_copy,
			availableFor = withSomethingToCopy,
			group = CommandSection.EditClipboard,
		) { argument ->
			val session = editorSession ?: return@Command

			if (session.mode.value == EditorMode.Edit) {
				copyVertices(session)

				return@Command
			}

			val keys = keysFor(argument)

			if (keys == null) {
				holdObjects(session, argument)?.let { objects -> session.emitNotice("notice.clipboard.copied", arguments = listOf(objects.targets.size.toString())) }
			} else {
				holdKeys(session, keys)?.let { copy -> session.emitNotice("notice.clipboard.copiedKeys", arguments = listOf(copy.count.toString())) }
			}
		},
		Command(
			"edit.paste",
			title = Res.string.cmd_paste,
			availability =
				CommandAvailability {
					when (clipboard.content) {
						is ClipboardContent.Keys -> editsKeys()
						is ClipboardContent.Objects -> pasteObjects != null && editsObjects()
						is ClipboardContent.Vertices -> editsVertices(argument = null)
						null -> false
					}
				},
			availableFor =
				CommandArgumentAvailability { argument ->
					when (val held = clipboard.content) {
						is ClipboardContent.Keys -> editorSession != null && (held.document === editorSession.documentKey || selectionFor(argument, editorSession).targets.isNotEmpty())
						is ClipboardContent.Vertices -> argument == null && isTheirMeshActive(held)
						is ClipboardContent.Objects, null -> true
					}
				},
			group = CommandSection.EditClipboard,
		) { argument ->
			val clicked = argument as? Selection

			when (val held = clipboard.content) {
				is ClipboardContent.Keys -> {
					val session = editorSession ?: return@Command
					val sheetAreaId = routing.areaOf(SpaceKind.KeyformSheet)

					/**
					 * Says what a paste did, and scrolls to the keys it made.
					 *
					 * @param PastedKeys pasted The paste, or the one a changed row of the strip made in its place.
					 */
					fun show(pasted: PastedKeys) {
						session.reportKeysPasted(pasted)
						keyformSheets.reveal(sheetAreaId, pasted.landed.mapTo(LinkedHashSet()) { (track, parameter, keyIndex) -> sheetKeyRefOf(track, parameter, keyIndex) })
					}

					show(session.pasteKeys(held.keys, ::sheetKeyRefOf, clicked?.targets.orEmpty(), routing.operationStripArea(), held.document !== session.documentKey, ::show))
				}

				is ClipboardContent.Objects -> {
					pasteObjects?.invoke(held, clicked?.active, routing.operationStripArea(), ::editsObjects)
				}

				is ClipboardContent.Vertices -> {
					editorSession?.pasteVertices(held.vertices)
				}

				null -> {}
			}
		},
	)
}