package org.umamo.edit

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.channelTrackOf

/*
 * The rules a session's pending edits follow - the unkeyed channel values and the Pose-mode lattices and pivots that
 * stand in for what a key would capture.  Each rule is written once here, so the viewport, the keyform sheet, the
 * Properties panel, and the capture read them alike.
 */

/**
 * What this mode shows of a session's pending edits: none while it pins the pose at rest, since each was made for
 * the rig's pose, which the mode does not show; all of them otherwise.
 *
 * @param Map<Key, Value> pending The pending edits.
 * @return Map<Key, Value> The edits shown.
 */
fun <Key, Value> EditorMode.shownPending(pending: Map<Key, Value>): Map<Key, Value> = if (pinsPose) emptyMap() else pending

/**
 * What this mode shows of a session's pending deformer forms, by the rule of [shownPending] over a map.
 *
 * @param DeformerFormOverrides pending The pending lattices and pivots.
 * @return DeformerFormOverrides The forms shown.
 */
fun EditorMode.shownPending(pending: DeformerFormOverrides): DeformerFormOverrides = if (pinsPose) DeformerFormOverrides.Empty else pending

/** The session's pending Pose-mode lattices and pivots as its mode shows them ([shownPending]), live. */
val EditorSession.shownPendingDeformerForms: Flow<DeformerFormOverrides>
	get() = combine(mode, pendingDeformerForms) { editorMode, pending -> editorMode.shownPending(pending) }

/** The session's pending channel edits as its mode shows them ([shownPending]), live. */
val EditorSession.shownPendingChannelEdits: Flow<Map<KeyableTarget, ChannelValue>>
	get() = combine(mode, pendingChannelEdits) { editorMode, pending -> editorMode.shownPending(pending) }

/**
 * The tracks holding an edit a key at the pose would store: each typed value's channel track and the geometry track
 * of each deformer posed in Pose mode, a warp's lattice or a bone's pivot.  The one rule for "this track holds an
 * edit" - a key aimed anywhere on such a track keys the edit at the pose, and the keyform sheet marks it there, so
 * the mark and the key always agree.
 *
 * @param PuppetModel model The rig the edits were made on.
 * @param Map<KeyableTarget, ChannelValue> channels The pending channel values.
 * @param DeformerFormOverrides forms The pending Pose-mode lattices and pivots.
 * @return Set<KeyformTrackRef> The tracks holding them.
 */
fun heldTracks(
	model: PuppetModel,
	channels: Map<KeyableTarget, ChannelValue>,
	forms: DeformerFormOverrides,
): Set<KeyformTrackRef> =
	channels.keys.filter { target -> model.channelTrackOf(target) != null }.mapTo(LinkedHashSet()) { target -> KeyformTrackRef.Channel(target) } +
		forms.deformerIds.map { deformerId -> KeyformTrackRef.Geometry(KeyformOwner.Deformer(deformerId)) }

/** The tracks holding an edit as the session's mode shows them ([heldTracks] over [shownPending]), live. */
val EditorSession.shownHeldTracks: Flow<Set<KeyformTrackRef>>
	get() = combine(model, shownPendingChannelEdits, shownPendingDeformerForms) { puppet, channels, forms -> heldTracks(puppet, channels, forms) }

/**
 * The entries of [pending] a step from [before] to [after] at an unmoved pose keeps: each whose deformer [after] still
 * holds as the same kind, with the same geometry forms and the same parent.  A pending form is a parent-space form
 * taken against the deformer's own forms at the pose, so a write that replaces those forms (an Object move, an Edit
 * reshape, a key) or re-parents the deformer leaves it describing something that is no longer there.
 *
 * @param DeformerFormOverrides pending The pending forms before the step.
 * @param PuppetModel before The model before the step.
 * @param PuppetModel after The model after the step.
 * @return DeformerFormOverrides The entries the step keeps; [pending] itself when it keeps them all.
 */
internal fun pendingFormsCarried(pending: DeformerFormOverrides, before: PuppetModel, after: PuppetModel): DeformerFormOverrides {
	if (pending.isEmpty || after === before) {
		return pending
	}

	val lattices = pending.lattices.filterKeys { deformerId -> formsKept<Deformer.Warp>(deformerId, before, after) { warp -> warp.geometryGrid } }
	val pivots = pending.pivots.filterKeys { deformerId -> formsKept<Deformer.Rotation>(deformerId, before, after) { bone -> bone.geometryGrid } }

	return if (lattices.size == pending.lattices.size && pivots.size == pending.pivots.size) pending else DeformerFormOverrides(lattices, pivots)
}

/**
 * Whether [deformerId] is a deformer of [Kind] in both models, holding the same geometry grid instance under the same
 * parent in [after] as in [before].
 *
 * @param DeformerId deformerId The deformer.
 * @param PuppetModel before The model before the step.
 * @param PuppetModel after The model after the step.
 * @param Function gridOf Reads the kind's geometry grid.
 * @return Boolean True when its forms and its parent are the ones a pending form was taken against.
 */
private inline fun <reified Kind : Deformer> formsKept(
	deformerId: DeformerId,
	before: PuppetModel,
	after: PuppetModel,
	gridOf: (Kind) -> KeyformGrid<*>?,
): Boolean {
	val previous = before.deformerById[deformerId] as? Kind ?: return false
	val next = after.deformerById[deformerId] as? Kind ?: return false

	return gridOf(next) === gridOf(previous) && next.parent == previous.parent
}