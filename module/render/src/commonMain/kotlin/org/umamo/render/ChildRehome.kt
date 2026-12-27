package org.umamo.render

import org.umamo.render.eval.PI_F
import org.umamo.render.eval.ParentSpaceMapping
import org.umamo.render.eval.PoseParameters
import org.umamo.render.eval.SINGULAR_DETERMINANT
import org.umamo.render.eval.addWarpBlendDeltas
import org.umamo.render.eval.parentSpaceAt
import org.umamo.render.eval.rotationBlendDeltas
import org.umamo.render.eval.sampleMeshLocal
import org.umamo.render.eval.warpGridLattice
import org.umamo.render.eval.wrapRadians
import org.umamo.runtime.eval.rotationFormAt
import org.umamo.runtime.keyform.withEveryLatticeMapped
import org.umamo.runtime.keyform.withEveryPivotMapped
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationForm
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.drawablesInfluencedBy
import kotlin.math.abs

/*
 * Keeping children where they rest across a change of the space they are stored in.
 *
 * Whatever lives under a deformer is stored in that deformer's space: the canvas with no parent, a warp's normalized
 * lattice, a rotation's affine frame.  Changing that space - reshaping or resizing the warp, editing a bone's rest,
 * re-parenting the child, deleting its parent so it falls to the grandparent, wrapping it in a new warp - would move
 * it, so each child is re-expressed in its new space so it rests exactly where it rested.  Grandchildren then follow
 * at rest too, because their parent's world at rest is unchanged.  The one thing a kept child still passes on
 * differently is scale: a warp hands the bones it carries the scale of its own parent, so those bones take a change
 * of it up in their own scale.
 *
 * A skinned drawable stores more than its parent's share: the members of each influence rest in that influence's
 * deformer's space.  So a change of a deformer's own space re-expresses the members weighted to it as it does its
 * children, and they rest where they rested.  A change of the drawable's parent converts the parent's share alone.
 *
 * A keyed child also stores its motion in its parent's coordinates, so re-expressing only its rest would stretch that
 * motion with the change.  Each keyed offset is re-mapped through the local stretch at its rest point instead - the
 * new space's Jacobian inverse times the old one's - so the motion keeps its on-screen size and direction: exact at
 * rest, exact everywhere between affine spaces, approximate on a strongly curved lattice.
 */

/**
 * How far, in canvas pixels, a re-expressed point may land from the world point it was re-expressed from.  Above the
 * warp inverse's own convergence (1e-5 of the lattice's span) for any lattice up to ten thousand pixels across, and far
 * below the whole pixels a point the inverse could not reach misses by.
 */
internal const val LANDING_TOLERANCE_PX = 0.1f

/** The normalized lattice coordinate of a lattice's middle, the inverse's seed when the old coordinates mean nothing. */
private const val LATTICE_MIDDLE = 0.5f

/**
 * Whether a space holds one point where it is meant to be: it lands within [LANDING_TOLERANCE_PX] of its world point,
 * and the space is not singular there, as a bone scaled to nothing is everywhere, its own pivot included.
 *
 * @param FloatArray landed     Where the space puts the points, interleaved.
 * @param FloatArray world      Where the points are meant to be, interleaved.
 * @param Int        pointIndex The point.
 * @param FloatArray jacobian   The space's Jacobian at the point, row-major.
 * @return Boolean True when the point holds.
 */
private fun holdsPoint(landed: FloatArray, world: FloatArray, pointIndex: Int, jacobian: FloatArray): Boolean =
	abs(landed[pointIndex * 2] - world[pointIndex * 2]) <= LANDING_TOLERANCE_PX &&
		abs(landed[pointIndex * 2 + 1] - world[pointIndex * 2 + 1]) <= LANDING_TOLERANCE_PX &&
		abs(jacobian[0] * jacobian[3] - jacobian[1] * jacobian[2]) >= SINGULAR_DETERMINANT

/**
 * Which of the points this space's inverse gave for some world points are places to rest at.  The inverse hands back its
 * best guess for a point it cannot reach, and a guess stored as a rest would move the art.
 *
 * @param FloatArray local The points in this space, interleaved, as the inverse gave them.
 * @param FloatArray world The world points they were asked for, interleaved.
 * @return BooleanArray One answer per point: true where the space puts the point at its world point.
 */
fun ParentSpaceMapping.pointsHeld(local: FloatArray, world: FloatArray): BooleanArray {
	val landed = localToWorld(local)
	val jacobian = FloatArray(4)

	return BooleanArray(local.size / 2) { pointIndex ->
		jacobianAt(local[pointIndex * 2], local[pointIndex * 2 + 1], jacobian)
		holdsPoint(landed, world, pointIndex, jacobian)
	}
}

/**
 * [drawable]'s own keyed shape as the members of an influence hold it: what a vertex brings along when it is weighted to
 * a deformer, so that it goes on playing the shape the parent gave it.
 *
 * Each key says how far it moves a vertex from where the default pose draws it, and not from the drawable's base.  So at
 * the default pose the offsets are nothing, and a vertex rests in one place whether it brings them or not.
 *
 * @param PuppetModel        model         The model, whose defaults are the default pose.
 * @param Drawable           drawable      The drawable.
 * @param ParentSpaceMapping parentSpace   The space of its parent at the default pose.
 * @param FloatArray         posed         Its vertices in that space at the default pose, interleaved.
 * @param ParentSpaceMapping deformerSpace The space of the influence's deformer at the default pose.
 * @param FloatArray         rests         Its vertices in the deformer's space, interleaved, NaN for one the space does not hold,
 *   whose offsets are 0.
 * @return KeyformGrid<MeshDeltaForm>? The offsets of every mesh vertex on the drawable's own keys, or null for a drawable
 *   whose keys never move a vertex.
 */
fun keyedOffsetsUnder(
	model: PuppetModel,
	drawable: Drawable,
	parentSpace: ParentSpaceMapping,
	posed: FloatArray,
	deformerSpace: ParentSpaceMapping,
	rests: FloatArray,
): KeyformGrid<MeshDeltaForm>? {
	val grid = drawable.geometryGrid ?: return null
	val firstDeltas = grid.cells.first().form.positionDeltas

	if (grid.cells.all { cell -> cell.form.positionDeltas.contentEquals(firstDeltas) }) {
		return null
	}

	val restOffsets = sampleMeshLocal(grid, FloatArray(posed.size), PoseParameters(model, emptyMap()).paramValue) ?: return null
	val held = (0 until posed.size / 2).filter { pointIndex -> !rests[pointIndex * 2].isNaN() }
	val reached = FloatArray(rests.size) { componentIndex -> rests[componentIndex].takeUnless(Float::isNaN) ?: 0f }
	val restWorld = deformerSpace.localToWorld(reached)
	val parentWorld = parentSpace.localToWorld(posed)

	// Each key is read off where the parent puts it, and not off the parent's stretch at the rest: through a bent warp
	// the stretch is right for a short move alone.
	return KeyformGrid(
		grid.axes,
		grid.cells.map { cell ->
			val moved = FloatArray(posed.size) { componentIndex -> cell.form.positionDeltas.getOrElse(componentIndex) { 0f } - restOffsets[componentIndex] }
			val movedWorld = parentSpace.localToWorld(FloatArray(posed.size) { componentIndex -> posed[componentIndex] + moved[componentIndex] })
			val target = FloatArray(posed.size) { componentIndex -> restWorld[componentIndex] + (movedWorld[componentIndex] - parentWorld[componentIndex]) }
			val moving = held.filterTo(HashSet()) { pointIndex -> moved[pointIndex * 2] != 0f || moved[pointIndex * 2 + 1] != 0f }
			val placed = deformerSpace.worldToLocalLinearized(target, reached, moving)

			KeyformCell(cell.coordinate, MeshDeltaForm(FloatArray(posed.size) { componentIndex -> placed[componentIndex] - reached[componentIndex] }))
		},
	)
}

/**
 * One influence a rehome re-expresses: the members of a skinned drawable weighted to a deformer whose own space
 * changes.
 *
 * @property DrawableId drawableId The skinned drawable.
 * @property DeformerId deformerId The influence's deformer.
 */
class RehomedInfluence(
	val drawableId: DrawableId,
	val deformerId: DeformerId,
)

/**
 * The children a rehome re-expresses.
 *
 * @property Collection<DrawableId>       drawables  The child drawables; one without a mesh has nothing to convert.
 * @property Collection<DeformerId>       deformers  The child warps and rotations.
 * @property Collection<RehomedInfluence> influences The influences whose members rest in a space that changes.
 */
class RehomedChildren(
	val drawables: Collection<DrawableId> = emptyList(),
	val deformers: Collection<DeformerId> = emptyList(),
	val influences: Collection<RehomedInfluence> = emptyList(),
) {
	companion object {
		/**
		 * What is stored in deformer [parentId]'s space in [model]: its meshed drawables, the deformers under it, and
		 * the members of every skin weighted to it.  What a change of that deformer's own space - a reshaped lattice,
		 * a bone's edited rest - re-expresses.
		 *
		 * @param PuppetModel model    The model.
		 * @param DeformerId  parentId The deformer whose space changes.
		 * @return RehomedChildren What rests in its space.
		 */
		fun directlyUnder(model: PuppetModel, parentId: DeformerId): RehomedChildren =
			RehomedChildren(
				drawables = model.drawables.filter { drawable -> drawable.parentDeformerId == parentId && drawable.mesh != null }.map { drawable -> drawable.id },
				deformers = model.deformers.filter { deformer -> deformer.parent == parentId }.map { deformer -> deformer.id },
				influences = model.drawablesInfluencedBy(parentId).map { drawable -> RehomedInfluence(drawable.id, parentId) },
			)
	}
}

/**
 * A model whose children have been re-expressed so they rest where they rested, with the children that could not be.
 *
 * @property PuppetModel      model                The model with every child that could be re-expressed rewritten.
 * @property List<DrawableId> unconvertedDrawables The drawables left as they were, as children or in the members of
 *   an influence: hidden at the default pose, or not reachable in their new space.  Their art moves.
 * @property List<DeformerId> unconvertedDeformers The child deformers left as they were, for the same reasons.
 */
class ChildrenRehomed(
	val model: PuppetModel,
	val unconvertedDrawables: List<DrawableId>,
	val unconvertedDeformers: List<DeformerId>,
) {
	/** How many children could not be kept in place. */
	val unconvertedCount: Int get() = unconvertedDrawables.size + unconvertedDeformers.size
}

/**
 * [after] with [children] re-expressed so each rests where it rested in [before], its keyed motion keeping its
 * on-screen size and direction.
 *
 * [after] carries every change - the same parent reshaped or resized, a new parent, or none - but the children's own
 * numbers.  A child that cannot be kept in place keeps its numbers and is listed in the result.
 *
 * @param PuppetModel     before   The model before the change.
 * @param PuppetModel     after    The model after it, with the children's own numbers as they were.
 * @param RehomedChildren children The children to re-express.
 * @return ChildrenRehomed The model with its children kept in place, and those that could not be.
 */
fun childrenRehomed(before: PuppetModel, after: PuppetModel, children: RehomedChildren): ChildrenRehomed {
	if (children.drawables.isEmpty() && children.deformers.isEmpty() && children.influences.isEmpty()) {
		return ChildrenRehomed(after, emptyList(), emptyList())
	}

	val rest = PoseParameters(before, emptyMap())
	val oldSpaces = RestSpaces(before)
	val newSpaces = RestSpaces(after)
	val convertedDrawables = HashMap<DrawableId, Drawable>()
	val convertedDeformers = HashMap<DeformerId, Deformer>()
	// A set: a drawable can fail to convert as a child and again in the members of an influence.
	val unconvertedDrawables = LinkedHashSet<DrawableId>()
	val unconvertedDeformers = ArrayList<DeformerId>()

	for (drawableId in children.drawables) {
		val drawable = after.drawables.firstOrNull { candidate -> candidate.id == drawableId } ?: continue

		if (drawable.mesh == null) {
			continue
		}

		val previous = before.drawables.firstOrNull { candidate -> candidate.id == drawableId }
		val change = previous?.let { ParentChange.between(oldSpaces.of(previous.parentDeformerId), newSpaces.of(drawable.parentDeformerId)) }
		val converted = change?.drawableKeptInPlace(drawable, rest)

		if (converted == null) {
			unconvertedDrawables.add(drawableId)
		} else {
			convertedDrawables[drawableId] = converted
		}
	}

	for (influenced in children.influences) {
		// A drawable that is also a child has its parent's share converted already, and keeps that.
		val drawable = convertedDrawables[influenced.drawableId] ?: after.drawables.firstOrNull { candidate -> candidate.id == influenced.drawableId } ?: continue
		val binding = drawable.skin ?: continue
		val influence = binding.influenceOf(influenced.deformerId) ?: continue
		val change = ParentChange.between(oldSpaces.of(influenced.deformerId), newSpaces.of(influenced.deformerId))
		val converted = change?.influenceKeptInPlace(influence, rest)

		if (converted == null) {
			unconvertedDrawables.add(influenced.drawableId)
		} else {
			convertedDrawables[influenced.drawableId] = drawable.copy(skin = SkinBinding(binding.influences.map { candidate -> if (candidate === influence) converted else candidate }))
		}
	}

	for (deformerId in children.deformers) {
		val deformer = after.deformerById[deformerId] ?: continue
		val previous = before.deformerById[deformerId]
		val change = previous?.let { ParentChange.between(oldSpaces.of(previous.parent), newSpaces.of(deformer.parent)) }
		val converted =
			when (deformer) {
				is Deformer.Warp -> change?.warpKeptInPlace(deformer, rest)
				is Deformer.Rotation -> change?.rotationKeptInPlace(deformer, rest)
			}

		if (converted == null) {
			unconvertedDeformers.add(deformerId)
		} else {
			convertedDeformers[deformerId] = converted
		}
	}

	// A warp adds no scale of its own: it hands the bones it carries the scale its own parent hands it.  So a warp
	// kept in place under another parent still resizes those bones, unless each takes the change up in its own scale.
	for (deformerId in children.deformers) {
		val warp = (convertedDeformers[deformerId] as? Deformer.Warp) ?: continue
		val oldScale = oldSpaces.of(before.deformerById[deformerId]?.parent)?.inheritedScale ?: continue
		val newScale = newSpaces.of(warp.parent)?.inheritedScale ?: continue

		if (newScale == 0f || newScale == oldScale) {
			continue
		}

		for (boneId in bonesScaledThrough(after, deformerId)) {
			val bone = (convertedDeformers[boneId] ?: after.deformerById[boneId]) as? Deformer.Rotation ?: continue
			convertedDeformers[boneId] = bone.withEveryPivotMapped { pivot -> RotationPivotForm(pivot.originX, pivot.originY, pivot.angle, pivot.scale * oldScale / newScale) }
		}
	}

	return ChildrenRehomed(
		model =
			after.copy(
				drawables = after.drawables.map { drawable -> convertedDrawables[drawable.id] ?: drawable },
				deformers = after.deformers.map { deformer -> convertedDeformers[deformer.id] ?: deformer },
			),
		unconvertedDrawables = unconvertedDrawables.toList(),
		unconvertedDeformers = unconvertedDeformers,
	)
}

/**
 * The bones whose world scale warp [warpId] decides in [model]: each bone directly in it, and each in a warp it
 * carries, down to the first bone on every branch.  A bone under one of those takes its scale from that bone.
 *
 * @param PuppetModel model  The model.
 * @param DeformerId  warpId The warp.
 * @return List<DeformerId> The bones.
 */
private fun bonesScaledThrough(model: PuppetModel, warpId: DeformerId): List<DeformerId> {
	val bones = ArrayList<DeformerId>()
	val warps = ArrayDeque(listOf(warpId))

	while (warps.isNotEmpty()) {
		val carrier = warps.removeFirst()

		for (deformer in model.deformers) {
			if (deformer.parent != carrier) {
				continue
			}

			when (deformer) {
				is Deformer.Rotation -> bones.add(deformer.id)
				is Deformer.Warp -> warps.add(deformer.id)
			}
		}
	}

	return bones
}

/**
 * Each parent's space at the default pose in one model, baked once per parent however many children read it.
 *
 * @property PuppetModel model The model.
 */
private class RestSpaces(private val model: PuppetModel) {
	private val spaces = HashMap<DeformerId?, ParentSpaceMapping?>()

	/**
	 * The space under [parentId] at the default pose, or null when the pose hides it.
	 *
	 * @param DeformerId? parentId The parent, or null for the root.
	 * @return ParentSpaceMapping? The space, or null.
	 */
	fun of(parentId: DeformerId?): ParentSpaceMapping? = spaces.getOrPut(parentId) { parentSpaceAt(model, parentId) }
}

/**
 * A child's space before and after a change, both at the default pose, and how a set of points in the old space's
 * coordinates moves into the new one's.
 *
 * @property ParentSpaceMapping oldSpace The space the child was stored in.
 * @property ParentSpaceMapping newSpace The space it is stored in after the change.
 */
private class ParentChange(private val oldSpace: ParentSpaceMapping, private val newSpace: ParentSpaceMapping) {
	/**
	 * [drawable] re-expressed in the new space, or null when it cannot be.
	 *
	 * @param Drawable       drawable The child drawable, which carries a mesh.
	 * @param PoseParameters rest     The default pose's lookups.
	 * @return Drawable? The re-expressed drawable, or null.
	 */
	fun drawableKeptInPlace(drawable: Drawable, rest: PoseParameters): Drawable? {
		val mesh = drawable.mesh ?: return null
		val kept = pointsKeptInPlace(mesh.localPositions, drawable.geometryGrid, rest) ?: return null
		val blendShapes =
			drawable.blendShapes.map { binding ->
				binding.copy(
					forms =
						binding.forms.map { form ->
							form?.let { MeshForm(kept.moves.offsetsMapped(form.positionDeltas), form.drawOrder, form.opacity, form.multiplyColor, form.screenColor) }
						},
				)
			}

		return drawable.copy(mesh = DrawableMesh(mesh.positions, kept.base, mesh.uvs, mesh.indices), geometryGrid = kept.grid, blendShapes = blendShapes)
	}

	/**
	 * [influence] with its members re-expressed in the new space, or null when they cannot be.
	 *
	 * @param SkinInfluence  influence The influence, whose deformer's space is the one that changed.
	 * @param PoseParameters rest      The default pose's lookups.
	 * @return SkinInfluence? The re-expressed influence, or null.
	 */
	fun influenceKeptInPlace(influence: SkinInfluence, rest: PoseParameters): SkinInfluence? {
		val kept = pointsKeptInPlace(influence.restPositions, influence.offsetGrid, rest) ?: return null

		return influence.copy(restPositions = kept.base, offsetGrid = kept.grid)
	}

	/**
	 * Points stored as a base and keyed offsets from it - a mesh under its parent, or an influence's members under
	 * its deformer - re-expressed in the new space: the base lands so that the points rest where they rested, and
	 * every keyed offset is carried through the stretch at its point.  Null when the default pose is outside the keys
	 * or a point cannot be reached.
	 *
	 * @param FloatArray                  base The points' base in the old space's coordinates, interleaved.
	 * @param KeyformGrid<MeshDeltaForm>? grid Their keyed offsets from the base, or null when unkeyed.
	 * @param PoseParameters              rest The default pose's lookups.
	 * @return KeptPoints? The base and offsets in the new space with the moves that made them, or null.
	 */
	private fun pointsKeptInPlace(base: FloatArray, grid: KeyformGrid<MeshDeltaForm>?, rest: PoseParameters): KeptPoints? {
		val restPoints = if (grid != null) sampleMeshLocal(grid, base, rest.paramValue) ?: return null else base.copyOf()
		val moves = movesOf(restPoints) ?: return null
		val restDeltas = FloatArray(restPoints.size) { componentIndex -> restPoints[componentIndex] - base.getOrElse(componentIndex) { 0f } }
		val mappedRestDeltas = moves.offsetsMapped(restDeltas)
		val movedBase = FloatArray(restPoints.size) { componentIndex -> moves.moved[componentIndex] - mappedRestDeltas[componentIndex] }
		val movedGrid =
			grid?.let { keyed ->
				KeyformGrid(keyed.axes, keyed.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(moves.offsetsMapped(cell.form.positionDeltas))) })
			}

		return KeptPoints(movedBase, movedGrid, moves)
	}

	/**
	 * [warp] re-expressed in the new space, or null when it cannot be.
	 *
	 * @param Deformer.Warp  warp The child warp.
	 * @param PoseParameters rest The default pose's lookups.
	 * @return Deformer.Warp? The re-expressed warp, or null.
	 */
	fun warpKeptInPlace(warp: Deformer.Warp, rest: PoseParameters): Deformer.Warp? {
		val restLattice = warpGridLattice(warp, rest.paramValue, override = null) ?: return null
		addWarpBlendDeltas(warp, rest.paramValue, rest.defaultValue, restLattice)
		val moves = movesOf(restLattice) ?: return null

		return warp.withEveryLatticeMapped { points -> moves.pointsMoved(points) }
	}

	/**
	 * [rotation] re-expressed in the new space, or null when it cannot be.
	 *
	 * @param Deformer.Rotation rotation The child rotation.
	 * @param PoseParameters    rest     The default pose's lookups.
	 * @return Deformer.Rotation? The re-expressed rotation, or null.
	 */
	fun rotationKeptInPlace(rotation: Deformer.Rotation, rest: PoseParameters): Deformer.Rotation? {
		val restPivot = rotationFormAt(rotation.geometryGrid, rest.paramValue) ?: return null
		val restBlend = rotationBlendDeltas(rotation, rest.paramValue, rest.defaultValue)
		val restOrigin = floatArrayOf(restPivot.originX + (restBlend?.originX ?: 0f), restPivot.originY + (restBlend?.originY ?: 0f))
		val moves = movesOf(restOrigin) ?: return null
		val turn = newSpace.inheritedAngleAt(moves.moved[0], moves.moved[1]) - oldSpace.inheritedAngleAt(restOrigin[0], restOrigin[1])
		// The child's world scale is the scale its space hands it times its own, so its own takes up the change.
		val newInheritedScale = newSpace.inheritedScale
		val scaleRatio = if (newInheritedScale == 0f) 1f else oldSpace.inheritedScale / newInheritedScale
		val grid =
			rotation.geometryGrid?.let { keyed ->
				KeyformGrid(
					keyed.axes,
					keyed.cells.map { cell ->
						val origin = moves.pointsMoved(floatArrayOf(cell.form.originX, cell.form.originY))
						KeyformCell(cell.coordinate, RotationPivotForm(origin[0], origin[1], cell.form.angle, cell.form.scale * scaleRatio))
					},
				)
			}
		val blendShapes =
			rotation.blendShapes.map { binding ->
				binding.copy(
					forms =
						binding.forms.map { form ->
							form?.let {
								val origin = moves.pointsMoved(floatArrayOf(form.originX, form.originY))
								RotationForm(origin[0], origin[1], form.angle, form.scale * scaleRatio, form.flipX, form.flipY, form.opacity, form.multiplyColor, form.screenColor)
							}
						},
				)
			}

		// The child's world angle is its own angle minus what its space turns it by at its origin, so the base angle
		// takes up the change for the world angle to hold.
		return rotation.copy(baseAngle = rotation.baseAngle + wrapRadians(turn) * 180f / PI_F, geometryGrid = grid, blendShapes = blendShapes)
	}

	/**
	 * How [restPoints] move: each to where the new space reaches the world point the old one put it at, with the
	 * per-point linear map that carries an offset from the old space to the new one.  Null when the new space does not
	 * hold every point ([holdsPoint]).
	 *
	 * @param FloatArray restPoints Interleaved points in the old space's coordinates.
	 * @return PointMoves? The moves, or null.
	 */
	private fun movesOf(restPoints: FloatArray): PointMoves? {
		val pointCount = restPoints.size / 2
		val world = oldSpace.localToWorld(restPoints)
		// A new lattice's inverse seeds from the points themselves only when the old space is a lattice too, whose
		// coordinates share its range: an old canvas or frame coordinate says nothing about where a point sits in a
		// lattice.
		val seed = if (oldSpace.isLattice || !newSpace.isLattice) restPoints else FloatArray(restPoints.size) { LATTICE_MIDDLE }
		val moved = newSpace.worldToLocalLinearized(world, seed, (0 until pointCount).toSet())
		val landed = newSpace.localToWorld(moved)
		val linear = FloatArray(pointCount * 4)
		val oldJacobian = FloatArray(4)
		val newJacobian = FloatArray(4)

		for (pointIndex in 0 until pointCount) {
			newSpace.jacobianAt(moved[pointIndex * 2], moved[pointIndex * 2 + 1], newJacobian)

			if (!holdsPoint(landed, world, pointIndex, newJacobian)) {
				return null
			}

			oldSpace.jacobianAt(restPoints[pointIndex * 2], restPoints[pointIndex * 2 + 1], oldJacobian)
			val determinant = newJacobian[0] * newJacobian[3] - newJacobian[1] * newJacobian[2]
			// The new Jacobian's inverse times the old one: an offset in the old space's coordinates to the offset in
			// the new one's that covers the same world distance.
			val inverse00 = newJacobian[3] / determinant
			val inverse01 = -newJacobian[1] / determinant
			val inverse10 = -newJacobian[2] / determinant
			val inverse11 = newJacobian[0] / determinant
			linear[pointIndex * 4] = inverse00 * oldJacobian[0] + inverse01 * oldJacobian[2]
			linear[pointIndex * 4 + 1] = inverse00 * oldJacobian[1] + inverse01 * oldJacobian[3]
			linear[pointIndex * 4 + 2] = inverse10 * oldJacobian[0] + inverse11 * oldJacobian[2]
			linear[pointIndex * 4 + 3] = inverse10 * oldJacobian[1] + inverse11 * oldJacobian[3]
		}

		return PointMoves(restPoints, moved, linear)
	}

	companion object {
		/**
		 * The change between [oldSpace] and [newSpace], or null when either is missing (the default pose hides it).
		 *
		 * @param ParentSpaceMapping? oldSpace The space before.
		 * @param ParentSpaceMapping? newSpace The space after.
		 * @return ParentChange? The change, or null.
		 */
		fun between(oldSpace: ParentSpaceMapping?, newSpace: ParentSpaceMapping?): ParentChange? =
			if (oldSpace == null || newSpace == null) null else ParentChange(oldSpace, newSpace)
	}
}

/**
 * A base and its keyed offsets after a change of space.
 *
 * @property FloatArray                  base  The base in the new space's coordinates, interleaved.
 * @property KeyformGrid<MeshDeltaForm>? grid  The keyed offsets carried into the new space, or null when unkeyed.
 * @property PointMoves                  moves How the rest points moved, which carries any other offset stored from the same base.
 */
private class KeptPoints(val base: FloatArray, val grid: KeyformGrid<MeshDeltaForm>?, val moves: PointMoves)

/**
 * Where a set of points went in a change of space.
 *
 * @property FloatArray rest   The points before, interleaved, in the old space's coordinates.
 * @property FloatArray moved  The points after, interleaved, in the new space's: each lands where its rest point did in
 *   world space.
 * @property FloatArray linear Four values per point, the row-major 2x2 map of an offset from the old space's
 *   coordinates to the new one's at that point.
 */
private class PointMoves(val rest: FloatArray, val moved: FloatArray, val linear: FloatArray) {
	/**
	 * [points] (absolute, one per rest point) moved about their rest points: `moved + M (point - rest)`.
	 *
	 * @param FloatArray points Interleaved points, as many as the rest points.
	 * @return FloatArray The moved points, a fresh array.
	 */
	fun pointsMoved(points: FloatArray): FloatArray {
		val offsets = FloatArray(points.size) { componentIndex -> points[componentIndex] - rest.getOrElse(componentIndex) { 0f } }
		val mapped = offsetsMapped(offsets)

		return FloatArray(points.size) { componentIndex -> moved.getOrElse(componentIndex) { 0f } + mapped[componentIndex] }
	}

	/**
	 * [offsets] (relative, one per rest point) carried from the old space's coordinates to the new one's: `M offset`.
	 *
	 * @param FloatArray offsets Interleaved offsets, as many as the rest points.
	 * @return FloatArray The mapped offsets, a fresh array.
	 */
	fun offsetsMapped(offsets: FloatArray): FloatArray {
		val mapped = FloatArray(offsets.size)
		val pointCount = minOf(offsets.size, rest.size) / 2

		for (pointIndex in 0 until pointCount) {
			val offsetX = offsets[pointIndex * 2]
			val offsetY = offsets[pointIndex * 2 + 1]
			mapped[pointIndex * 2] = linear[pointIndex * 4] * offsetX + linear[pointIndex * 4 + 1] * offsetY
			mapped[pointIndex * 2 + 1] = linear[pointIndex * 4 + 2] * offsetX + linear[pointIndex * 4 + 3] * offsetY
		}

		return mapped
	}
}