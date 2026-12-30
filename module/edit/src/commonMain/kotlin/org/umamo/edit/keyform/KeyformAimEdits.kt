package org.umamo.edit.keyform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.KeyformAction
import org.umamo.edit.KeyformAim
import org.umamo.edit.NoticePlacement
import org.umamo.edit.ParameterChoiceRequest
import org.umamo.edit.Pose
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.change.Change
import org.umamo.edit.change.KeyformChange
import org.umamo.edit.heldTracks
import org.umamo.edit.parameter.isAnimatable
import org.umamo.edit.posedDeformerIds
import org.umamo.edit.shownPending
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeFeature
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.channelTrackOf

/** A bone's two reflection flags, the channels a key of everything adds for a bone. */
private val BONE_REFLECTION_CHANNELS = listOf(FormChannel.FLIP_X, FormChannel.FLIP_Y)

/*
 * Intent layer over KeyformTrackEdits, KeyformChannelEdits, and KeyformGeometryEdits: resolves which
 * parameter an edit writes on, whether it acts at a pointer position or at the current pose, and
 * whether a typed value becomes a pending edit or a static write.
 */

/**
 * The selected parameters a key can be written on.  A parameter with no range is left out, because a keyform axis
 * needs two distinct keys.
 *
 * @return List<Parameter> The parameters, in model order.
 */
private fun EditorSession.keyableSelection(): List<Parameter> {
	val selected = parameterSelection.value.ids

	// Model order keeps the parameter-choice menu aligned with the panel.
	return model.value.parameters.filter { parameter -> parameter.id in selected && parameter.isAnimatable }
}

/**
 * Returns the candidate parameters when an unaimed edit is ambiguous (two or more animatable selected
 * parameters), or null when the caller can proceed directly.
 *
 * @param ParameterId? parameterId The axis the caller named, or null.
 * @return List? The candidates to ask about, or null to proceed without asking.
 */
private fun EditorSession.parameterChoiceFor(parameterId: ParameterId?): List<ParameterId>? {
	if (parameterId != null) {
		return null
	}

	val candidates = keyableSelection().map { parameter -> parameter.id }

	return if (candidates.size < 2) null else candidates
}

/**
 * Answers the pending [ParameterChoiceRequest] by replaying the parked edit on [parameterId].
 *
 * @param ParameterId parameterId The axis the user picked.
 */
fun EditorSession.resolveParameterChoice(parameterId: ParameterId) {
	val request = pendingParameterChoice.value ?: return
	cancelParameterChoice()

	when (request.action) {
		KeyformAction.Capture -> captureKeysOnTracks(request.tracks, parameterId, request.aim, request.rowKey)
		KeyformAction.Remove -> removeKeysOnTracks(request.tracks, parameterId, request.aim, request.rowKey)
	}
}

/**
 * Captures a key on [track] at [aim], keyed on the parameter the edit writes on - [captureKeysOnTracks] over the
 * one track a hover names.
 *
 * @param KeyformTrackRef track       The track to key.
 * @param ParameterId?    parameterId The axis to key on, or null to use the session's targeted parameter.
 * @param KeyformAim      aim         Where the key lands.
 * @param String?         rowKey      The sheet row the aim came from, or null when it came from somewhere without one.
 */
fun EditorSession.captureKeyOnTrack(
	track: KeyformTrackRef,
	parameterId: ParameterId?,
	aim: KeyformAim,
	rowKey: String? = null,
) {
	captureKeysOnTracks(listOf(track), parameterId, aim, rowKey)
}

/**
 * Captures a key on every track in [tracks] at [aim] as one undo step.
 *
 * An aimed capture inserts a shape-preserving key.  A capture at the pose commits any pending unkeyed
 * edit or pins what is currently displayed.  An ambiguous parameter target parks as a [ParameterChoiceRequest].
 *
 * @param List<KeyformTrackRef> tracks      The tracks to key.
 * @param ParameterId?          parameterId The axis to key on, or null to use the session's targeted parameter.
 * @param KeyformAim            aim         Where the key lands.
 * @param String?               rowKey      The sheet row the aim came from (with a single track), or null when it came from somewhere
 *                                          without one.
 */
fun EditorSession.captureKeysOnTracks(
	tracks: List<KeyformTrackRef>,
	parameterId: ParameterId?,
	aim: KeyformAim,
	rowKey: String? = null,
) {
	if (tracks.isEmpty()) {
		return
	}

	parameterChoiceFor(parameterId)?.let { candidates ->
		requestParameterChoice(ParameterChoiceRequest(tracks, aim, KeyformAction.Capture, candidates, rowKey))

		return
	}
	val parameter = keyformParameterFor(parameterId) ?: return
	// A held edit belongs to the current pose, so key it there even if the aim pointed elsewhere.
	val placed = if (aim is KeyformAim.Position && tracks.singleOrNull()?.let { track -> holdsShownEdit(track) } == true) KeyformAim.Pose else aim
	val keyPosition =
		when (placed) {
			is KeyformAim.Position -> placed.position
			is KeyformAim.Pose -> shownPose[parameter.id] ?: parameter.default
		}
	val inserted = tracks.singleOrNull()?.let { track -> insertedKeyRef(track, parameter, keyPosition, rowKey) }

	if (placed is KeyformAim.Position) {
		insertingKey(inserted) { insertTrackKeysAt(tracks, parameter, placed.position) }

		return
	}

	// Resolve before inserting so an empty capture leaves the key selection untouched.
	val pose = shownPose
	val captures = tracks.mapNotNull { track -> captureAtPose(track, parameter, pose, keyPosition) }

	if (captures.isEmpty()) {
		return
	}

	insertingKey(inserted) {
		// Clear pending channel edits before recording the step so redo does not restore the consumed pending value.
		// Deformer captures rewrite their forms directly, which drops pending forms automatically.
		for (track in tracks) {
			if (track is KeyformTrackRef.Channel) {
				clearPendingChannelEdit(track.target)
			}
		}

		mutate(KeyformChange.InsertKey((tracks.singleOrNull() as? KeyformTrackRef.Channel)?.target?.channel)) { model ->
			captures.fold(model) { current, capture -> capture(current) }
		}
	}
}

/**
 * What a capture at the pose writes on [track], as a model rewrite, or null when there is nothing to capture.
 *
 * @param KeyformTrackRef track       The track.
 * @param Parameter       parameter   The parameter the key goes on.
 * @param Pose            pose        The pose the editor shows.
 * @param Float           keyPosition The pose's value on [parameter].
 * @return Function? The rewrite, or null.
 */
private fun EditorSession.captureAtPose(
	track: KeyformTrackRef,
	parameter: Parameter,
	pose: Pose,
	keyPosition: Float,
): ((PuppetModel) -> PuppetModel)? {
	val model = model.value

	return when (track) {
		is KeyformTrackRef.Channel -> {
			val target = track.target
			val value = mode.value.shownPending(pendingChannelEdits.value)[target] ?: model.channelValueAt(target, pose) ?: return null

			{ current -> current.withChannelKeyCaptured(target, parameter, pose, value) }
		}

		is KeyformTrackRef.Geometry -> {
			val shownForms = mode.value.shownPending(pendingDeformerForms.value)

			when (val deformer = (track.owner as? KeyformOwner.Deformer)?.let { owner -> model.deformerById[owner.id] }) {
				is Deformer.Warp -> {
					val form = shownForms.lattices[deformer.id] ?: model.warpGridLatticeAt(deformer.id, pose) ?: return null

					{ current -> current.withWarpLatticeCaptured(deformer.id, parameter, pose, form) }
				}

				is Deformer.Rotation -> {
					val form = shownForms.pivots[deformer.id] ?: model.rotationGridPivotAt(deformer.id, pose) ?: return null

					{ current -> current.withRotationPivotCaptured(deformer.id, parameter, pose, form) }
				}

				null -> {
					{ current -> current.withTrackKeyInserted(track, parameter, keyPosition, pose) }
				}
			}
		}
	}
}

/**
 * Whether [track] holds an unkeyed edit the mode shows ([heldTracks]): a typed channel value, or a Pose-mode lattice or
 * pivot.
 *
 * @param KeyformTrackRef track The track.
 * @return Boolean True when it holds one.
 */
private fun EditorSession.holdsShownEdit(track: KeyformTrackRef): Boolean =
	track in heldTracks(model.value, mode.value.shownPending(pendingChannelEdits.value), mode.value.shownPending(pendingDeformerForms.value))

/**
 * The [TrackKeyRef] a key inserted at [position] would take, or null when nothing new is added.
 *
 * Null whenever the selection cannot be affected: the caller named no sheet row, or a key already sits at
 * [position] so the capture overwrites a cell rather than renumbering the axis.
 *
 * @param KeyformTrackRef track     The track the key goes on.
 * @param Parameter       parameter The parameter whose axis it goes on.
 * @param Float           position  The new key's parameter value.
 * @param String?         rowKey    The sheet row the aim came from, or null when it came from somewhere without one.
 * @return TrackKeyRef? The new key's ref, or null when no ordinal renumbers.
 */
private fun EditorSession.insertedKeyRef(
	track: KeyformTrackRef,
	parameter: Parameter,
	position: Float,
	rowKey: String?,
): TrackKeyRef? {
	if (rowKey == null) {
		return null
	}

	val keyIndex = model.value.trackKeyIndexAfterInsert(track, parameter, position)

	return if (keyIndex < 0) null else TrackKeyRef(parameter.id, rowKey, keyIndex)
}

/**
 * Removes the key [aim] names from [track], on the parameter the edit writes on - [removeKeysOnTracks] over the one
 * track a hover names.
 *
 * @param KeyformTrackRef track       The track to unkey.
 * @param ParameterId?    parameterId The axis to remove from, or null to use the session's targeted parameter.
 * @param KeyformAim      aim         The key pointed at, or [KeyformAim.Pose] to take the key the pose stands on.
 * @param String?         rowKey      The sheet row the aim came from, or null when it came from somewhere without one.
 */
fun EditorSession.removeKeyOnTrack(
	track: KeyformTrackRef,
	parameterId: ParameterId?,
	aim: KeyformAim,
	rowKey: String? = null,
) {
	removeKeysOnTracks(listOf(track), parameterId, aim, rowKey)
}

/**
 * Removes the key [aim] names from every track in [tracks] as one undo step.
 *
 * Ambiguous parameter targets park as a [ParameterChoiceRequest].  The sheet key selection is reconciled
 * here once the key ordinal is resolved.
 *
 * @param List<KeyformTrackRef> tracks      The tracks to unkey.
 * @param ParameterId?          parameterId The axis to remove from, or null to use the session's targeted parameter.
 * @param KeyformAim            aim         The key pointed at, or [KeyformAim.Pose] to take the key the pose stands on.
 * @param String?               rowKey      The sheet row the aim came from (with a single track), or null when it came from somewhere
 *                                          without one.
 */
fun EditorSession.removeKeysOnTracks(
	tracks: List<KeyformTrackRef>,
	parameterId: ParameterId?,
	aim: KeyformAim,
	rowKey: String? = null,
) {
	if (tracks.isEmpty()) {
		return
	}

	parameterChoiceFor(parameterId)?.let { candidates ->
		requestParameterChoice(ParameterChoiceRequest(tracks, aim, KeyformAction.Remove, candidates, rowKey))

		return
	}
	val parameter = keyformParameterFor(parameterId) ?: return
	val keys =
		tracks.mapNotNull { track ->
			val keyIndex =
				when (aim) {
					is KeyformAim.Position -> aim.keyIndex ?: -1
					is KeyformAim.Pose -> model.value.trackKeyIndexAtPose(track, parameter, shownPose)
				}
			if (keyIndex < 0) null else Triple(track, parameter, keyIndex)
		}

	if (keys.isEmpty()) {
		return
	}

	// An empty set when the caller has no row to name, which leaves the selection untouched.
	val removed = rowKey?.let { row -> keys.singleOrNull()?.let { (_, _, keyIndex) -> setOf(TrackKeyRef(parameter.id, row, keyIndex)) } }.orEmpty()
	removingKeys(removed) {
		removeTrackKeys(keys)
	}
}

/**
 * Routes a keyable property's committed [value]: records a pending unkeyed edit when [target] is keyed,
 * or writes the static value through [writeStatic] otherwise.
 *
 * @param KeyableTarget target      The entity and channel being edited.
 * @param ChannelValue  value       The value the user chose.
 * @param Change        change      The descriptor of this edit, used by whichever branch runs.
 * @param Function      writeStatic Writes the owner's static value when unkeyed.
 */
fun EditorSession.editKeyedChannel(
	target: KeyableTarget,
	value: ChannelValue,
	change: Change,
	writeStatic: () -> Unit,
) {
	if (model.value.channelTrackOf(target) != null) {
		commitPendingChannelEdit(target, value, change)
	} else {
		// Retire any scrub preview from the pending buffer so it does not shadow the newly committed static value.
		clearPendingChannelEdit(target)
		writeStatic()
	}
}

/**
 * Previews [value] on [target] in the pending buffer without recording an undo step.
 *
 * @param KeyableTarget target The entity and channel being scrubbed.
 * @param ChannelValue  value  The in-flight value.
 */
fun EditorSession.previewChannelEdit(target: KeyableTarget, value: ChannelValue) {
	setPendingChannelEdit(target, value)
}

/**
 * Drops the scrub preview for [target] and restores whatever pending value existed before the gesture.
 *
 * @param KeyableTarget target The entity and channel whose scrub was cancelled.
 */
fun EditorSession.cancelChannelPreview(target: KeyableTarget) {
	restorePendingChannelEdit(target)
}

/**
 * The parameter a keyform edit writes on: [parameterId] when the caller named one (a sheet lane belongs to
 * one section's axis, which need not be the selection's active member), else the targeted parameter.
 *
 * Emits the no-parameter notice and returns null when the named parameter no longer resolves.
 *
 * @param ParameterId? parameterId The axis the caller named, or null to fall back to the target.
 * @return Parameter? The parameter to write on, or null.
 */
private fun EditorSession.keyformParameterFor(parameterId: ParameterId?): Parameter? {
	val namedId = parameterId ?: return targetedParameter()
	val parameter = model.value.parameters.firstOrNull { candidate -> candidate.id == namedId }

	if (parameter == null) {
		emitNotice("notice.keyform.noParameter", NoticePlacement.NearCursor)
	}

	return parameter
}

/**
 * The parameter a keyform edit falls back to: the one selected parameter that can take a key, else the active
 * member of the session's parameter selection.  A pad with one flat axis is keyed on its other axis.
 *
 * Emits a notice and returns null when nothing is targeted, since an edit with no axis to write on has no
 * sensible default: guessing a parameter would key the rig somewhere the user never looked.
 *
 * @return Parameter? The targeted parameter, or null.
 */
private fun EditorSession.targetedParameter(): Parameter? {
	keyableSelection().singleOrNull()?.let { parameter -> return parameter }

	val activeId = parameterSelection.value.active

	if (activeId == null) {
		emitNotice("notice.keyform.noParameter", NoticePlacement.NearCursor)

		return null
	}

	val parameter = model.value.parameters.firstOrNull { candidate -> candidate.id == activeId }

	if (parameter == null) {
		// Emit the same notice for a dangling id from a stale snapshot as for a missing target.
		emitNotice("notice.keyform.noParameter", NoticePlacement.NearCursor)
	}

	return parameter
}

/**
 * Which of the posed deformers' tracks a Pose-mode key writes on ([posedKeyTracks]): what plain `I` takes, and each
 * choice the key-type pie offers.
 */
enum class PoseKeyKind {
	/**
	 * The lattice or the pivot, plus every channel value held unkeyed on the same deformer - what plain `I` keys, so
	 * nothing typed is left held.
	 */
	Held,

	/** A warp's lattice alone. */
	Lattice,

	/** A bone's pivot alone; nothing of a warp. */
	Bone,

	/** The opacity alone. */
	Opacity,

	/** The multiply and screen colors, each one the document's runtime target supports ([keyableColorChannels]). */
	Colors,

	/** The lattice or the pivot, the opacity, the colors, and a bone's two reflections. */
	All,
}

/**
 * The color channels a key may write under this target: multiply and screen, each when the target supports it.
 *
 * @return List<FormChannel> The channels, multiply first.
 */
fun RuntimeTarget.keyableColorChannels(): List<FormChannel> =
	listOfNotNull(
		FormChannel.MULTIPLY_COLOR.takeIf { supports(RuntimeFeature.MultiplyColor) },
		FormChannel.SCREEN_COLOR.takeIf { supports(RuntimeFeature.ScreenColor) },
	)

/**
 * The tracks a Pose-mode key of [kind] writes on, over every deformer Pose mode poses ([posedDeformerIds]); null
 * outside Pose mode, where keying falls to whatever the caller aims at.  When nothing is posed, or [kind] names
 * nothing of what is, this refuses with a notice and answers an empty list, so the caller does nothing more.
 *
 * @param PoseKeyKind kind Which of each deformer's tracks to take.
 * @return List<KeyformTrackRef>? The tracks, deformer by deformer, or null outside Pose mode.
 */
fun EditorSession.posedKeyTracks(kind: PoseKeyKind): List<KeyformTrackRef>? {
	if (mode.value != EditorMode.Pose) {
		return null
	}

	val puppet = model.value
	val colors = puppet.runtimeTarget.keyableColorChannels()
	val held = pendingChannelEdits.value.keys
	val tracks =
		posedDeformerIds().flatMap { deformerId ->
			val owner = KeyformOwner.Deformer(deformerId)
			val isBone = puppet.deformerById[deformerId] is Deformer.Rotation
			val geometry = KeyformTrackRef.Geometry(owner)
			val opacity = KeyformTrackRef.Channel(KeyableTarget(owner, FormChannel.OPACITY))
			val colorTracks = colors.map { channel -> KeyformTrackRef.Channel(KeyableTarget(owner, channel)) }
			val reflections = if (isBone) BONE_REFLECTION_CHANNELS.map { channel -> KeyformTrackRef.Channel(KeyableTarget(owner, channel)) } else emptyList()

			when (kind) {
				PoseKeyKind.Held -> listOf(geometry) + held.filter { target -> target.owner == owner }.map { target -> KeyformTrackRef.Channel(target) }
				PoseKeyKind.Lattice -> if (isBone) emptyList() else listOf(geometry)
				PoseKeyKind.Bone -> if (isBone) listOf(geometry) else emptyList()
				PoseKeyKind.Opacity -> listOf(opacity)
				PoseKeyKind.Colors -> colorTracks
				PoseKeyKind.All -> listOf(geometry, opacity) + colorTracks + reflections
			}
		}

	if (tracks.isEmpty()) {
		emitNotice("notice.keyform.noTarget", NoticePlacement.NearCursor)
	}

	return tracks
}