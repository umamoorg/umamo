package org.umamo.ui.transform

import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshTopology
import org.umamo.edit.Pose
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.isSameShape
import org.umamo.render.eval.DrawableSpaceResolver
import org.umamo.render.eval.ParentSpaceMapping
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.fitAffine

/*
 * Coordinate-space captures and write-backs for transforming whole drawables (object gizmos, snaps,
 * and Properties Transform rows).  Captures include rest arrays, posed local shape, and world positions
 * through the deformer chain (plus per-influence shares for skinned drawables).
 *
 * Lives in :ui because it depends on :render's evaluator, which :edit cannot see.
 */

/**
 * One drawable captured in every space at a fixed pose.
 *
 * The arrays are snapshots, not live views: a gesture captures once at the start and transforms the
 * captured [world] every frame, so an in-flight preview never compounds on its own output.
 *
 * @property DrawableId         drawableId   The captured drawable.
 * @property ParentSpaceMapping mapping      The local<->world mapping for the deformer chain at this pose.
 * @property FloatArray         canvas       The canvas editable mesh (DrawableMesh.positions).
 * @property FloatArray         local        The keyform-space base the deltas are measured from (DrawableMesh.localPositions);
 *                                           the same instance as [canvas] when the mesh shares one array.
 * @property FloatArray         defaultLocal The default form (DrawableMesh.defaultPositions), a base like [local]; the same instance
 *                                           as [local] when the mesh is at its default form.
 * @property FloatArray         displayed    The posed LOCAL shape - [local] plus the keyform blend; equals [local] for a
 *                                           drawable with no keyform grid.
 * @property FloatArray         world        What the viewport shows: [displayed] projected through the deformer chain, and for a
 *                                           skinned drawable that blended with its influences' shares by weight.
 * @property SkinWorldGeometry? skin         A skinned drawable's shares, or null for a drawable with no skin.
 */
internal class DrawableWorldGeometry(
	val drawableId: DrawableId,
	val mapping: ParentSpaceMapping,
	val canvas: FloatArray,
	val local: FloatArray,
	val defaultLocal: FloatArray,
	val displayed: FloatArray,
	override val world: FloatArray,
	val skin: SkinWorldGeometry? = null,
) : OwnerWorldGeometry {
	override val owner: ElementOwner = ElementOwner.Drawable(drawableId)

	/**
	 * Inverts a transformed world shape back onto the rest arrays.  Exact only at the neutral pose,
	 * so callers gate on `isPoseNeutral`.  This is a reshape, which leaves the default form where it was; a move of
	 * the whole drawable goes through [movedObjectToRest].
	 *
	 * @param FloatArray transformedWorld The reshaped world positions.
	 * @param Set<Int>   indices          The vertices the transform touched.
	 * @return MeshRestPositions The new canvas mesh, base, and (under a skin) updated influence rests.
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
	 * Inverts a move of the whole drawable back onto the rest arrays ([worldToRest]), and puts its default form
	 * through the same move.
	 *
	 * @param FloatArray transformedWorld The moved world positions, which are [transform] of [world].
	 * @param Function   transform        The move, over any interleaved world positions with one pair per vertex.
	 * @return MeshRestPositions The new rest arrays, default form included.
	 */
	fun movedObjectToRest(transformedWorld: FloatArray, transform: (FloatArray) -> FloatArray): MeshRestPositions {
		val rest = worldToRest(transformedWorld)
		val movedDefault = if (defaultLocal === local) rest.localPositions else defaultThrough(transform)

		return MeshRestPositions(rest.positions, rest.localPositions, rest.influenceRests, movedDefault)
	}

	/**
	 * The rest arrays with [indices] back at their default form: the base takes the stored values themselves, while the
	 * canvas mesh and a skin's influences go as far as the base's move carries the drawn vertex.
	 *
	 * @param Set<Int> indices The vertices to put back.
	 * @return MeshRestPositions? The new rest arrays, or null when every one of [indices] is there already.
	 */
	fun backAtDefault(indices: Set<Int>): MeshRestPositions? {
		val base = local.copyOf()

		for (vertexIndex in indices) {
			defaultLocal.copyInto(base, vertexIndex * 2, vertexIndex * 2, vertexIndex * 2 + 2)
		}

		if (isSameShape(base, local)) {
			return null
		}

		val rest = worldToRest(drawnFrom(mapping.localToWorld(posed(base)), indices), indices)
		// A mesh all of whose vertices are back shares one array with its default form, as a mesh nobody reshaped does.
		val newLocal = if (base.contentEquals(defaultLocal)) defaultLocal else base

		return if (local === canvas) MeshRestPositions.shared(newLocal, rest.influenceRests) else MeshRestPositions(rest.positions, newLocal, rest.influenceRests)
	}

	/**
	 * The mesh's UV layout in world space, each connected piece placed where it fits its default form best.  A mesh laid
	 * over its art and since only moved, turned, or scaled gets the shape it was laid out in.
	 *
	 * @param DrawableMesh mesh The captured drawable's mesh.
	 * @return FloatArray? Where the layout puts every vertex, or null when no piece's UVs have a shape, as on one line.
	 */
	fun uvShapeWorld(mesh: DrawableMesh): FloatArray? {
		val default = defaultWorld()

		if (mesh.uvs.size != default.size) {
			return null
		}

		// A piece with no shape of its own, such as a lone vertex, stays at its default form.
		val shape = default.copyOf()
		var hasShape = false

		// A duplicated piece has the UVs of the piece it was copied from, so one fit over both would stretch each
		// towards the other.
		for (piece in MeshTopology.selectionIslands(ElementTopology.ofMesh(mesh).adjacency, allIndices)) {
			val vertices = piece.toIntArray()
			val uvs = FloatArray(vertices.size * 2) { component -> mesh.uvs[vertices[component / 2] * 2 + component % 2] }
			val target = FloatArray(vertices.size * 2) { component -> default[vertices[component / 2] * 2 + component % 2] }
			val placement = fitAffine(uvs, target) ?: continue
			val placed = applyAffine(uvs, placement)
			hasShape = true

			for ((pieceIndex, vertexIndex) in vertices.withIndex()) {
				placed.copyInto(shape, vertexIndex * 2, pieceIndex * 2, pieceIndex * 2 + 2)
			}
		}

		return if (hasShape) shape else null
	}

	/**
	 * The rest arrays with [indices] at the places [uvShape] gives them.  Where the layout is the default form, they go
	 * back to that instead, whose stored values are the exact ones.
	 *
	 * @param FloatArray uvShape The UV layout in world space ([uvShapeWorld]).
	 * @param Set<Int>   indices The vertices to put there.
	 * @return MeshRestPositions? The new rest arrays, or null when every one of [indices] is there already.
	 */
	fun backAtUvShape(uvShape: FloatArray, indices: Set<Int>): MeshRestPositions? {
		if (isSameShape(uvShape, defaultWorld())) {
			return backAtDefault(indices)
		}

		val target = world.copyOf()

		for (vertexIndex in indices) {
			uvShape.copyInto(target, vertexIndex * 2, vertexIndex * 2, vertexIndex * 2 + 2)
		}

		return if (isSameShape(target, world)) null else worldToRest(target, indices)
	}

	/**
	 * Where the viewport would draw the default form at the captured pose.
	 *
	 * @return FloatArray The world positions, interleaved; [world] itself for a mesh at its default form.
	 */
	private fun defaultWorld(): FloatArray = if (defaultLocal === local) world else drawnFrom(mapping.localToWorld(posed(defaultLocal)), allIndices)

	/**
	 * A base as the captured pose shows it: with what the keyforms add to [local] added to it.
	 *
	 * @param FloatArray base The base, in the keyforms' space.
	 * @return FloatArray The posed shape (a fresh array).
	 */
	private fun posed(base: FloatArray): FloatArray = FloatArray(base.size) { coordIndex -> base[coordIndex] + (displayed[coordIndex] - local[coordIndex]) }

	/**
	 * Where [indices] are drawn when the parent alone would put them at [parentShare].  A skin draws a vertex at a blend,
	 * so there it goes as far as the parent's share of it does.
	 *
	 * @param FloatArray parentShare The parent's share of every vertex, in world space.
	 * @param Set<Int>   indices     The vertices to place.
	 * @return FloatArray The world positions; [parentShare] itself for a drawable with no skin.
	 */
	private fun drawnFrom(parentShare: FloatArray, indices: Set<Int>): FloatArray =
		skin?.let { skinned -> movedAsFar(world, parentShare, skinned.parentWorld, indices) } ?: parentShare

	/**
	 * Inverts the placing of new vertices back onto the rest arrays ([worldToRest]).  A vertex just made has no other
	 * shape to go back to, so its default form goes as far as its base does.
	 *
	 * @param FloatArray transformedWorld The world positions with the new vertices in place.
	 * @param Set<Int>   newVertices      The vertices being placed.
	 * @return MeshRestPositions The new rest arrays, default form included.
	 */
	fun newVerticesToRest(transformedWorld: FloatArray, newVertices: Set<Int>): MeshRestPositions {
		val rest = worldToRest(transformedWorld, newVertices)
		val placedDefault = if (defaultLocal === local) rest.localPositions else movedAsFar(defaultLocal, rest.localPositions, local, newVertices)

		return MeshRestPositions(rest.positions, rest.localPositions, rest.influenceRests, placedDefault)
	}

	/**
	 * The default form after [transform] moves the shape the viewport would draw of it at the captured pose.
	 *
	 * @param Function transform The move, over interleaved world positions.
	 * @return FloatArray The moved default form (a fresh array).
	 */
	private fun defaultThrough(transform: (FloatArray) -> FloatArray): FloatArray {
		val blended = posed(defaultLocal)
		val parentShare = mapping.localToWorld(blended)
		val everyVertex = allIndices
		// Under a skin the move is read off where the blend would draw the default form, and the parent's share goes as far.
		val drawn = drawnFrom(parentShare, everyVertex)
		val target = if (skin == null) transform(drawn) else movedAsFar(parentShare, transform(drawn), drawn, everyVertex)

		return movementOnto(defaultLocal, mapping.worldToLocalLinearized(target, blended, everyVertex), blended)
	}

	/**
	 * A copy of this capture whose arrays nothing else holds, for a gesture that must transform a fixed
	 * snapshot.  A mesh that shares one array for its canvas mesh and base, or for its base and default form,
	 * keeps sharing it in the copy, which is what lets a write-back return them as one array.
	 *
	 * @return DrawableWorldGeometry The copy.
	 */
	override fun frozen(): DrawableWorldGeometry {
		val canvasCopy = canvas.copyOf()
		val localCopy = if (local === canvas) canvasCopy else local.copyOf()
		val defaultCopy = if (defaultLocal === local) localCopy else defaultLocal.copyOf()

		// A skin's shares are arrays the capture made or the model's stored ones, which nothing writes, so they stay shared.
		return DrawableWorldGeometry(drawableId, mapping, canvasCopy, localCopy, defaultCopy, displayed.copyOf(), world.copyOf(), skin)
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
 *                                         when the pose hides it, which only an influence with no members survives.
 * @property IntArray            vertices  The member vertices, as indices into the drawable's mesh.
 * @property FloatArray          rest      The members' stored rest positions (SkinInfluence.restPositions).
 * @property FloatArray          displayed The members' posed positions in the deformer's space: [rest] plus the blend of
 *                                         their keyed offsets.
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
 * Captures [drawableId] in every space at [pose], or null if it has no mesh, mapping, or posed world
 * positions.  For batches, prefer [captureDrawableWorlds] so deformer worlds are baked once.
 *
 * @param PuppetModel           model      The document model.
 * @param Pose                  pose       The parameter values to capture at.
 * @param DrawableId            drawableId The drawable to capture.
 * @param DeformerFormOverrides forms      Forms standing in for deformers' grid blends at the pose; empty for none.
 * @return DrawableWorldGeometry? The capture, or null when unavailable at the pose.
 */
internal fun captureDrawableWorld(
	model: PuppetModel,
	pose: Pose,
	drawableId: DrawableId,
	forms: DeformerFormOverrides = DeformerFormOverrides.Empty,
): DrawableWorldGeometry? = captureThrough(DrawableSpaceResolver(model, pose, forms, listOf(drawableId)), drawableId)

/**
 * Captures all drawables in [drawableIds] at [pose] through one resolver so deformer worlds bake once.
 *
 * @param PuppetModel           model       The document model.
 * @param Pose                  pose        The parameter values to capture at.
 * @param Iterable<DrawableId>  drawableIds The drawables to capture.
 * @param DeformerFormOverrides forms       Forms standing in for deformers' grid blends at the pose; empty for none.
 * @return List<DrawableWorldGeometry> The captures in request order, omitting unavailable drawables.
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
 *                                no world positions at the pose.
 */
private fun captureThrough(resolver: DrawableSpaceResolver, drawableId: DrawableId): DrawableWorldGeometry? {
	val drawable = resolver.drawable(drawableId) ?: return null
	val mesh = drawable.mesh ?: return null
	val mapping = resolver.mapping(drawableId) ?: return null
	val displayed = resolver.localPosed(drawableId) ?: mesh.localPositions
	val defaultLocal = if (mesh.isAtDefaultForm) mesh.localPositions else mesh.defaultPositions
	val parentWorld = mapping.localToWorld(displayed)
	val binding = drawable.skin ?: return DrawableWorldGeometry(drawableId, mapping, mesh.positions, mesh.localPositions, defaultLocal, displayed, parentWorld)
	// A skinned drawable is drawn where its parent and its influences put it together, and not at all at a pose
	// that hides one of them.
	val world = resolver.worldPosed(drawableId) ?: return null
	val influences =
		binding.influences.map { influence ->
			val influenceMapping = resolver.influenceMapping(drawableId, influence.deformerId)
			val posed = resolver.influenceLocalPosed(drawableId, influence.deformerId) ?: influence.restPositions

			InfluenceWorldGeometry(influenceMapping, influence.vertices, influence.restPositions, posed, influenceMapping?.localToWorld(posed) ?: FloatArray(posed.size))
		}

	return DrawableWorldGeometry(drawableId, mapping, mesh.positions, mesh.localPositions, defaultLocal, displayed, world, SkinWorldGeometry(parentWorld, influences))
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
 * Transfers a displayed-shape delta onto the base (`newBase = base + (after - before)`), so the
 * neutral keyform blend cancels out and no keyform cell is modified.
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