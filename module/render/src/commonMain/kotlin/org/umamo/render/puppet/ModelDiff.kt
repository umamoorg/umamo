package org.umamo.render.puppet

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/**
 * Backend-neutral action describing how to reconcile one drawable's residency with an edited model.
 */
internal sealed interface DrawableAction {
	/** The drawable this action concerns. */
	val drawableId: DrawableId

	/**
	 * Drawable is not yet resident (new, restored by undo, or previously skipped for lacking geometry);
	 * upload it whole with its entry in the current glue layout.
	 */
	class Upload(val drawable: Drawable) : DrawableAction {
		override val drawableId: DrawableId get() = drawable.id
	}

	/**
	 * Topology, keyform grid, blend-shape bindings, or warp-boundary parenting changed, invalidating
	 * existing buffers and textures.  Free the resident and upload it whole.
	 */
	class Reupload(val drawable: Drawable) : DrawableAction {
		override val drawableId: DrawableId get() = drawable.id
	}

	/**
	 * Existing residency is reusable.  Non-null [positions] or [uvs] trigger in-place buffer updates;
	 * static composite state is always re-stamped from [drawable].
	 */
	class Keep(
		val drawable: Drawable,
		val positions: FloatArray?,
		val uvs: FloatArray?,
	) : DrawableAction {
		override val drawableId: DrawableId get() = drawable.id
	}
}

/**
 * A reconcile plan: what to do with each drawable, and which residents to free.
 *
 * @property List actions Per-drawable actions in [PuppetModel.drawables] order, so applying them in
 *                        sequence rebuilds residency in that same order.
 * @property List removed Resident ids the edit dropped entirely; free them after applying [actions].
 */
internal class ModelDiff(
	val actions: List<DrawableAction>,
	val removed: List<DrawableId>,
)

/**
 * Computes the cheapest [DrawableAction] plan to reconcile resident drawables with [newModel].
 *
 * Keyed by drawable id (tolerant of reorders) and array reference identity (matching copy-on-write edits).
 *
 * @param PuppetModel model                   The model the residency currently reflects.
 * @param PuppetModel newModel                The edited model.
 * @param Map         residentVertexCountById Uploaded vertex count per resident drawable id; also defines
 *                                            the resident set, since a drawable whose mesh becomes null stays resident at its uploaded count.
 * @return ModelDiff The reconcile plan.
 * @pre Call before reassigning the backend's current model so [model] still matches GPU residency.
 */
internal fun diffModel(
	model: PuppetModel,
	newModel: PuppetModel,
	residentVertexCountById: Map<DrawableId, Int>,
): ModelDiff {
	val oldDrawableById = model.drawables.associateBy { it.id }
	// Reparenting across the warp boundary changes whether a drawable owns a control-point texture,
	// which is fixed at upload time and therefore requires a full re-upload.
	val oldWarpIds = model.deformers.filterIsInstance<Deformer.Warp>().mapTo(HashSet()) { it.id }
	val newWarpIds = newModel.deformers.filterIsInstance<Deformer.Warp>().mapTo(HashSet()) { it.id }
	val actions = ArrayList<DrawableAction>(newModel.drawables.size)

	for (drawable in newModel.drawables) {
		val residentVertexCount = residentVertexCountById[drawable.id]

		if (residentVertexCount == null) {
			actions.add(DrawableAction.Upload(drawable))

			continue
		}

		val newMesh = drawable.mesh
		val oldDrawable = oldDrawableById[drawable.id]
		val oldMesh = oldDrawable?.mesh
		val warpParentingFlipped =
			(oldDrawable != null && oldDrawable.parentDeformerId in oldWarpIds) != (drawable.parentDeformerId in newWarpIds)
		val remeshed =
			warpParentingFlipped ||
				(
					newMesh != null &&
						(
							newMesh.localPositions.size != residentVertexCount * 2 ||
								(oldMesh != null && newMesh.indices !== oldMesh.indices) ||
								drawable.geometryGrid !== oldDrawable?.geometryGrid ||
								// Blend-shape deltas are baked into the delta texture's appended
								// columns, so a binding change invalidates the texture layout.
								drawable.blendShapes !== oldDrawable?.blendShapes
						)
				)

		if (remeshed) {
			actions.add(DrawableAction.Reupload(drawable))

			continue
		}

		if (newMesh == null || oldMesh == null) {
			actions.add(DrawableAction.Keep(drawable, positions = null, uvs = null))

			continue
		}

		// The GPU holds the keyform-space base only, so a change to the canvas editable mesh alone is no buffer work.
		val positions = newMesh.localPositions.takeIf { it !== oldMesh.localPositions }
		// The length guard is defensive: the copy-on-write UV edit never changes the array length, so a
		// mismatch can only mean a mesh the backend padded at upload - leave that resident's UVs alone.
		val uvs = newMesh.uvs.takeIf { it !== oldMesh.uvs && it.size == residentVertexCount * 2 }
		actions.add(DrawableAction.Keep(drawable, positions, uvs))
	}

	// Any resident without an action was removed.  Because Reupload is an action, a drawable that
	// fails to re-upload after being freed is never double-freed here.
	val actioned = actions.mapTo(HashSet(actions.size)) { it.drawableId }
	val removed = residentVertexCountById.keys.filter { it !in actioned }

	return ModelDiff(actions, removed)
}