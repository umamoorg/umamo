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
 * The keyform-authoring command table: insert / delete on the hovered keyable property or, over a Pose-mode 2D
 * viewport, on the warps it poses; the key-type pie and its choices; Clear Pose Edits; and the keyform sheet's own
 * selection and view operations.
 *
 * What is here is POINTER bookkeeping, not authoring rules.  A command resolves what the pointer is over,
 * refuses when that is nothing, and hands the plain description of it - track, parameter, aim - to the
 * matching op in :edit (KeyformAimEdits.kt), which owns every decision about what the edit means.  Deciding
 * here instead would put authoring rules where only a running composition could exercise them, and would
 * let the sheet, a panel row, and a lane menu drift into meaning different things by the same gesture.
 *
 * Every target resolves at DISPATCH time (the hovered keyable, the hovered sheet), never latched at
 * registration - the same rule the viewport commands follow, and what lets `I` work with no prior
 * selection: point at Opacity and press it.  Over a 2D viewport in Pose mode the target is the posed warps on the
 * selected parameter (posedKeyTracks): their lattices and the values held on them for plain I, one kind of track for
 * each choice of the K pie.
 *
 * Every command that inserts, removes, or moves a key applies outside Edit mode only (EditorMode.editsKeys):
 * Edit mode edits the rest state alone, so there its chords fall through rather than reaching a key.
 */

/** The panels a hover key acts in whatever the mode: the keyform sheet and Properties. */
private val KEYED_PANELS = SpaceScope.of(SpaceKind.KeyformSheet, SpaceKind.Properties)

/**
 * How far one arrow-key press moves a sheet key, as a fraction of its parameter's range.
 *
 * Relative rather than absolute because ranges differ by orders of magnitude across a rig - an angle
 * spans 60, an open/close spans 1 - so one absolute step would be invisible on the first and wild on the
 * second.  A hundredth puts a full sweep at a hundred presses, which reads as fine adjustment.
 */
private const val KEYFORM_NUDGE_FRACTION = 0.01f

/**
 * The keyform-authoring commands.  Every command that changes keys applies outside Edit mode only.
 *
 * The sheet commands are registered ONCE here rather than per sheet area: CommandRegistry is
 * last-write-wins per id, so per-area registration would let two open sheets clobber each other's handlers,
 * and closing either area would unregister the shared ids out from under the survivor.  The acting sheet
 * resolves through [keyformSheets] at dispatch time.
 *
 * @param EditorSession?      editorSession  The open document's session, or null (every command then no-ops).
 * @param Function            hoveredKeyable Resolves the hovered keyable property (a sheet lane or a Properties row)
 *   at dispatch time; null when the pointer is over nothing keyable.
 * @param CommandRouting      routing        Resolves which area the pointer means, naming the acting sheet when the
 *   last-touched surface is one, and the 2D viewport whose Pose-mode lattices insert / delete key.
 * @param KeyformSheetViews   keyformSheets  The shell's open-sheet registry the sheet commands act through.
 * @param SessionAvailability availability   The shared document-scoped availability tiers.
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
	 * The last-touched keyform-sheet area, or null when the pointer's surface is not a sheet.  Both sheet
	 * lookups below take this rather than an unconditional area id, so a pointer parked over a viewport
	 * reads as "no sheet named" and leaves their own fallbacks to decide.
	 *
	 * @return String? The hovered sheet's area id, or null.
	 */
	fun hoveredSheetArea(): String? = routing.areaOf(SpaceKind.KeyformSheet)

	/**
	 * One choice of the key-type pie: keys the posed deformers' tracks of [kind] at the pose, then closes the pie, so
	 * a pick from the pie, its digit, the palette, or the viewport's context menu all key alike.
	 *
	 * @param String              id        The command id.
	 * @param StringResource      title     The palette title.
	 * @param StringResource      label     The choice's label among the key types, where the heading already says Insert Key.
	 * @param PoseKeyKind         kind      Which of each posed deformer's tracks to key.
	 * @param CommandAvailability available When the choice applies.
	 * @param UmamoIcon?          icon      The command's glyph.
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
					// The hovered row goes with it, so the insert shifts the sheet's key selection past the key it
					// adds instead of handing that key the selected mark's ordinal.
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
					// The hovered row goes with it, so the removal re-points the sheet's key selection at what survives
					// instead of leaving it on the ordinal the removal frees - the neighboring key.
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
				// Everything selected is what is going, so the reconciliation lands on an empty selection -
				// through the same helper as every other removal, which folds the selection update into the
				// removal's own undo step rather than recording it as a separate one.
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
 * Resolves what an Insert or Delete Key at the pointer acts on and hands it to the matching action: over a 2D
 * viewport, the session's posed warps' lattices and held values ([posedKeyTracks]) when Pose mode has them; otherwise
 * the hovered keyable ([aimedKeyable]), refusing with a notice when there is none.
 *
 * @param EditorSession  session        The session.
 * @param CommandRouting routing        Resolves the hovered surface.
 * @param Function       hoveredKeyable The hovered keyable, or null.
 * @param Function       onPosed        Acts on the posed lattice tracks.
 * @param Function       onHovered      Acts on the hovered keyable.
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
 * The keyable an authoring command acts on, or null after refusing with a notice.
 *
 * Refusing here rather than in :edit because "the pointer is over nothing" is a fact about the pointer, not
 * about the rig - the authoring ops take a track and so can never be in this state.
 *
 * @param EditorSession session The session that shows the notice.
 * @param KeyformHover? hover   What the pointer is over, or null.
 * @return KeyformHover? The hover to act on, or null when there is none.
 */
private fun aimedKeyable(session: EditorSession, hover: KeyformHover?): KeyformHover? {
	if (hover == null) {
		session.emitNotice("notice.keyform.noTarget", NoticePlacement.NearCursor)
	}

	return hover
}