package org.umamo.render.puppet

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding

/**
 * What a backend must do to one drawable to reconcile its residency with an edited model.
 *
 * The decision, not the doing: which tier a drawable falls into is backend-neutral, while freeing GPU
 * objects and re-uploading buffers is the backend's.
 */
internal sealed interface DrawableAction {
	/** The drawable this action concerns. */
	val drawableId: DrawableId

	/**
	 * The backend has never seen this drawable - an Object-mode duplicate, a deleted drawable an undo
	 * restored, or one skipped earlier for having no geometry.  Upload it whole, with its entry in the
	 * current glue layout.
	 */
	class Upload(val drawable: Drawable) : DrawableAction {
		override val drawableId: DrawableId get() = drawable.id
	}

	/**
	 * The topology changed (vertex count, indices, the keyform grid, or the blend-shape bindings), the
	 * drawable was reparented across the warp boundary (gaining or losing a control-point texture), or its
	 * skin changed in more than its rest positions, so every buffer and the delta texture are stale.  Free
	 * the resident and upload it whole against the new mesh.
	 */
	class Reupload(val drawable: Drawable) : DrawableAction {
		override val drawableId: DrawableId get() = drawable.id
	}

	/**
	 * The residency is reusable.  Non-null [positions] / [uvs] are in-place re-uploads for the tiers that
	 * changed; both null means no BUFFER work - but the resident's static composite state (blend/alpha
	 * mode, culling, mask ids, invert) is still re-stamped from [drawable], since a composite-only edit
	 * changes no mesh array and so lands here, not in Reupload.
	 *
	 * [influenceRests] is the same kind of in-place re-upload for a skin whose influences moved their rest
	 * positions and nothing else: one entry per influence, in the binding's order, the new array where it
	 * changed and null where it did not.  Null when the skin is the one the resident was uploaded with.
	 */
	class Keep(
		val drawable: Drawable,
		val positions: FloatArray?,
		val uvs: FloatArray?,
		val influenceRests: List<FloatArray?>? = null,
	) : DrawableAction {
		override val drawableId: DrawableId get() = drawable.id
	}
}

/**
 * A reconcile plan: what to do with each drawable, and which residents to free.
 *
 * @property List actions Per-drawable actions in [PuppetModel.drawables] order, so applying them in
 *   sequence rebuilds residency in that same order.
 * @property List removed Resident ids the edit dropped entirely; free them after applying [actions].
 */
internal class ModelDiff(
	val actions: List<DrawableAction>,
	val removed: List<DrawableId>,
)

/**
 * Decides how to reconcile a backend's resident drawables with an edited model, each drawable taking the
 * cheapest [DrawableAction] tier that still matches the new model.
 *
 * The diff is keyed by drawable id (so it is robust to a simultaneous reorder) and by ARRAY REFERENCE
 * identity: the edit path is copy-on-write, so an untouched drawable keeps its exact array instances and
 * is skipped by an `!==` test without comparing any element.
 *
 * @param PuppetModel model                   The model the residency currently reflects.
 * @param PuppetModel newModel                The edited model.
 * @param Map         residentVertexCountById Each resident drawable's uploaded vertex count.  An INPUT
 *   rather than something derived from [model], and deliberately so: a drawable whose mesh went null is
 *   kept resident, after which [model] no longer carries the count its buffers were built at - only the
 *   backend still knows it.  Its keys are also the authoritative "what is resident" set, which is not the
 *   same as [model]'s drawables (one with no geometry is skipped at upload).
 * @return ModelDiff The reconcile plan.
 * @pre Call BEFORE reassigning the backend's current model - the diff reads [model] as the state the
 *   GPU buffers still match.
 */
internal fun diffModel(
	model: PuppetModel,
	newModel: PuppetModel,
	residentVertexCountById: Map<DrawableId, Int>,
): ModelDiff {
	val oldDrawableById = model.drawables.associateBy { it.id }
	// Warp parenting decides whether a drawable owns a control-point texture, and that is fixed at upload:
	// a reparent that flips it (deleting a rotation deformer between a drawable and a warp, say) leaves a
	// resident whose cp texture is stale or absent, so it must re-upload, not Keep.  Derived purely from the
	// two models - residency === `model`, so the old warp set matches what the backend actually uploaded.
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
		val oldSkin = oldDrawable?.skin
		val newSkin = drawable.skin
		// A skin's members and weights decide the mesh's blend attributes and each influence's buffers, and an
		// influence's deformer being a warp decides whether it owns a control-point texture, all fixed at
		// upload.  Rest positions alone are an in-place update, as the mesh's own base is.
		val influenceRests = if (oldSkin != null && newSkin != null && newSkin !== oldSkin) movedRestsOf(oldSkin, newSkin) else null
		val skinChanged =
			(newSkin !== oldSkin && influenceRests == null) ||
				newSkin?.influences?.any { influence -> (influence.deformerId in oldWarpIds) != (influence.deformerId in newWarpIds) } == true
		val remeshed =
			warpParentingFlipped ||
				skinChanged ||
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
			actions.add(DrawableAction.Keep(drawable, positions = null, uvs = null, influenceRests = influenceRests))

			continue
		}

		// The GPU holds the keyform-space base only, so a change to the canvas editable mesh alone is no buffer work.
		val positions = newMesh.localPositions.takeIf { it !== oldMesh.localPositions }
		// The length guard is defensive: the copy-on-write UV edit never changes the array length, so a
		// mismatch can only mean a mesh the backend padded at upload - leave that resident's UVs alone.
		val uvs = newMesh.uvs.takeIf { it !== oldMesh.uvs && it.size == residentVertexCount * 2 }
		actions.add(DrawableAction.Keep(drawable, positions, uvs, influenceRests))
	}

	// Anything resident with no action is gone from the model.  A Reupload is an ACTION, so a drawable that
	// is freed and then fails to re-upload cannot also appear here - which is what stops the free happening
	// twice, and with it the chance of the second free hitting a GL name the driver has since recycled.
	val actioned = actions.mapTo(HashSet(actions.size)) { it.drawableId }
	val removed = residentVertexCountById.keys.filter { it !in actioned }

	return ModelDiff(actions, removed)
}

/**
 * The rest position arrays a skin's influences moved to, when two skins differ in nothing else: the same
 * influences in the same order, each with the member, weight, and offset arrays it had.
 *
 * Arrays compare by instance, as the mesh's do: the edit path is copy-on-write, so an influence an edit left
 * alone keeps its exact arrays.
 *
 * @param SkinBinding previous The skin the resident was uploaded with.
 * @param SkinBinding next The edited skin.
 * @return List<FloatArray?>? One entry per influence, the new rest positions where they changed and null where
 *   they did not; or null when the skins differ in anything but rest positions.
 */
private fun movedRestsOf(previous: SkinBinding, next: SkinBinding): List<FloatArray?>? {
	if (previous.influences.size != next.influences.size) {
		return null
	}

	val rests = ArrayList<FloatArray?>(next.influences.size)

	for ((influenceIndex, influence) in next.influences.withIndex()) {
		val before = previous.influences[influenceIndex]

		if (influence.deformerId != before.deformerId ||
			influence.vertices !== before.vertices ||
			influence.weights !== before.weights ||
			influence.offsetGrid !== before.offsetGrid ||
			influence.restPositions.size != before.restPositions.size
		) {
			return null
		}

		rests.add(influence.restPositions.takeIf { positions -> positions !== before.restPositions })
	}

	return rests
}