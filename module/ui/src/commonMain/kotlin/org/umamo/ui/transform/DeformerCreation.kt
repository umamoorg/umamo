package org.umamo.ui.transform

import org.umamo.edit.SelectionTarget
import org.umamo.edit.subtreeTargets
import org.umamo.render.ChildrenRehomed
import org.umamo.render.RehomedChildren
import org.umamo.render.childrenRehomed
import org.umamo.render.eval.ParentSpaceMapping
import org.umamo.render.eval.parentSpaceAt
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.partByDrawable

/*
 * What a deformer created over a selection wraps, and where it goes: the rules Add Warp Deformer and Add Bone
 * share.  The created deformer takes the outermost selected items, sits under their common ancestor in the active
 * item's part, and carries them from where they rest.  Reading where things rest and keeping them there are :render's,
 * which is why this sits in :ui beside the other transform lowerings.
 */

/** The normalized coordinate of a lattice's middle, the inverse's seed in a lattice parent. */
private const val LATTICE_MIDDLE = 0.5f

/**
 * The outermost wrappable items of [targets]: drawables with a mesh and deformers, without any item that a selected
 * deformer already carries (it follows its ancestor into the new deformer).  A part stands for every drawable of its
 * subtree, as Select Hierarchy expands it.
 *
 * @param PuppetModel                 model   The model.
 * @param Collection<SelectionTarget> targets The selection.
 * @return Pair The drawables and the deformers, in model order.
 */
internal fun wrappableTargets(model: PuppetModel, targets: Collection<SelectionTarget>): Pair<List<DrawableId>, List<DeformerId>> {
	val selectedDeformers = targets.filterIsInstance<SelectionTarget.Deformer>().map { target -> target.id }.filter { deformerId -> model.deformerById.containsKey(deformerId) }.toSet()
	val selectedDrawables =
		targets
			.flatMap { target ->
				when (target) {
					is SelectionTarget.Drawable -> listOf(target.id)
					is SelectionTarget.Part -> model.subtreeTargets(target).filterIsInstance<SelectionTarget.Drawable>().map { drawable -> drawable.id }
					is SelectionTarget.Deformer -> emptyList()
				}
			}.toSet()
	// A deformer's own entry heads its chain; only its ancestors decide whether a selected one carries it.
	val carried = { parentId: DeformerId? -> parentId != null && model.deformerChain(parentId).any { ancestor -> ancestor.id in selectedDeformers } }
	val drawables = model.drawables.filter { drawable -> drawable.id in selectedDrawables && drawable.mesh != null && !carried(drawable.parentDeformerId) }.map { drawable -> drawable.id }
	val deformers = model.deformers.filter { deformer -> deformer.id in selectedDeformers && !carried(deformer.parent) }.map { deformer -> deformer.id }

	return drawables to deformers
}

/**
 * The nearest deformer every one of [parents] sits under - each parent itself or one of its ancestors - or null for
 * the root.
 *
 * @param PuppetModel       model   The model.
 * @param List<DeformerId?> parents The wrapped items' parents.
 * @return DeformerId? The common ancestor, or null.
 */
internal fun commonAncestor(model: PuppetModel, parents: List<DeformerId?>): DeformerId? {
	// Each chain root first, so the common ancestor is the last entry of the longest shared prefix.
	val chains = parents.map { parentId -> parentId?.let { id -> model.deformerChain(id).map { deformer -> deformer.id }.reversed() }.orEmpty() }
	val shortest = chains.minOfOrNull { chain -> chain.size } ?: 0
	var shared: DeformerId? = null

	for (depth in 0 until shortest) {
		val candidate = chains.first()[depth]

		if (chains.any { chain -> chain[depth] != candidate }) {
			break
		}

		shared = candidate
	}

	return shared
}

/**
 * The part [target] belongs to: a drawable's part in the org tree, a deformer's own part, a part itself; null for none.
 *
 * @param PuppetModel      model  The model.
 * @param SelectionTarget? target The item.
 * @return PartId? Its part.
 */
internal fun partOf(model: PuppetModel, target: SelectionTarget?): PartId? =
	when (target) {
		is SelectionTarget.Drawable -> model.partByDrawable()[target.id]
		is SelectionTarget.Deformer -> model.deformerById[target.id]?.partId
		is SelectionTarget.Part -> target.id
		null -> null
	}

/**
 * Every world point at rest of what [drawables] and [deformers] carry: the drawables' meshes, each warp's lattice,
 * and each rotation's art - every drawable under it - or its pivot when it carries none.
 *
 * @param PuppetModel      model     The model.
 * @param List<DrawableId> drawables The wrapped drawables.
 * @param List<DeformerId> deformers The wrapped deformers.
 * @return FloatArray The world points, interleaved x, z.
 */
internal fun carriedWorldPoints(model: PuppetModel, drawables: List<DrawableId>, deformers: List<DeformerId>): FloatArray {
	val rotationArt =
		deformers
			.filter { deformerId -> model.deformerById[deformerId] is Deformer.Rotation }
			.flatMap { rotationId ->
				model.drawables.filter { drawable -> drawable.mesh != null && drawable.parentDeformerId?.let { parentId -> model.deformerChain(parentId).any { ancestor -> ancestor.id == rotationId } } == true }.map { drawable -> drawable.id }
			}
	val meshes = captureDrawableWorlds(model, emptyMap(), (drawables + rotationArt).distinct()).map { geometry -> geometry.world }
	val lattices = deformers.mapNotNull { deformerId -> if (model.deformerById[deformerId] is Deformer.Warp) warpLatticeAt(model, emptyMap(), deformerId)?.world else null }
	val bareRotations =
		deformers
			.filter { deformerId -> model.deformerById[deformerId] is Deformer.Rotation && rotationArt.none { drawableId -> model.drawables.first { drawable -> drawable.id == drawableId }.parentDeformerId?.let { parentId -> model.deformerChain(parentId).any { ancestor -> ancestor.id == deformerId } } == true } }
			.mapNotNull { rotationId -> parentSpaceAt(model, rotationId)?.localToWorld(floatArrayOf(0f, 0f)) }

	return buildList {
		addAll(meshes)
		addAll(lattices)
		addAll(bareRotations)
	}.fold(FloatArray(0)) { all, points -> all + points }
}

/**
 * The world-axis bounds of a point set.
 *
 * @property Float minX The left edge.
 * @property Float maxX The right edge.
 * @property Float minZ The bottom edge.
 * @property Float maxZ The top edge.
 */
internal class WorldBox(val minX: Float, val maxX: Float, val minZ: Float, val maxZ: Float) {
	companion object {
		/**
		 * The bounds of [points].
		 *
		 * @param FloatArray points Interleaved x, z.
		 * @return WorldBox The bounds.
		 */
		fun of(points: FloatArray): WorldBox {
			var minX = Float.POSITIVE_INFINITY
			var maxX = Float.NEGATIVE_INFINITY
			var minZ = Float.POSITIVE_INFINITY
			var maxZ = Float.NEGATIVE_INFINITY

			for (pointIndex in 0 until points.size / 2) {
				minX = minOf(minX, points[pointIndex * 2])
				maxX = maxOf(maxX, points[pointIndex * 2])
				minZ = minOf(minZ, points[pointIndex * 2 + 1])
				maxZ = maxOf(maxZ, points[pointIndex * 2 + 1])
			}

			return WorldBox(minX, maxX, minZ, maxZ)
		}
	}
}

/**
 * This model with the created [deformer] added to its deformer list: before the first of the [wrapped] deformers, so
 * a parent is listed ahead of what it carries, or at the end when it wraps none.
 *
 * @param Deformer         deformer The created deformer.
 * @param List<DeformerId> wrapped  The deformers it will carry.
 * @return PuppetModel The model with the deformer listed.
 */
internal fun PuppetModel.withDeformerBeforeWrapped(deformer: Deformer, wrapped: List<DeformerId>): PuppetModel {
	val insertAt = deformers.indexOfFirst { candidate -> candidate.id in wrapped }.takeIf { index -> index >= 0 } ?: deformers.size

	return copy(deformers = deformers.toMutableList().apply { add(insertAt, deformer) })
}

/**
 * [model] with [drawables] and [deformers] re-parented under the created deformer [parentId], each kept where it
 * rests, keyed motion included.
 *
 * @param PuppetModel      model     The model, which already lists the created deformer.
 * @param DeformerId       parentId  The created deformer.
 * @param List<DrawableId> drawables The drawables it wraps.
 * @param List<DeformerId> deformers The deformers it wraps.
 * @return ChildrenRehomed The model with the wrapped items under it, and the ones that could not be kept in place.
 */
internal fun wrappedUnder(model: PuppetModel, parentId: DeformerId, drawables: List<DrawableId>, deformers: List<DeformerId>): ChildrenRehomed {
	val reparented =
		model.copy(
			drawables = model.drawables.map { drawable -> if (drawable.id in drawables) drawable.copy(parentDeformerId = parentId) else drawable },
			deformers =
				model.deformers.map { deformer ->
					when {
						deformer.id !in deformers -> deformer
						deformer is Deformer.Warp -> deformer.copy(parent = parentId)
						deformer is Deformer.Rotation -> deformer.copy(parent = parentId)
						else -> deformer
					}
				},
		)

	return childrenRehomed(model, reparented, RehomedChildren(drawables, deformers))
}

/**
 * [world] mapped into [parentSpace]'s coordinates: where a created deformer's points go in the space of the parent it
 * is created under.
 *
 * @param ParentSpaceMapping parentSpace The created deformer's parent space at rest.
 * @param FloatArray         world       The points in world space, interleaved x, z.
 * @return FloatArray The points in the parent's coordinates.
 */
internal fun worldPointsIntoParent(parentSpace: ParentSpaceMapping, world: FloatArray): FloatArray {
	// A lattice parent's inverse starts from its middle; the root's and a rotation's are closed-form.
	val seed = if (parentSpace.isLattice) FloatArray(world.size) { LATTICE_MIDDLE } else world

	return parentSpace.worldToLocalLinearized(world, seed, (0 until world.size / 2).toSet())
}