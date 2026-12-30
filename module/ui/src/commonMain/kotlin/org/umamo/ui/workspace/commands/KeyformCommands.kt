package org.umamo.ui.workspace.commands

import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.KeyformAim
import org.umamo.edit.NoticePlacement
import org.umamo.edit.PieMenuKind
import org.umamo.edit.keyform.PoseKeyKind
import org.umamo.edit.keyform.captureKeyOnTrack
import org.umamo.edit.keyform.captureKeysOnTracks
import org.umamo.edit.keyform.keyableColorChannels
import org.umamo.edit.keyform.posedKeyTracks
import org.umamo.edit.keyform.removeKeyOnTrack
import org.umamo.edit.keyform.removeKeysOnTracks
import org.umamo.edit.keyform.removeTrackKeys
import org.umamo.edit.keyform.removingKeys
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.workspace.KeyformHover
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.SpaceScope
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews

/*
 * Keyform-authoring command table: insert/delete on hovered keyables or posed warps, the key-type pie,
 * Clear Pose Edits, and keyform-sheet selection and view commands.
 *
 * Targets resolve at dispatch time and delegate editing rules to :edit (KeyformAimEdits.kt).
 * Key-mutating commands apply only outside Edit mode (EditorMode.editsKeys).
 */

/** Panels where hover keying is suggested regardless of mode. */
private val KEYED_PANELS = SpaceScope.of(SpaceKind.KeyformSheet, SpaceKind.Properties)

/** Arrow-key nudge step as a fraction of the parameter's range. */
private const val KEYFORM_NUDGE_FRACTION = 0.01f

/**
 * Builds the keyform-authoring commands.  Registered once at shell level because [CommandRegistry]
 * is last-write-wins per id; the acting sheet resolves through [keyformSheets] at dispatch time.
 *
 * @param EditorSession?      editorSession  Open document's session, or null.
 * @param Function            hoveredKeyable Resolves the hovered keyable property at dispatch time.
 * @param CommandRouting      routing        Resolves the hovered sheet or 2D viewport.
 * @param KeyformSheetViews   keyformSheets  Shell registry of open keyform sheets.
 * @param SessionAvailability availability   Shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun keyformCommands(
	editorSession: EditorSession?,
	hoveredKeyable: () -> KeyformHover?,
	routing: CommandRouting,
	keyformSheets: KeyformSheetViews,
	availability: SessionAvailability,
): List<Command> {
	/**
	 * Returns the last-touched keyform sheet area, or null when the pointer is over another space.
	 *
	 * @return String? The hovered sheet's area id, or null.
	 */
	fun hoveredSheetArea(): String? = routing.areaOf(SpaceKind.KeyformSheet)

	/**
	 * Builds a key-type pie entry that keys posed deformers' tracks of [kind] and closes the pie.
	 *
	 * @param String              id        Command id.
	 * @param StringResource      title     Palette title.
	 * @param StringResource      label     Label inside the Insert Key family.
	 * @param PoseKeyKind         kind      Track kind to key.
	 * @param CommandAvailability available Availability tier.
	 * @param UmamoIcon?          icon      Optional icon.
	 * @return Command The command.
	 */
	fun poseKeyCommand(
		id: String,
		title: StringResource,
		label: StringResource,
		kind: PoseKeyKind,
		available: CommandAvailability,
		icon: UmamoIcon? = null,
	): Command =
		Command(
			id,
			title = title,
			availability = available,
			group = CommandFamily.InsertKey,
			groupLabel = label,
			icon = icon,
		) {
			editorSession?.let { session ->
				session.posedKeyTracks(kind)?.let { tracks -> session.captureKeysOnTracks(tracks, null, KeyformAim.Pose) }
				session.closePieMenu()
			}
		}

	return commandTable(
		CommandTable.Keyform,
		Command(
			"keyform.insert",
			title = Res.string.cmd_keyform_insert,
			availability = availability.canEditKeys,
			spaces = SpaceScope.KeyableSurfaces,
			// Suggested over a 2D viewport in Pose mode alone, the one mode it keys there in.
			hint = CommandHint(Res.string.status_bind_insert_key, suggestedOver = { if (editorSession?.mode?.value == EditorMode.Pose) SpaceScope.KeyableSurfaces else KEYED_PANELS }),
			// With Delete below, the pair a keyable row's menu, a sheet lane's, and the Pose rows all list.
			group = CommandFamily.KeyformKey,
		) {
			editorSession?.let { session ->
				keyAtPointer(session, routing, hoveredKeyable, { tracks -> session.captureKeysOnTracks(tracks, null, KeyformAim.Pose) }) { hover ->
					// Pass rowKey so insertion shifts the sheet's key selection past the new key.
					session.captureKeyOnTrack(hover.track, hover.parameterId, hover.aim, hover.rowKey)
				}
			}
		},
		Command(
			"keyform.delete",
			title = Res.string.cmd_keyform_delete,
			availability = availability.canEditKeys,
			spaces = SpaceScope.KeyableSurfaces,
			hint = CommandHint(Res.string.status_bind_delete_key, suggestedOver = { KEYED_PANELS }),
			group = CommandFamily.KeyformKey,
		) {
			editorSession?.let { session ->
				keyAtPointer(session, routing, hoveredKeyable, { tracks -> session.removeKeysOnTracks(tracks, null, KeyformAim.Pose) }) { hover ->
					// Pass rowKey so removal reconciles the sheet's key selection onto surviving keys.
					session.removeKeyOnTrack(hover.track, hover.parameterId, hover.aim, hover.rowKey)
				}
			}
		},
		Command(
			"keyform.insertPie",
			title = Res.string.cmd_keyform_insert_pie,
			availability = availability.inPoseMode,
			spaces = SpaceScope.Viewport2D,
			// Read under Insert Key beside I, so the status bar over a Pose-mode viewport suggests the two as one entry.
			hint = CommandHint(Res.string.status_bind_insert_key),
		) {
			// Opened over a viewport alone: the posed deformers it keys are what that viewport shows.
			if (routing.viewportArea() != null) {
				editorSession?.openPieMenu(PieMenuKind.InsertKey)
			}
		},
		// The two kinds of deformer a pose shapes come first.  A pose shapes one kind at a time, so one of the two is
		// always grayed.
		poseKeyCommand(
			id = "keyform.insert.lattice",
			title = Res.string.cmd_keyform_insert_lattice,
			label = Res.string.pie_insert_key_lattice,
			kind = PoseKeyKind.Lattice,
			available = availability.posingLattices,
			icon = LocalUmamoIcons.warpDeformer,
		),
		poseKeyCommand(
			id = "keyform.insert.bone",
			title = Res.string.cmd_keyform_insert_bone,
			label = Res.string.pie_insert_key_bone,
			kind = PoseKeyKind.Bone,
			available = availability.posingBones,
			icon = LocalUmamoIcons.bone,
		),
		poseKeyCommand(
			id = "keyform.insert.opacity",
			title = Res.string.cmd_keyform_insert_opacity,
			label = Res.string.pie_insert_key_opacity,
			kind = PoseKeyKind.Opacity,
			available = availability.inPoseMode,
		),
		poseKeyCommand(
			id = "keyform.insert.colors",
			title = Res.string.cmd_keyform_insert_colors,
			label = Res.string.pie_insert_key_colors,
			kind = PoseKeyKind.Colors,
			available =
				CommandAvailability {
					editorSession?.mode?.value == EditorMode.Pose && editorSession.model.value.runtimeTarget.keyableColorChannels().isNotEmpty()
				},
		),
		poseKeyCommand("keyform.insert.all", Res.string.cmd_keyform_insert_all, Res.string.pie_insert_key_all, PoseKeyKind.All, availability.inPoseMode),
		Command(
			"keyform.clearPoseEdits",
			title = Res.string.cmd_keyform_clear_pose_edits,
			availability =
				CommandAvailability {
					editorSession != null &&
						!editorSession.posePinned &&
						(editorSession.pendingChannelEdits.value.isNotEmpty() || !editorSession.pendingDeformerForms.value.isEmpty)
				},
		) { editorSession?.clearPoseEdits() },
		Command(
			"keyform.deleteSelectedKeys",
			title = Res.string.cmd_keyform_delete_keys,
			availability = availability.canEditKeys,
		) {
			val sheet = keyformSheets.resolveForSelection(hoveredSheetArea())
			val removals = sheet?.selectedTracks().orEmpty()

			if (editorSession != null && sheet != null && removals.isNotEmpty()) {
				// Folds the selection clear into the removal's undo step.
				editorSession.removingKeys(editorSession.keySelection.value) {
					editorSession.removeTrackKeys(removals)
				}
			}
		},
		Command(
			"keyform.nudgeKeyLeft",
			title = Res.string.cmd_keyform_nudge_left,
			availability = availability.canEditKeys,
		) {
			keyformSheets.resolveForSelection(hoveredSheetArea())?.nudgeSelection(-KEYFORM_NUDGE_FRACTION)
		},
		Command(
			"keyform.nudgeKeyRight",
			title = Res.string.cmd_keyform_nudge_right,
			availability = availability.canEditKeys,
		) {
			keyformSheets.resolveForSelection(hoveredSheetArea())?.nudgeSelection(KEYFORM_NUDGE_FRACTION)
		},
		Command(
			"keyform.frameAll",
			title = Res.string.cmd_keyform_frame_all,
			availability = availability.hasDocument,
		) {
			keyformSheets.resolve(hoveredSheetArea())?.frameAll?.invoke()
		},
	)
}

/**
 * Dispatches Insert or Delete Key to posed tracks over a 2D viewport, or to the hovered keyable otherwise.
 *
 * @param EditorSession  session        Active session.
 * @param CommandRouting routing        Resolves the hovered surface.
 * @param Function       hoveredKeyable Resolves the hovered keyable, or null.
 * @param Function       onPosed        Handler for posed tracks.
 * @param Function       onHovered      Handler for a hovered keyable.
 */
private fun keyAtPointer(
	session: EditorSession,
	routing: CommandRouting,
	hoveredKeyable: () -> KeyformHover?,
	onPosed: (List<KeyformTrackRef>) -> Unit,
	onHovered: (KeyformHover) -> Unit,
) {
	val posed = if (routing.viewportArea() != null) session.posedKeyTracks(PoseKeyKind.Held) else null

	if (posed != null) {
		onPosed(posed)
	} else {
		aimedKeyable(session, hoveredKeyable())?.let(onHovered)
	}
}

/**
 * Returns [hover], or emits a cursor notice and returns null when there is no target.
 *
 * @param EditorSession session Session that displays the notice.
 * @param KeyformHover? hover   Hovered keyable, or null.
 * @return KeyformHover? The hover to act on, or null.
 */
private fun aimedKeyable(session: EditorSession, hover: KeyformHover?): KeyformHover? {
	if (hover == null) {
		session.emitNotice("notice.keyform.noTarget", NoticePlacement.NearCursor)
	}

	return hover
}