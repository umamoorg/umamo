package org.umamo.ui.workspace.spaces.keyformsheet

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.keyform.removeTrackKeys
import org.umamo.edit.keyform.removingKeys
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.Parameter
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.Keymap
import org.umamo.ui.action.commandMenuItem
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.tracks.TrackLaneHit
import org.umamo.ui.tracks.TrackRow
import org.umamo.ui.workspace.KeyableHover
import org.umamo.ui.workspace.KeyformHover

/*
 * Context-menu entry builders for keyform sheet lanes and row labels.
 * Labels arrive pre-resolved in KeyformSheetLabels.
 */

/** A mark's Cut, Copy, and Paste, to be run with the mark's own keys ([SheetKeys]), or with nothing for the selected keys. */
internal val MARK_CLIPBOARD_ROWS = listOf(CommandMenuRow.Members(CommandSection.EditClipboard))

/** The clipboard's part of the menu of empty track, where there is no key to cut or copy. */
internal val TRACK_CLIPBOARD_ROWS = listOf(CommandMenuRow.Single("edit.paste"))

/**
 * The entries of a row label's menu: Select, for a group row whose owner can be selected, and nothing for
 * any other row.
 *
 * @param TrackRow               row        The row whose label was right-clicked.
 * @param KeyformSheetProjection projection The section's projection, which maps the row back to its owner.
 * @param EditorSession?         session    The editing session, or null with none, which offers nothing.
 * @param KeyformSheetLabels     labels     The sheet's chrome.
 * @return List<MenuItem> The entries.
 */
internal fun labelMenuItemsFor(
	row: TrackRow,
	projection: KeyformSheetProjection,
	session: EditorSession?,
	labels: KeyformSheetLabels,
): List<MenuItem> {
	val target = projection.ownerByRowKey[row.key]?.let(::selectionTargetOf)
	val ownerKind = projection.ownerKindByRowKey[row.key]

	return if (session == null || target == null || ownerKind == null) {
		emptyList()
	} else {
		listOf(
			MenuItem.Action(
				label = labels.selectOwner.getValue(ownerKind),
				onSelect = { session.setSelection(Selection(setOf(target), target)) },
			),
		)
	}
}

/**
 * Builds menu entries for a lane hit, offering clipboard and delete actions on marks (or summary marks),
 * paste and insert on empty track, or empty when the row has no track reference.
 *
 * Single-key items use command rows so shortcuts and availability stay synchronized with the registry.
 * The clicked hover is published briefly around dispatch because the popup holds pointer focus.
 *
 * @param TrackLaneHit           hit                Hit location on the lane.
 * @param Parameter              parameter          Section parameter.
 * @param KeyformSheetProjection projection         Section projection mapping rows to tracks.
 * @param Set<TrackKeyRef>       selectedKeys       Sheet-wide key selection.
 * @param EditorSession?         session            Editing session, or null.
 * @param Boolean                keysEditable       Whether the active mode permits key edits.
 * @param KeyableHover?          keyableHover       Shell keyable hover slot, or null outside a shell.
 * @param CommandRegistry        commands           Command registry.
 * @param Keymap                 keymap             Active keymap.
 * @param KeyformSheetLabels     labels             Resolved sheet labels.
 * @param Function               markClipboardMenu  Builds [MARK_CLIPBOARD_ROWS] for an argument.
 * @param Function               trackClipboardMenu Builds [TRACK_CLIPBOARD_ROWS].
 * @return List<MenuItem> Menu entries.
 */
internal fun laneMenuItemsFor(
	hit: TrackLaneHit,
	parameter: Parameter,
	projection: KeyformSheetProjection,
	selectedKeys: Set<TrackKeyRef>,
	session: EditorSession?,
	keysEditable: Boolean,
	keyableHover: KeyableHover?,
	commands: CommandRegistry,
	keymap: Keymap,
	labels: KeyformSheetLabels,
	markClipboardMenu: (argument: Any?) -> List<MenuItem>,
	trackClipboardMenu: () -> List<MenuItem>,
): List<MenuItem> {
	val track = projection.tracksByRowKey[hit.row.key]
	val hitMark = hit.mark
	val summaryMembers = hitMark?.let { mark -> projection.summaryMembers(hit.row.key, mark.keyIndex) }
	val markKeys = hitMark?.let { mark -> projection.keysOfMark(parameter.id, hit.row.key, mark.keyIndex) }.orEmpty()
	val onSelection = markKeys.isNotEmpty() && selectedKeys.size > markKeys.size && selectedKeys.containsAll(markKeys)

	return when {
		session == null || (track == null && summaryMembers == null) -> {
			emptyList()
		}

		// The rows of the shortcuts themselves, which act on the selection of the sheet the pointer was last on.
		onSelection -> {
			aboveKeyRows(markClipboardMenu(null)) +
				listOfNotNull(commands["keyform.deleteSelectedKeys"]?.let { command -> commandMenuItem(command, labels.deleteKeys, commands, keymap) })
		}

		// Summary marks remove all represented keys in one step; Insert is omitted because no single track is implied.
		summaryMembers != null -> {
			val memberKeys = summaryMembers.mapNotNull { member -> projection.trackKeyOf(parameter, member) }

			aboveKeyRows(markClipboardMenu(SheetKeys(memberKeys))) +
				MenuItem.Action(
					label = labels.deleteKeys,
					onSelect = {
						// Reconcile instead of clearing so unrelated selected marks stay selected.
						val removed =
							summaryMembers
								.map { member -> TrackKeyRef(parameter.id, member.rowKey, member.keyIndex) }
								.toSet()
						session.removingKeys(removed) { session.removeTrackKeys(memberKeys) }
					},
					enabled = keysEditable,
				)
		}

		track == null -> {
			emptyList()
		}

		hitMark != null -> {
			// Include rowKey so EditorSession.removeKeyOnTrack reconciles the key selection past the deleted ordinal.
			val hover = KeyformHover(track, hit.value, hitMark.keyIndex, parameter.id, hit.row.key)

			aboveKeyRows(markClipboardMenu(SheetKeys(listOf(Triple(track, parameter, hitMark.keyIndex))))) +
				listOfNotNull(keyRowOver(hover, "keyform.delete", labels.deleteKeys, keyableHover, commands, keymap))
		}

		else -> {
			val hover = KeyformHover(track, hit.value, keyIndex = null, parameterId = parameter.id, rowKey = hit.row.key)

			aboveKeyRows(trackClipboardMenu()) + listOfNotNull(keyRowOver(hover, "keyform.insert", labels.insertKey, keyableHover, commands, keymap))
		}
	}
}

/**
 * The clipboard's rows with the rule that sets them off from the key rows below.
 *
 * @param List<MenuItem> clipboardRows The rows, none while the clipboard commands are not registered.
 * @return List<MenuItem> The rows and the rule, or nothing.
 */
private fun aboveKeyRows(clipboardRows: List<MenuItem>): List<MenuItem> = if (clipboardRows.isEmpty()) emptyList() else clipboardRows + MenuItem.Separator

/**
 * The row of one key command aimed at [hover]: the command's own row - its chord, and grayed whenever it does not
 * apply - with the spot the menu was opened over published as the hover around the dispatch, and cleared right
 * after.
 *
 * @param KeyformHover    hover        The spot the menu was opened over, as the command reads it.
 * @param String          commandId    The key command.
 * @param String          label        The row's label.
 * @param KeyableHover?   keyableHover The shell's keyable hover, which the command reads, or null outside a shell.
 * @param CommandRegistry commands     The registry the row dispatches through.
 * @param Keymap          keymap       The keymap, for the shortcut the row advertises.
 * @return MenuItem? The row, or null while the command is not registered.
 */
private fun keyRowOver(
	hover: KeyformHover,
	commandId: String,
	label: String,
	keyableHover: KeyableHover?,
	commands: CommandRegistry,
	keymap: Keymap,
): MenuItem? =
	commands[commandId]?.let { command ->
		commandMenuItem(command, label, commands, keymap) { dispatch ->
			keyableHover?.enter(hover)
			dispatch()
			keyableHover?.exit(hover.track)
		}
	}

/**
 * Returns the [SelectionTarget] for [owner], or null for owners without a selection target (such as glue).
 *
 * @param KeyformOwner owner Row owner.
 * @return SelectionTarget? Selection target, or null.
 */
private fun selectionTargetOf(owner: KeyformOwner): SelectionTarget? =
	when (owner) {
		is KeyformOwner.Drawable -> SelectionTarget.Drawable(owner.id)
		is KeyformOwner.Part -> SelectionTarget.Part(owner.id)
		is KeyformOwner.Deformer -> SelectionTarget.Deformer(owner.id)
		is KeyformOwner.Glue -> null
	}