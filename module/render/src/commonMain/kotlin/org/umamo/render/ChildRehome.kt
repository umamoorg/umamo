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
 * Re-expressing children in a changed parent or influence space so they stay at their rest positions.
 *
 * Children under a deformer are stored in that deformer's space (canvas with no parent, a warp's normalized
 * lattice, or a rotation's affine frame).  When that space changes, each child is converted so its rest
 * position stays fixed; grandchildren then follow automatically.  Because a warp passes its own parent's scale
 * to child bones, those bones absorb any inherited scale change in their own scale.
 *
 * For a skinned drawable, each influence's members rest in that influence's deformer space, so changing a
 * deformer converts its weighted members as well.  Changing the drawable's parent converts only the parent's
 * share.
 *
 * Keyed offsets are mapped through the local Jacobian ratio (new inverse times old) at each rest point so
 * motion keeps its on-screen size and direction.  This is exact at rest and between affine spaces, and
 * approximate on strongly curved lattices.
 */

/**
 * Maximum distance in canvas pixels between a re-expressed point and its original world position.  Set above
 * the warp inverse convergence tolerance (1e-5 of lattice span) for lattices up to 10,000 px, and well below
 * typical errors for unreachable points.
 */
internal const val LANDING_TOLERANCE_PX = 0.1f

/** Center of a normalized warp lattice, used to seed the inverse when old coordinates are not lattice-local. */
private const val LATTICE_MIDDLE = 0.5f

/**
 * Returns whether a space holds a point at [world]: within [LANDING_TOLERANCE_PX] and non-singular there.
 *
 * @param FloatArray landed     Actual world positions, interleaved.
 * @param FloatArray world      Target world positions, interleaved.
 * @param Int        pointIndex Index of the point to check.
 * @param FloatArray jacobian   Row-major 2x2 Jacobian of the space at the point.
 * @return Boolean True if the point lands within tolerance and the Jacobian is invertible.
 */
private fun holdsPoint(landed: FloatArray, world: FloatArray, pointIndex: Int, jacobian: FloatArray): Boolean =
	abs(landed[pointIndex * 2] - world[pointIndex * 2]) <= LANDING_TOLERANCE_PX &&
		abs(landed[pointIndex * 2 + 1] - world[pointIndex * 2 + 1]) <= LANDING_TOLERANCE_PX &&
		abs(jacobian[0] * jacobian[3] - jacobian[1] * jacobian[2]) >= SINGULAR_DETERMINANT

/**
 * Checks which inverse-solved [local] points actually land at their target [world] positions without singularity.
 * The inverse returns a best guess for unreachable points, which would shift the art if stored as a rest.
 *
 * @param FloatArray local Inverse-solved points in this space, interleaved.
 * @param FloatArray world Target world points, interleaved.
 * @return BooleanArray True for each point that holds in this space.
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
 * Converts [drawable]'s keyed offsets into [deformerSpace], measured relative to the default pose so vertices
 * keep their rest positions when weighted to an influence.
 *
 * @param PuppetModel        model         Model providing default parameter values.
 * @param Drawable           drawable      Source drawable.
 * @param ParentSpaceMapping parentSpace   Parent space at the default pose.
 * @param FloatArray         posed         Vertices in parent space at the default pose, interleaved.
 * @param ParentSpaceMapping deformerSpace Influence deformer space at the default pose.
 * @param FloatArray         rests         Vertices in deformer space, interleaved; NaN marks unreachable vertices (offsets become 0).
 * @return KeyformGrid<MeshDeltaForm>? Converted offset grid, or null if no key moves any vertex.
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

	// Measure each key's world displacement directly; the local Jacobian is only accurate for small moves on curved warps.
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
 * A skinned drawable influence whose rest positions must be re-expressed when its deformer's space changes.
 *
 * @property DrawableId drawableId Skinned drawable id.
 * @property DeformerId deformerId Influence deformer id.
 */
class RehomedInfluence(
	val drawableId: DrawableId,
	val deformerId: DeformerId,
)

/**
 * Set of drawables, deformers, and skin influences to re-express during a rehome.
 *
 * @property Collection<DrawableId>       drawables  Child drawables (meshless ones are skipped).
 * @property Collection<DeformerId>       deformers  Child warps and rotations.
 * @property Collection<RehomedInfluence> influences Skin influences resting in a changing deformer space.
 */
class RehomedChildren(
	val drawables: Collection<DrawableId> = emptyList(),
	val deformers: Collection<DeformerId> = emptyList(),
	val influences: Collection<RehomedInfluence> = emptyList(),
) {
	companion object {
		/**
		 * Collects everything stored in deformer [parentId]'s space: meshed child drawables, child deformers,
		 * and skin influences weighted to it.
		 *
		 * @param PuppetModel model    Model to inspect.
		 * @param DeformerId  parentId Deformer whose space is changing.
		 * @return RehomedChildren Items resting in that deformer's space.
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
 * Result of re-expressing children into new parent spaces.
 *
 * @property PuppetModel      model                Model with convertible children updated.
 * @property List<DrawableId> unconvertedDrawables Drawables left unchanged (hidden at default pose or unreachable in the new space).
 * @property List<DeformerId> unconvertedDeformers Child deformers left unchanged for the same reasons.
 */
class ChildrenRehomed(
	val model: PuppetModel,
	val unconvertedDrawables: List<DrawableId>,
	val unconvertedDeformers: List<DeformerId>,
) {
	/** Total number of children that could not be converted. */
	val unconvertedCount: Int get() = unconvertedDrawables.size + unconvertedDeformers.size
}

/**
 * Re-expresses [children] in [after] so each keeps its rest position from [before] and its keyed motion
 * preserves on-screen size and direction.  Unconvertible children keep their existing values and are listed
 * in the result.
 *
 * @param PuppetModel     before   Model before the space change.
 * @param PuppetModel     after    Model after the space change, before children are updated.
 * @param RehomedChildren children Children to re-express.
 * @return ChildrenRehomed Updated model and lists of unconverted children.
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
	// LinkedHashSet deduplicates drawables that fail conversion as both a child and a skin influence.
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
		// If a drawable was already converted as a child, update its skin on the converted copy.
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

	// Warps forward their parent's scale to child bones, so compensate on the nearest bone descendants.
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
 * Finds the nearest rotation deformers under [warpId] (walking through nested warps) whose world scale
 * depends directly on [warpId]'s parent.
 *
 * @param PuppetModel model  Model containing the deformer tree.
 * @param DeformerId  warpId Starting warp deformer.
 * @return List<DeformerId> Affected rotation deformer ids.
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
 * Lazily caches each parent's default-pose space mapping for a model.
 *
 * @property PuppetModel model Model to query.
 */
private class RestSpaces(private val model: PuppetModel) {
	private val spaces = HashMap<DeformerId?, ParentSpaceMapping?>()

	/**
	 * Returns the default-pose space under [parentId], or null if hidden.
	 *
	 * @param DeformerId? parentId Parent deformer id, or null for the root.
	 * @return ParentSpaceMapping? Space mapping, or null.
	 */
	fun of(parentId: DeformerId?): ParentSpaceMapping? = spaces.getOrPut(parentId) { parentSpaceAt(model, parentId) }
}

/**
 * Pair of default-pose spaces before and after a change, converting points and offsets from [oldSpace] to [newSpace].
 *
 * @property ParentSpaceMapping oldSpace Source space.
 * @property ParentSpaceMapping newSpace Target space.
 */
private class ParentChange(private val oldSpace: ParentSpaceMapping, private val newSpace: ParentSpaceMapping) {
	/**
	 * Re-expresses [drawable] in [newSpace], or returns null if conversion fails.
	 *
	 * @param Drawable       drawable Child drawable with a mesh.
	 * @param PoseParameters rest     Default-pose parameter lookups.
	 * @return Drawable? Converted drawable, or null.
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

		val defaultPositions = mesh.defaultMovedWith(kept.base, kept.moves::pointsMoved)

		return drawable.copy(mesh = mesh.withPositions(mesh.positions, kept.base, defaultPositions), geometryGrid = kept.grid, blendShapes = blendShapes)
	}

	/**
	 * Re-expresses [influence]'s members in [newSpace], or returns null if conversion fails.
	 *
	 * @param SkinInfluence  influence Influence whose deformer space changed.
	 * @param PoseParameters rest      Default-pose parameter lookups.
	 * @return SkinInfluence? Converted influence, or null.
	 */
	fun influenceKeptInPlace(influence: SkinInfluence, rest: PoseParameters): SkinInfluence? {
		val kept = pointsKeptInPlace(influence.restPositions, influence.offsetGrid, rest) ?: return null

		return influence.copy(restPositions = kept.base, offsetGrid = kept.grid)
	}

	/**
	 * Re-expresses a base point array and optional keyed offset grid into [newSpace].
	 * Returns null if the default pose is outside the grid or any point is unreachable.
	 *
	 * @param FloatArray                  base Base points in [oldSpace], interleaved.
	 * @param KeyformGrid<MeshDeltaForm>? grid Keyed offsets from [base], or null if unkeyed.
	 * @param PoseParameters              rest Default-pose parameter lookups.
	 * @return KeptPoints? Converted base, offsets, and point moves, or null.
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
	 * Re-expresses [warp] in [newSpace], or returns null if conversion fails.
	 *
	 * @param Deformer.Warp  warp Child warp deformer.
	 * @param PoseParameters rest Default-pose parameter lookups.
	 * @return Deformer.Warp? Converted warp, or null.
	 */
	fun warpKeptInPlace(warp: Deformer.Warp, rest: PoseParameters): Deformer.Warp? {
		val restLattice = warpGridLattice(warp, rest.paramValue, override = null) ?: return null
		addWarpBlendDeltas(warp, rest.paramValue, rest.defaultValue, restLattice)
		val moves = movesOf(restLattice) ?: return null

		return warp.withEveryLatticeMapped { points -> moves.pointsMoved(points) }
	}

	/**
	 * Re-expresses [rotation] in [newSpace], or returns null if conversion fails.
	 *
	 * @param Deformer.Rotation rotation Child rotation deformer.
	 * @param PoseParameters    rest     Default-pose parameter lookups.
	 * @return Deformer.Rotation? Converted rotation, or null.
	 */
	fun rotationKeptInPlace(rotation: Deformer.Rotation, rest: PoseParameters): Deformer.Rotation? {
		val restPivot = rotationFormAt(rotation.geometryGrid, rest.paramValue) ?: return null
		val restBlend = rotationBlendDeltas(rotation, rest.paramValue, rest.defaultValue)
		val restOrigin = floatArrayOf(restPivot.originX + (restBlend?.originX ?: 0f), restPivot.originY + (restBlend?.originY ?: 0f))
		val moves = movesOf(restOrigin) ?: return null
		val turn = newSpace.inheritedAngleAt(moves.moved[0], moves.moved[1]) - oldSpace.inheritedAngleAt(restOrigin[0], restOrigin[1])
		// Compensate for the change in inherited scale so world scale stays constant.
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

		// Compensate for the change in inherited rotation angle at the origin so world angle stays constant.
		return rotation.copy(baseAngle = rotation.baseAngle + wrapRadians(turn) * 180f / PI_F, geometryGrid = grid, blendShapes = blendShapes)
	}

	/**
	 * Maps [restPoints] from [oldSpace] into [newSpace] along with the per-point local Jacobian ratio for
	 * converting offsets.  Returns null if [newSpace] does not hold every point ([holdsPoint]).
	 *
	 * @param FloatArray restPoints Interleaved points in [oldSpace].
	 * @return PointMoves? Mapped points and local linear transforms, or null.
	 */
	private fun movesOf(restPoints: FloatArray): PointMoves? {
		val pointCount = restPoints.size / 2
		val world = oldSpace.localToWorld(restPoints)
		// Only seed a lattice inverse from old coordinates when the old space is also a lattice; otherwise use the center.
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
			// Compute J_new^-1 * J_old to map offsets in old space to equivalent world displacements in new space.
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
		 * Returns a [ParentChange] between [oldSpace] and [newSpace], or null if either is missing.
		 *
		 * @param ParentSpaceMapping? oldSpace Source space.
		 * @param ParentSpaceMapping? newSpace Target space.
		 * @return ParentChange? Space change, or null.
		 */
		fun between(oldSpace: ParentSpaceMapping?, newSpace: ParentSpaceMapping?): ParentChange? =
			if (oldSpace == null || newSpace == null) null else ParentChange(oldSpace, newSpace)
	}
}

/**
 * Converted base points, optional keyed offsets, and the [PointMoves] used to transform them.
 *
 * @property FloatArray                  base  Base points in the new space, interleaved.
 * @property KeyformGrid<MeshDeltaForm>? grid  Converted keyed offsets, or null if unkeyed.
 * @property PointMoves                  moves Per-point mapping for transforming related offsets.
 */
private class KeptPoints(val base: FloatArray, val grid: KeyformGrid<MeshDeltaForm>?, val moves: PointMoves)

/**
 * Per-point destination positions and local 2x2 Jacobian ratios for converting points and offsets between spaces.
 *
 * @property FloatArray rest   Original points in the old space, interleaved.
 * @property FloatArray moved  Destination points in the new space, interleaved.
 * @property FloatArray linear Four floats per point: row-major 2x2 map from old-space offsets to new-space offsets.
 */
private class PointMoves(val rest: FloatArray, val moved: FloatArray, val linear: FloatArray) {
	/**
	 * Moves absolute [points] relative to their rest points: `moved + M (point - rest)`.
	 *
	 * @param FloatArray points Interleaved points matching [rest].
	 * @return FloatArray Fresh array of moved points.
	 */
	fun pointsMoved(points: FloatArray): FloatArray {
		val offsets = FloatArray(points.size) { componentIndex -> points[componentIndex] - rest.getOrElse(componentIndex) { 0f } }
		val mapped = offsetsMapped(offsets)

		return FloatArray(points.size) { componentIndex -> moved.getOrElse(componentIndex) { 0f } + mapped[componentIndex] }
	}

	/**
	 * Maps relative [offsets] from old-space coordinates to new-space coordinates: `M * offset`.
	 *
	 * @param FloatArray offsets Interleaved offsets matching [rest].
	 * @return FloatArray Fresh array of mapped offsets.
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