package org.umamo.ui.transform

import org.umamo.edit.Pose
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.render.eval.DrawableSpaceResolver
import org.umamo.render.eval.ParentSpaceMapping
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel

/*
 * The spaces a drawable's geometry lives in, and the round trip between them.
 *
 * Every caller that transforms a whole drawable - the object gizmo's G / S / R, the Shift+S snaps, the
 * Properties Transform rows - needs the same capture (the rest arrays, the posed local shape, and that shape
 * through the deformer chain into world) and ends with the same write-back (invert the transformed world
 * shape to local and difference it onto the base, then move the canvas mesh by the same world movement).
 * The capture is easy to get subtly wrong, because neither rest array is the displayed shape for a
 * keyformed drawable and the difference is what carries the edit across that gap.
 *
 * A skinned drawable rests in more spaces than its parent's.  Each vertex is drawn at a blend of where its
 * parent puts it and where each deformer it is weighted to puts it, so its capture holds every one of those
 * shares, and its write-back moves each share as far in world space as the vertex moved.  The blend then
 * moves by exactly that, whatever the weights, and shares that rested apart keep the gap between them.
 *
 * Lives in :ui rather than :edit because the mapping comes from :render's evaluator, and :edit and :render
 * are siblings over :runtime - :edit cannot see it.
 */

/**
 * One drawable captured in every space at a fixed pose.
 *
 * The arrays are snapshots, not live views: a gesture captures once at the start and transforms the
 * captured [world] every frame, so an in-flight preview never compounds on its own output.
 *
 * @property DrawableId         drawableId The captured drawable.
 * @property ParentSpaceMapping mapping    The local<->world mapping for the deformer chain at this pose.
 * @property FloatArray         canvas     The canvas editable mesh (DrawableMesh.positions).
 * @property FloatArray         local      The keyform-space base the deltas are measured from (DrawableMesh.localPositions);
 *   the same instance as [canvas] when the mesh shares one array.
 * @property FloatArray         displayed  The posed LOCAL shape - [local] plus the keyform blend; equals [local] for a
 *   drawable with no keyform grid.
 * @property FloatArray         world      What the viewport shows: [displayed] projected through the deformer chain, and for a
 *   skinned drawable that blended with its influences' shares by weight.
 * @property SkinWorldGeometry? skin       A skinned drawable's shares, or null for a drawable with no skin.
 */
internal class DrawableWorldGeometry(
	val drawableId: DrawableId,
	val mapping: ParentSpaceMapping,
	val canvas: FloatArray,
	val local: FloatArray,
	val displayed: FloatArray,
	override val world: FloatArray,
	val skin: SkinWorldGeometry? = null,
) : OwnerWorldGeometry {
	override val owner: ElementOwner = ElementOwner.Drawable(drawableId)

	/**
	 * Inverts a transformed WORLD shape back onto the rest arrays - the write-back every whole-drawable
	 * transform ends with.  The inverse through the deformer chain is exact only at the neutral pose, which
	 * is why callers gate on isPoseNeutral.
	 *
	 * @param FloatArray transformedWorld The reshaped world positions.
	 * @param Set<Int>   indices          The vertices the transform touched (the whole mesh for an object transform).
	 * @return MeshRestPositions The new canvas mesh and base (fresh arrays) and, under a skin, where each
	 *   influence's members now rest.
	 */
	fun worldToRest(transformedWorld: FloatArray, indices: Set<Int> = allIndices): MeshRestPositions {
		val skinned = skin
		// Under a skin the vertex is drawn at a blend, so the parent's share of it goes as far as the vertex went.
		val parentTarget = if (skinned == null) transformedWorld else movedAsFar(skinned.parentWorld, transformedWorld, world, indices)
		val transformedLocal = mapping.worldToLocalLinearized(parentTarget, displayed, indices)
		val newLocal = movementOnto(local, transformedLocal, displayed)
		val influenceRests = skinned?.influences?.map { influence -> influence.restMovedWith(transformedWorld, world, indices) }

		if (local === canvas) {
			return MeshRestPositions.shared(newLocal, influenceRests)
		}

		val newCanvas = canvas.copyOf()

		// The canvas mesh moves by the world movement itself, the space it is drawn in, with the y flip undone.
		for (vertexIndex in indices) {
			val xIndex = vertexIndex * 2

			if (xIndex + 1 >= newCanvas.size || xIndex + 1 >= transformedWorld.size || xIndex + 1 >= world.size) {
				continue
			}

			newCanvas[xIndex] = canvas[xIndex] + (transformedWorld[xIndex] - world[xIndex])
			newCanvas[xIndex + 1] = canvas[xIndex + 1] - (transformedWorld[xIndex + 1] - world[xIndex + 1])
		}

		return MeshRestPositions(newCanvas, newLocal, influenceRests)
	}

	/**
	 * A copy of this capture whose arrays nothing else holds, for a gesture that must transform a fixed
	 * snapshot.  A mesh that shares one array for its canvas mesh and base keeps sharing it in the copy,
	 * which is what lets [worldToRest] write the pair back as one array.
	 *
	 * @return DrawableWorldGeometry The copy.
	 */
	override fun frozen(): DrawableWorldGeometry {
		val canvasCopy = canvas.copyOf()
		val localCopy = if (local === canvas) canvasCopy else local.copyOf()

		// A skin's shares are arrays the capture made or the model's stored ones, which nothing writes, so they stay shared.
		return DrawableWorldGeometry(drawableId, mapping, canvasCopy, localCopy, displayed.copyOf(), world.copyOf(), skin)
	}
}

/**
 * A skinned drawable's shares in its capture: where its parent alone would put each vertex, and each influence's
 * members.
 *
 * @property FloatArray                   parentWorld The drawable's posed local shape through its parent's chain, interleaved x, z.
 * @property List<InfluenceWorldGeometry> influences  The skin's influences, in its order.
 */
internal class SkinWorldGeometry(
	val parentWorld: FloatArray,
	val influences: List<InfluenceWorldGeometry>,
)

/**
 * One influence of a skinned drawable in its capture: its members in the influence's deformer's space, and where
 * that deformer alone would put them.
 *
 * @property ParentSpaceMapping? mapping   The local<->world mapping of the influence's deformer at the pose, or null
 *   when the pose hides it, which only an influence with no members survives.
 * @property IntArray            vertices  The member vertices, as indices into the drawable's mesh.
 * @property FloatArray          rest      The members' stored rest positions (SkinInfluence.restPositions).
 * @property FloatArray          displayed The members' posed positions in the deformer's space: [rest] plus the blend of
 *   their keyed offsets.
 * @property FloatArray          world [displayed] through the deformer's chain, interleaved x, z in member order.
 */
internal class InfluenceWorldGeometry(
	val mapping: ParentSpaceMapping?,
	val vertices: IntArray,
	val rest: FloatArray,
	val displayed: FloatArray,
	val world: FloatArray,
) {
	/**
	 * The rest positions that move this influence's members with the drawable's vertices: each member of a moved
	 * vertex goes as far in world space as the vertex did, then back through the deformer's chain onto its rest
	 * position.
	 *
	 * @param FloatArray transformedWorld The drawable's reshaped world positions.
	 * @param FloatArray capturedWorld    The drawable's world positions as captured.
	 * @param Set<Int>   indices          The vertices the transform touched.
	 * @return FloatArray The members' new rest positions, or [rest] itself when none of them moved.
	 */
	fun restMovedWith(transformedWorld: FloatArray, capturedWorld: FloatArray, indices: Set<Int>): FloatArray {
		val space = mapping ?: return rest
		val target = world.copyOf()
		val movedMembers = HashSet<Int>()

		for (memberIndex in vertices.indices) {
			val xIndex = vertices[memberIndex] * 2

			if (vertices[memberIndex] !in indices || xIndex + 1 >= transformedWorld.size || xIndex + 1 >= capturedWorld.size) {
				continue
			}

			target[memberIndex * 2] += transformedWorld[xIndex] - capturedWorld[xIndex]
			target[memberIndex * 2 + 1] += transformedWorld[xIndex + 1] - capturedWorld[xIndex + 1]
			movedMembers.add(memberIndex)
		}

		if (movedMembers.isEmpty()) {
			return rest
		}

		return movementOnto(rest, space.worldToLocalLinearized(target, displayed, movedMembers), displayed)
	}
}

/**
 * Captures [drawableId] in every space at [pose].
 *
 * Null when the drawable carries no mesh, or when it has no world mapping at all - which happens when an
 * ancestor is hidden, or, for a skinned drawable, when the pose hides a deformer that holds its members.  A
 * caller sweeping a selection should SKIP a null rather than abort, so one hidden drawable does not block a
 * gesture over the others - and should sweep through [captureDrawableWorlds], since this builds a resolver, and
 * so bakes the drawable's deformer chain, per call.
 *
 * @param PuppetModel           model      The document model.
 * @param Pose                  pose       The parameter values to capture at.
 * @param DrawableId            drawableId The drawable to capture.
 * @param DeformerFormOverrides forms      Forms standing in for deformers' grid blends at the pose; empty for none.
 * @return DrawableWorldGeometry? The capture, or null when the drawable has no mesh, no mapping, or, under a skin,
 *   no world positions at the pose.
 */
internal fun captureDrawableWorld(
	model: PuppetModel,
	pose: Pose,
	drawableId: DrawableId,
	forms: DeformerFormOverrides = DeformerFormOverrides.Empty,
): DrawableWorldGeometry? = captureThrough(DrawableSpaceResolver(model, pose, forms, listOf(drawableId)), drawableId)

/**
 * Captures every drawable of [drawableIds] in every space at [pose] through ONE resolver, so the
 * deformer worlds over them bake once for the batch rather than once per drawable as a loop over
 * [captureDrawableWorld] would.  Each capture is [captureDrawableWorld]'s answer for that drawable.
 *
 * @param PuppetModel           model       The document model.
 * @param Pose                  pose        The parameter values to capture at.
 * @param Iterable<DrawableId>  drawableIds The drawables to capture.
 * @param DeformerFormOverrides forms       Forms standing in for deformers' grid blends at the pose; empty for none.
 * @return List<DrawableWorldGeometry> The captures in request order, without the drawables that have
 *   no mesh, no mapping, or, under a skin, no world positions at the pose.
 */
internal fun captureDrawableWorlds(
	model: PuppetModel,
	pose: Pose,
	drawableIds: Iterable<DrawableId>,
	forms: DeformerFormOverrides = DeformerFormOverrides.Empty,
): List<DrawableWorldGeometry> {
	val requested = drawableIds as? Collection<DrawableId> ?: drawableIds.toList()
	val resolver = DrawableSpaceResolver(model, pose, forms, requested)

	return requested.mapNotNull { drawableId -> captureThrough(resolver, drawableId) }
}

/**
 * The capture itself, over a resolver the caller built: the stored rest arrays, the mapping, the posed local
 * shape (the base itself when the pose leaves the grid), and that shape through the chain; under a skin, also each
 * influence's members and the blended world the viewport draws.
 *
 * @param DrawableSpaceResolver resolver   The (model, pose) the capture reads.
 * @param DrawableId            drawableId The drawable to capture.
 * @return DrawableWorldGeometry? The capture, or null when the drawable has no mesh, no mapping, or, under a skin,
 *   no world positions at the pose.
 */
private fun captureThrough(resolver: DrawableSpaceResolver, drawableId: DrawableId): DrawableWorldGeometry? {
	val drawable = resolver.drawable(drawableId) ?: return null
	val mesh = drawable.mesh ?: return null
	val mapping = resolver.mapping(drawableId) ?: return null
	val displayed = resolver.localPosed(drawableId) ?: mesh.localPositions
	val parentWorld = mapping.localToWorld(displayed)
	val binding = drawable.skin ?: return DrawableWorldGeometry(drawableId, mapping, mesh.positions, mesh.localPositions, displayed, parentWorld)
	// A skinned drawable is drawn where its parent and its influences put it together, and not at all at a pose
	// that hides one of them.
	val world = resolver.worldPosed(drawableId) ?: return null
	val influences =
		binding.influences.map { influence ->
			val influenceMapping = resolver.influenceMapping(drawableId, influence.deformerId)
			val posed = resolver.influenceLocalPosed(drawableId, influence.deformerId) ?: influence.restPositions

			InfluenceWorldGeometry(influenceMapping, influence.vertices, influence.restPositions, posed, influenceMapping?.localToWorld(posed) ?: FloatArray(posed.size))
		}

	return DrawableWorldGeometry(drawableId, mapping, mesh.positions, mesh.localPositions, displayed, world, SkinWorldGeometry(parentWorld, influences))
}

/**
 * [points] with each vertex of [indices] moved as far as it moved from [before] to [after]: how one share of a
 * skinned vertex follows the vertex.
 *
 * @param FloatArray points  The share's world positions, interleaved, one per vertex.
 * @param FloatArray after   The vertices' world positions after the move.
 * @param FloatArray before  The vertices' world positions before it.
 * @param Set<Int>   indices The vertices that moved.
 * @return FloatArray The share's moved positions (a fresh array).
 */
private fun movedAsFar(points: FloatArray, after: FloatArray, before: FloatArray, indices: Set<Int>): FloatArray {
	val moved = points.copyOf()

	for (vertexIndex in indices) {
		val xIndex = vertexIndex * 2

		if (xIndex + 1 >= moved.size || xIndex + 1 >= after.size || xIndex + 1 >= before.size) {
			continue
		}

		moved[xIndex] += after[xIndex] - before[xIndex]
		moved[xIndex + 1] += after[xIndex + 1] - before[xIndex + 1]
	}

	return moved
}

/**
 * Transfers a displayed-shape movement onto the base: `newBase = base + (after - before)`.  The rest shape a
 * rigger sees is base + the neutral keyform blend; because the blend cancels out of the subtraction, the
 * moved rest shape re-renders exactly at `after` while only the base is written - no keyform cell is
 * touched, and blend-shape deltas (relative to the base) follow the edit.  For a grid-less drawable
 * `before` equals the base, so this degenerates to `newBase = after`.
 *
 * @param FloatArray base   The base captured at gesture start.
 * @param FloatArray after  The transformed displayed shape.
 * @param FloatArray before The displayed shape captured at gesture start.
 * @return FloatArray The new base (a fresh array).
 */
private fun movementOnto(base: FloatArray, after: FloatArray, before: FloatArray): FloatArray =
	FloatArray(base.size) { coordIndex ->
		if (coordIndex < after.size && coordIndex < before.size) {
			base[coordIndex] + after[coordIndex] - before[coordIndex]
		} else {
			base[coordIndex]
		}
	}