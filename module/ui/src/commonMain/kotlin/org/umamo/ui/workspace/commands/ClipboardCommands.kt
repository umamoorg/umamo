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
 * The clipboard commands, a block of the Edit menu.
 *
 * Over a keyform sheet, Cut and Copy act on the selected keys, in the modes that edit keys.  Anywhere else they act on
 * the selected objects, in Object mode alone, where those are what is edited.  A menu opened on something runs them with
 * it: the objects of an Outliner row's menu (a [Selection] with the row as the active one), or the keys of a sheet's
 * mark ([SheetKeys]).
 *
 * In Edit mode over meshes, Copy takes the active mesh's vertices and Paste puts them into the active mesh, whichever
 * they are from.  Over bones, Copy takes the ones with head and tail selected, as the objects they are, and Paste takes
 * objects that are all bones and has them join the ones being edited.  Neither applies over a keyform sheet or on an
 * Outliner row there, and Cut not at all, since vertices and bones cannot be deleted in Edit mode.
 *
 * Outside Edit mode, Paste goes by what was copied, wherever the pointer is.  Keys from another document go to the
 * selected objects, or to the ones Paste is picked on, so there it needs one.  Pasted keys are scrolled to in the keyform
 * sheet.  Something copied in another running editor is read first, and then pasted if that is still allowed.
 *
 * None runs during a gesture, which has yet to put what it moves where it shows it.
 *
 * @param EditorSession?        editorSession The open document's session, or null (the commands then no-op).
 * @param SessionAvailability   availability  The shared document-scoped availability tiers.
 * @param EditorClipboard       clipboard     The application's clipboard.
 * @param ScrubCancelController scrubCancel   Says whether a number field is being scrubbed.
 * @param CommandRouting        routing       Says whether the pointer is over a keyform sheet, and where a paste shows its
 *   settings.
 * @param KeyformSheetViews     keyformSheets The open keyform sheets.
 * @param SourceArtRasters?     art           The open document's art, or null when it keeps none.
 * @param Function?             pasteObjects  Pastes copied objects into the open document (pasteObjectsLauncher), handed
 *   them, the Outliner row Paste was picked on or null to go by the active object, the area to show the paste's settings
 *   in or null for none, and whether they can still be pasted at the moment it is called; null when no document is open.
 * @param Function?             readCopy      Reads what another running editor copied (readCopyLauncher), handed that and
 *   what to do with it once it is read; null when no document is open, or for an editor that shares no clipboard.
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
	 * Whether what is edited in Edit mode can be copied and pasted now, whatever is selected or held.
	 *
	 * @param Any? argument What the command is run with.
	 * @return MeshSelection? What is edited, or null outside Edit mode, while a gesture runs, or on what stands for keys or
	 *   objects.
	 */
	fun editedElements(argument: Any?): MeshSelection? =
		editorSession?.meshSelection?.value?.takeIf { argument == null && availability.inEditMode.isAvailable() && noGestureRuns() && routing.areaOf(SpaceKind.KeyformSheet) == null }

	/**
	 * Whether a kind of thing can be pasted now, wherever it was copied.
	 *
	 * @param CopiedKind kind The kind.
	 * @return Boolean True where that is what is edited.  Bones can be pasted where objects are, too.
	 */
	fun takes(kind: CopiedKind): Boolean =
		when (kind) {
			CopiedKind.Objects -> pasteObjects != null && editsObjects()
			CopiedKind.Bones -> pasteObjects != null && (editsObjects() || editedElements(argument = null)?.editsBones == true)
			CopiedKind.Keys -> editsKeys()
			CopiedKind.Vertices -> editedElements(argument = null)?.activeDrawableId != null
		}

	/**
	 * Whether what is kept can be pasted on what Paste is picked on.
	 *
	 * @param ClipboardContent held     What is kept.
	 * @param Any?             argument What Paste is run with.
	 * @return Boolean True when it can.
	 */
	fun canPasteOn(held: ClipboardContent, argument: Any?): Boolean =
		when (held.kind) {
			CopiedKind.Keys -> editorSession != null && (held.document === editorSession.documentKey || selectionFor(argument, editorSession).targets.isNotEmpty())
			CopiedKind.Vertices -> argument == null
			CopiedKind.Objects, CopiedKind.Bones -> argument == null || availability.inObjectMode.isAvailable()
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
		clipboard.hold(ClipboardContent.Keys(copy, session.documentKey))

		return copy
	}

	/**
	 * Copies objects to the clipboard, in place of what it held.
	 *
	 * @param EditorSession session   The open document's session.
	 * @param Selection     selection The objects, and the active one of them.
	 * @return ObjectCopy? What was put there, or null when there is nothing to copy.
	 */
	fun holdObjects(session: EditorSession, selection: Selection): ObjectCopy? {
		val objects = session.model.value.objectCopyOf(selection.targets, selection.active) ?: return null
		clipboard.hold(ClipboardContent.Objects(objects, session.documentKey, art ?: SourceArtRasters { null }))

		return objects
	}

	/**
	 * Copies the active mesh's selected vertices to the clipboard, in place of what it held, and says how many.
	 *
	 * @param EditorSession session The open document's session.
	 */
	fun copyVertices(session: EditorSession) {
		val copy = session.copySelectedVertices() ?: return
		clipboard.hold(ClipboardContent.Vertices(copy, session.documentKey))
		session.emitNotice("notice.clipboard.copiedVertices", arguments = listOf(copy.vertices.size.toString()))
	}

	/**
	 * Copies the edited bones with head and tail selected to the clipboard, in place of what it held, and says how many.
	 * With none it says what to select and leaves the clipboard alone.
	 *
	 * @param EditorSession session The open document's session.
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
	 * Pastes something into the open document.
	 *
	 * @param EditorSession    session     The document's session.
	 * @param ClipboardContent held        What to paste.
	 * @param Selection?       clicked     The objects of the Outliner row Paste was picked on, or null.
	 * @param String?          stripAreaId The area the paste's settings show in, or null for none.
	 * @param String?          sheetAreaId The keyform sheet the pointer is over, or null for none.
	 */
	fun paste(session: EditorSession, held: ClipboardContent, clicked: Selection?, stripAreaId: String?, sheetAreaId: String?) {
		when (held) {
			is ClipboardContent.Keys -> {
				/**
				 * Says what a paste did, and scrolls to the keys it made.
				 *
				 * @param PastedKeys pasted The paste, or the one a changed row of the strip made in its place.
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
				// The copy goes to what is selected now, whatever is selected by the time it has been read.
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

				// Which bones are selected whole is the copy's own check, as it is Duplicate's.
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