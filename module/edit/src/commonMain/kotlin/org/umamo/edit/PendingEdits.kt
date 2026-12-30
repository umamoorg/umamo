package org.umamo.edit

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.eval.rotationFormAt
import org.umamo.runtime.eval.warpControlPointsAt
import org.umamo.runtime.eval.warpDepthAt
import org.umamo.runtime.keyform.RotationPivotInterpolator
import org.umamo.runtime.keyform.WarpLatticeInterpolator
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.channelTrackOf
import org.umamo.runtime.model.deformerChain

/*
 * Shared rules for a session's pending edits (unkeyed channel values and Pose-mode deformer forms),
 * used by the viewport, keyform sheet, Properties panel, and capture alike.
 */

/**
 * Returns [pending] when the mode allows posed edits, or an empty map when [pinsPose] is true.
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

/**
 * Whether any unkeyed form in this bundle sits on [deformerId] or one of its ancestors.
 *
 * @param PuppetModel model      The model.
 * @param DeformerId? deformerId The deformer an item sits under, or null.
 * @return Boolean True when a pending form poses what is under [deformerId].
 */
fun DeformerFormOverrides.posesUnder(model: PuppetModel, deformerId: DeformerId?): Boolean {
	if (deformerId == null || isEmpty) {
		return false
	}

	val held = deformerIds

	return model.deformerChain(deformerId).any { deformer -> deformer.id in held }
}

/**
 * The lattice this warp's keys blend to at the pose [valueOf] reads: its parent-space points and their depths before
 * any blend shape adds to them, which is what a pending Pose-mode lattice stands in for.
 *
 * @param Function valueOf Each parameter's value at the pose.
 * @return WarpLatticeForm? The lattice, or null when the grid does not bracket the pose.
 */
internal fun Deformer.Warp.gridLatticeAt(valueOf: (ParameterId) -> Float): WarpLatticeForm? {
	val controlPoints = warpControlPointsAt(geometryGrid, valueOf) ?: return null

	return WarpLatticeForm(controlPoints, warpDepthAt(geometryGrid, valueOf) ?: LatticeDepth.Flat)
}

/**
 * Filters [forms] to entries that differ numerically from [held] (or from the deformer's blended
 * grid form at [pose] when none is held).
 *
 * @param DeformerFormOverrides forms Forms produced by a finished edit.
 * @param DeformerFormOverrides held  Pending forms before the edit.
 * @param PuppetModel           model The rig the forms were made on.
 * @param Pose                  pose  The pose they were made at.
 * @return DeformerFormOverrides Entries that change the shown deformer form; [forms] when all do.
 */
internal fun formsThatPose(forms: DeformerFormOverrides, held: DeformerFormOverrides, model: PuppetModel, pose: Pose): DeformerFormOverrides {
	if (forms.isEmpty) {
		return forms
	}

	val valueOf = model.poseValueLookup(pose)
	val lattices =
		forms.lattices.filter { (warpId, lattice) ->
			val shown = held.lattices[warpId] ?: (model.deformerById[warpId] as? Deformer.Warp)?.gridLatticeAt(valueOf)
			shown == null || !WarpLatticeInterpolator.isExactlyEqual(lattice, shown)
		}
	val pivots =
		forms.pivots.filter { (boneId, pivot) ->
			val shown = held.pivots[boneId] ?: (model.deformerById[boneId] as? Deformer.Rotation)?.let { bone -> rotationFormAt(bone.geometryGrid, valueOf) }
			shown == null || !RotationPivotInterpolator.isExactlyEqual(pivot, shown)
		}

	return if (lattices.size == forms.lattices.size && pivots.size == forms.pivots.size) forms else DeformerFormOverrides(lattices, pivots)
}

/** The session's pending Pose-mode lattices and pivots as its mode shows them ([shownPending]), live. */
val EditorSession.shownPendingDeformerForms: Flow<DeformerFormOverrides>
	get() = combine(mode, pendingDeformerForms) { editorMode, pending -> editorMode.shownPending(pending) }

/** The session's pending channel edits as its mode shows them ([shownPending]), live. */
val EditorSession.shownPendingChannelEdits: Flow<Map<KeyableTarget, ChannelValue>>
	get() = combine(mode, pendingChannelEdits) { editorMode, pending -> editorMode.shownPending(pending) }

/**
 * Returns the tracks holding a pending edit (channel tracks and posed deformer geometry tracks).
 *
 * @param PuppetModel                      model    The rig the edits were made on.
 * @param Map<KeyableTarget, ChannelValue> channels The pending channel values.
 * @param DeformerFormOverrides            forms    The pending Pose-mode lattices and pivots.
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
 * Keeps only pending entries whose deformer retains the same kind, geometry grid instance, and
 * parent across a model step from [before] to [after].
 *
 * @param DeformerFormOverrides pending Pending forms before the step.
 * @param PuppetModel           before  Model before the step.
 * @param PuppetModel           after   Model after the step.
 * @return DeformerFormOverrides Kept entries; [pending] itself when all are kept.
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
 * @param DeformerId  deformerId The deformer.
 * @param PuppetModel before     The model before the step.
 * @param PuppetModel after      The model after the step.
 * @param Function    gridOf     Reads the kind's geometry grid.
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