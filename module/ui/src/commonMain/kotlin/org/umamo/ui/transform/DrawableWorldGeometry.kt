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
 * Coordinate-space captures and write-backs for whole-drawable transforms (object gizmos, snaps, and
 * Properties Transform rows).  Captures rest arrays, posed local shape, and world positions through
 * the deformer chain, plus per-influence shares for skinned drawables.
 *
 * Lives in :ui because it needs :render's evaluator, which :edit cannot see.
 */

/**
 * One drawable captured across coordinate spaces at a fixed pose.
 *
 * Arrays are snapshots so an in-flight gesture transforms [world] without compounding on its own output.
 *
 * @property DrawableId         drawableId   The captured drawable.
 * @property ParentSpaceMapping mapping      The local<->world mapping for the deformer chain at this pose.
 * @property FloatArray         canvas       The canvas editable mesh (DrawableMesh.positions).
 * @property FloatArray         local        The keyform-space base (DrawableMesh.localPositions); same instance as
 *                                           [canvas] when shared.
 * @property FloatArray         defaultLocal The default form (DrawableMesh.defaultPositions); same instance as
 *                                           [local] when at the default form.
 * @property FloatArray         displayed    The posed local shape ([local] plus keyform blend).
 * @property FloatArray         world        The viewport world positions: [displayed] through the deformer chain,
 *                                           blended with skin influences when present.
 * @property SkinWorldGeometry? skin         A skinned drawable's shares, or null when unskinned.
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
	 * Inverts a reshaped world shape back onto the rest arrays, leaving the default form unchanged.
	 * Exact only at the neutral pose; callers gate on `isPoseNeutral`.  For moving whole drawables, use
	 * [movedObjectToRest].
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
	 * Inverts a whole-drawable move onto the rest arrays and moves the default form through [transform].
	 *
	 * @param FloatArray transformedWorld The moved world positions ([transform] applied to [world]).
	 * @param Function   transform        The move over interleaved world positions.
	 * @return MeshRestPositions The new rest arrays, default form included.
	 */
	fun movedObjectToRest(transformedWorld: FloatArray, transform: (FloatArray) -> FloatArray): MeshRestPositions {
		val rest = worldToRest(transformedWorld)
		val movedDefault = if (defaultLocal === local) rest.localPositions else defaultThrough(transform)

		return MeshRestPositions(rest.positions, rest.localPositions, rest.influenceRests, movedDefault)
	}

	/**
	 * Returns rest arrays with [indices] restored to their default form.
	 *
	 * @param Set<Int> indices The vertices to restore.
	 * @return MeshRestPositions? The new rest arrays, or null when all [indices] are already at default.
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
	 * Fits each connected UV island to its default form in world space.
	 *
	 * @param DrawableMesh mesh The captured drawable's mesh.
	 * @return FloatArray? World positions for every vertex, or null when no island has a non-degenerate UV shape.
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
	 * Returns rest arrays placing [indices] at [uvShape], or delegates to [backAtDefault] when [uvShape]
	 * matches the default form.
	 *
	 * @param FloatArray uvShape The UV layout in world space ([uvShapeWorld]).
	 * @param Set<Int>   indices The vertices to place.
	 * @return MeshRestPositions? The new rest arrays, or null when all [indices] are already in place.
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
	 * Applies the captured keyform blend delta to [base].
	 *
	 * @param FloatArray base The base in keyform space.
	 * @return FloatArray The posed shape (a fresh array).
	 */
	private fun posed(base: FloatArray): FloatArray = FloatArray(base.size) { coordIndex -> base[coordIndex] + (displayed[coordIndex] - local[coordIndex]) }

	/**
	 * Computes where [indices] are drawn when the parent share moves to [parentShare].
	 *
	 * @param FloatArray parentShare The parent's share of every vertex, in world space.
	 * @param Set<Int>   indices     The vertices to place.
	 * @return FloatArray The world positions; [parentShare] itself when unskinned.
	 */
	private fun drawnFrom(parentShare: FloatArray, indices: Set<Int>): FloatArray =
		skin?.let { skinned -> movedAsFar(world, parentShare, skinned.parentWorld, indices) } ?: parentShare

	/**
	 * Inverts newly created vertex placements onto the rest arrays and moves their default form by the same delta.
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
	 * Returns the default form after applying [transform] to its posed world shape.
	 *
	 * @param Function transform The move over interleaved world positions.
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
	 * Returns an isolated copy of this capture, preserving array sharing between [canvas], [local], and [defaultLocal].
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
 * A skinned drawable's parent world share and influence captures.
 *
 * @property FloatArray                   parentWorld The posed local shape through the parent chain, interleaved x, z.
 * @property List<InfluenceWorldGeometry> influences  The skin's influences in order.
 */
internal class SkinWorldGeometry(
	val parentWorld: FloatArray,
	val influences: List<InfluenceWorldGeometry>,
)

/**
 * One skin influence captured in its deformer's space and in world space.
 *
 * @property ParentSpaceMapping? mapping   The deformer's local<->world mapping at the pose, or null when hidden.
 * @property IntArray            vertices  The member vertex indices into the drawable's mesh.
 * @property FloatArray          rest      The stored rest positions (SkinInfluence.restPositions).
 * @property FloatArray          displayed The posed positions in the deformer's space.
 * @property FloatArray          world [displayed] projected through the deformer's chain, interleaved x, z.
 */
internal class InfluenceWorldGeometry(
	val mapping: ParentSpaceMapping?,
	val vertices: IntArray,
	val rest: FloatArray,
	val displayed: FloatArray,
	val world: FloatArray,
) {
	/**
	 * Moves this influence's rest positions by the world delta of any touched member vertices.
	 *
	 * @param FloatArray transformedWorld The drawable's reshaped world positions.
	 * @param FloatArray capturedWorld    The drawable's captured world positions.
	 * @param Set<Int>   indices          The vertices the transform touched.
	 * @return FloatArray The updated rest positions, or [rest] itself when none moved.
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
 * Builds the capture for [drawableId] using [resolver].
 *
 * @param DrawableSpaceResolver resolver   The (model, pose) resolver.
 * @param DrawableId            drawableId The drawable to capture.
 * @return DrawableWorldGeometry? The capture, or null when the drawable has no mesh, mapping, or (under a skin)
 *                                posed world positions.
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
 * Shifts [points] at [indices] by the delta from [before] to [after].
 *
 * @param FloatArray points  The world positions to shift, interleaved.
 * @param FloatArray after   The reference positions after the move.
 * @param FloatArray before  The reference positions before the move.
 * @param Set<Int>   indices The vertices to shift.
 * @return FloatArray The shifted positions (a fresh array).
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