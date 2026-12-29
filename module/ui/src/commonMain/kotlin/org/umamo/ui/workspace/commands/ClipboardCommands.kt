package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelection
import org.umamo.edit.NoticePlacement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyCopy
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.PastedKeys
import org.umamo.edit.clipboard.canCopyObjects
import org.umamo.edit.clipboard.cutKeys
import org.umamo.edit.clipboard.keyCopyOf
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.pasteKeys
import org.umamo.edit.toSelectionTarget
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandArgumentAvailability
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.CopiedKind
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
 * Builds the Edit menu's clipboard commands (Cut, Copy, and Paste).
 *
 * Dispatches by focus and mode: keyform sheets act on keys, Edit mode handles mesh vertices or whole bones,
 * and Object mode handles selected objects (or an Outliner row argument).  All commands are blocked while a
 * gesture is in flight.
 *
 * @param EditorSession?        editorSession The open document's session, or null when no document is open.
 * @param SessionAvailability   availability  Shared document-scoped availability tiers.
 * @param EditorClipboard       clipboard     Application clipboard.
 * @param ScrubCancelController scrubCancel   Tracks active number-field scrubs.
 * @param CommandRouting        routing       Resolves hovered areas and the operation strip host.
 * @param KeyformSheetViews     keyformSheets Open keyform sheets.
 * @param SourceArtRasters?     art           Open document's source art, or null.
 * @param Function?             pasteObjects  Launcher that pastes copied objects into the open document, or null when no document is open.
 * @param Function?             readCopy      Launcher that reads a copy held by another editor instance, or null when unavailable.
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
	pasteObjects: ((held: ClipboardContent.Objects, clickedRow: SelectionTarget?, areaId: String?, canPaste: () -> Boolean) -> Unit)?,
	readCopy: ((held: ClipboardContent.InFile, onRead: (ClipboardContent) -> Unit) -> Unit)? = null,
): List<Command> {
	/**
	 * Returns true when no document or keyform-sheet gesture is active.
	 *
	 * @return Boolean True when idle.
	 */
	fun noGestureRuns(): Boolean = !gestureRuns(editorSession, scrubCancel) && !keyformSheets.pointerHeld()

	/**
	 * Returns true when objects can be cut, copied, or pasted.
	 *
	 * @return Boolean True in Object mode with no active gesture.
	 */
	fun editsObjects(): Boolean = availability.inObjectMode.isAvailable() && noGestureRuns()

	/**
	 * Returns true when keys can be cut, copied, or pasted.
	 *
	 * @return Boolean True in a key-editing mode with no active gesture.
	 */
	fun editsKeys(): Boolean = availability.canEditKeys.isAvailable() && noGestureRuns()

	/**
	 * Returns the active Edit-mode selection when element clipboard actions apply.
	 *
	 * @param Any? argument Command invocation argument.
	 * @return MeshSelection? The selection, or null when element clipboard actions are unavailable.
	 */
	fun editedElements(argument: Any?): MeshSelection? =
		editorSession?.meshSelection?.value?.takeIf { argument == null && availability.inEditMode.isAvailable() && noGestureRuns() && routing.areaOf(SpaceKind.KeyformSheet) == null }

	/**
	 * Returns true when [kind] can be pasted in the current mode and state.
	 *
	 * @param CopiedKind kind Clipboard content kind.
	 * @return Boolean True when [kind] is accepted now.  Bones are accepted in both Object mode and bone Edit mode.
	 */
	fun takes(kind: CopiedKind): Boolean =
		when (kind) {
			CopiedKind.Objects -> pasteObjects != null && editsObjects()
			CopiedKind.Bones -> pasteObjects != null && (editsObjects() || editedElements(argument = null)?.editsBones == true)
			CopiedKind.Keys -> editsKeys()
			CopiedKind.Vertices -> editedElements(argument = null)?.activeDrawableId != null
		}

	/**
	 * Returns true when [held] can be pasted onto [argument].
	 *
	 * @param ClipboardContent held     Clipboard content.
	 * @param Any?             argument Command invocation argument.
	 * @return Boolean True when pasting is allowed.
	 */
	fun canPasteOn(held: ClipboardContent, argument: Any?): Boolean =
		when (held.kind) {
			CopiedKind.Keys -> editorSession != null && (held.document === editorSession.documentKey || selectionFor(argument, editorSession).targets.isNotEmpty())
			CopiedKind.Vertices -> argument == null
			CopiedKind.Objects, CopiedKind.Bones -> argument == null || availability.inObjectMode.isAvailable()
		}

	/**
	 * Resolves the keys targeted by Cut or Copy, or null when the command targets objects.
	 *
	 * @param Any? argument Command invocation argument.
	 * @return List<Triple<KeyformTrackRef, Parameter, Int>>? The keys, empty when the hovered sheet has no selection, or null for objects.
	 */
	fun keysFor(argument: Any?): List<Triple<KeyformTrackRef, Parameter, Int>>? =
		when (argument) {
			is SheetKeys -> argument.keys
			null -> routing.areaOf(SpaceKind.KeyformSheet)?.let { areaId -> keyformSheets.resolve(areaId)?.selectedTracks().orEmpty() }
			else -> null
		}

	/**
	 * Replaces the clipboard with copied keys.
	 *
	 * @param EditorSession session Open document's session.
	 * @param List          keys    Keys to copy.
	 * @return KeyCopy? The stored copy, or null when nothing could be copied.
	 */
	fun holdKeys(session: EditorSession, keys: List<Triple<KeyformTrackRef, Parameter, Int>>): KeyCopy? {
		val copy = session.model.value.keyCopyOf(keys, session.shownPose, session.selection.value.targets) ?: return null
		clipboard.hold(ClipboardContent.Keys(copy, session.documentKey))

		return copy
	}

	/**
	 * Replaces the clipboard with copied objects.
	 *
	 * @param EditorSession session   Open document's session.
	 * @param Selection     selection Objects to copy, with the active target.
	 * @return ObjectCopy? The stored copy, or null when nothing could be copied.
	 */
	fun holdObjects(session: EditorSession, selection: Selection): ObjectCopy? {
		val objects = session.model.value.objectCopyOf(selection.targets, selection.active) ?: return null
		clipboard.hold(ClipboardContent.Objects(objects, session.documentKey, art ?: SourceArtRasters { null }))

		return objects
	}

	/**
	 * Replaces the clipboard with the active mesh's selected vertices and reports the count.
	 *
	 * @param EditorSession session Open document's session.
	 */
	fun copyVertices(session: EditorSession) {
		val copy = session.copySelectedVertices() ?: return
		clipboard.hold(ClipboardContent.Vertices(copy, session.documentKey))
		session.emitNotice("notice.clipboard.copiedVertices", arguments = listOf(copy.vertices.size.toString()))
	}

	/**
	 * Replaces the clipboard with edited bones whose head and tail are both selected, or emits a notice if none qualify.
	 *
	 * @param EditorSession session Open document's session.
	 */
	fun copyBones(session: EditorSession) {
		val edited = session.meshSelection.value
		val objects = holdObjects(session, Selection(edited.wholeBoneIds.mapTo(LinkedHashSet()) { boneId -> SelectionTarget.Deformer(boneId) }, edited.activeOwner?.toSelectionTarget()))

		if (objects == null) {
			session.emitNotice("notice.edit.boneCopyNeedsWhole", NoticePlacement.NearCursor)
		} else {
			session.emitNotice("notice.clipboard.copied", arguments = listOf(objects.targets.size.toString()))
		}
	}

	/**
	 * Pastes [held] into [session].
	 *
	 * @param EditorSession    session     Open document's session.
	 * @param ClipboardContent held        Clipboard content to paste.
	 * @param Selection?       clicked     Outliner row selection Paste was invoked on, or null.
	 * @param String?          stripAreaId Area hosting the operation strip, or null.
	 * @param String?          sheetAreaId Keyform sheet area under the pointer, or null.
	 */
	fun paste(session: EditorSession, held: ClipboardContent, clicked: Selection?, stripAreaId: String?, sheetAreaId: String?) {
		when (held) {
			is ClipboardContent.Keys -> {
				/**
				 * Reports pasted keys and reveals them in the keyform sheet.
				 *
				 * @param PastedKeys pasted The paste result.
				 */
				fun show(pasted: PastedKeys) {
					session.reportKeysPasted(pasted)
					keyformSheets.reveal(sheetAreaId, pasted.landed.mapTo(LinkedHashSet()) { (track, parameter, keyIndex) -> sheetKeyRefOf(track, parameter, keyIndex) })
				}

				show(session.pasteKeys(held.keys, ::sheetKeyRefOf, clicked?.targets.orEmpty(), stripAreaId, held.document !== session.documentKey, ::show))
			}

			is ClipboardContent.Objects -> {
				pasteObjects?.invoke(held, clicked?.active, stripAreaId) { takes(held.kind) }
			}

			is ClipboardContent.Vertices -> {
				session.pasteVertices(held.vertices, held.document !== session.documentKey, stripAreaId)
			}

			is ClipboardContent.InFile -> {
				// Capture the target now because the selection may change before the cross-editor read completes.
				val target = clicked ?: session.selection.value

				readCopy?.invoke(held) { copied ->
					if (takes(copied.kind) && canPasteOn(copied, clicked)) {
						paste(session, copied, target, stripAreaId, sheetAreaId)
					} else {
						session.emitNotice("notice.clipboard.superseded")
					}
				}
			}
		}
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
			val edited = editedElements(argument)

			when {
				edited == null -> withSomethingToCut.isAvailableFor(argument)

				// Whole-bone selection is checked by copyBones, matching Duplicate.
				edited.editsBones -> true

				else -> edited.editsMeshes && edited.activeOwner?.let(edited::elementsOf).orEmpty().isNotEmpty()
			}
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
				holdObjects(session, selectionFor(argument, session))?.let { objects -> session.cutObjects(objects) }

				return@Command
			}

			val copy = holdKeys(session, keys) ?: return@Command
			val cutCount = session.cutKeys(keys, keys.mapTo(HashSet()) { (track, parameter, keyIndex) -> sheetKeyRefOf(track, parameter, keyIndex) })

			// Tracks with missing forms cannot be cut, matching Delete.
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
				if (session.meshSelection.value.editsBones) {
					copyBones(session)
				} else {
					copyVertices(session)
				}

				return@Command
			}

			val keys = keysFor(argument)

			if (keys == null) {
				holdObjects(session, selectionFor(argument, session))?.let { objects -> session.emitNotice("notice.clipboard.copied", arguments = listOf(objects.targets.size.toString())) }
			} else {
				holdKeys(session, keys)?.let { copy -> session.emitNotice("notice.clipboard.copiedKeys", arguments = listOf(copy.count.toString())) }
			}
		},
		Command(
			"edit.paste",
			title = Res.string.cmd_paste,
			availability =
				CommandAvailability { clipboard.content?.let { held -> takes(held.kind) } == true },
			availableFor =
				CommandArgumentAvailability { argument ->
					clipboard.content?.let { held -> canPasteOn(held, argument) } ?: true
				},
			group = CommandSection.EditClipboard,
		) { argument ->
			val session = editorSession ?: return@Command
			val held = clipboard.content ?: return@Command

			paste(session, held, argument as? Selection, routing.operationStripArea(), routing.areaOf(SpaceKind.KeyformSheet))
		},
	)
}