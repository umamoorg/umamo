package org.umamo.render.eval

import org.umamo.runtime.eval.boneTailLocal
import org.umamo.runtime.eval.rotationFormAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** The one vertex a head's inverse solves. */
private val HEAD_ALONE = setOf(0)

/** Degrees in one radian. */
private const val DEGREES_PER_RADIAN = 180f / PI_F

/**
 * How far, in world units, a bone's head may land from where it is and still count as left there, how far its drawn
 * head-to-tail vector may differ along either axis from the one it has and still count as unchanged, and how far a
 * new tail may sit off the bone's own line and still count as on it.  A turn or a scale about the head hands the
 * head back through an affine, and a bone moved whole has its head and its tail shifted by one distance: either way
 * the sums round apart by a few ten-thousandths at canvas coordinates in the thousands, while a move, a turn, or a
 * stretch anyone could see is far larger.
 */
private const val UNMOVED_TOLERANCE = 1e-3f

/*
 * A bone as one pose draws it, and where an edit of it lands.
 *
 * A bone's keyed pivot is in its parent's space: the origin where the parent maps it, the angle on top of whatever turn
 * the parent gives at that origin, the scale times the parent's.  An edit is made in world space, where the viewport
 * draws the bone, so landing it means finding the pivot that draws the bone there.  That is done here, once, for the
 * two things an edit lands as: a pivot at the pose (what a pose edit holds and a key stores), and a change of the
 * bone's rest (its head, its base angle, and its length).
 */

/**
 * One bone at one pose, in world space with x right and z up, as the viewport draws it.
 *
 * @property RotationPivotForm  gridPivot     The grid-blended pivot (or the pending pivot standing in for it), in the
 *   parent's space: what a capture at this pose writes into the grid.
 * @property Float              headWorldX    The head's world x.
 * @property Float              headWorldZ    The head's world z.
 * @property Float              tailWorldX    The tail's world x: the head itself for a bone with no length.
 * @property Float              tailWorldZ    The tail's world z.
 * @property ParentSpaceMapping parentMapping Between the bone's parent's space and world space at this pose.
 */
class BonePose internal constructor(
	val gridPivot: RotationPivotForm,
	val headWorldX: Float,
	val headWorldZ: Float,
	val tailWorldX: Float,
	val tailWorldZ: Float,
	val parentMapping: ParentSpaceMapping,
	private val blend: RotationBlendDeltas?,
	private val axisWorldX: Float,
	private val axisWorldZ: Float,
) {
	/** How long one unit of the bone's own space is drawn in the world. */
	val drawnScale: Float get() = hypot(axisWorldX, axisWorldZ)

	/** The rendered origin in the parent's space: the grid pivot's with the blend shapes added. */
	private val renderedOriginX: Float get() = gridPivot.originX + (blend?.originX ?: 0f)

	/** The rendered origin's y in the parent's space. */
	private val renderedOriginY: Float get() = gridPivot.originY + (blend?.originY ?: 0f)

	/**
	 * The pivot that draws this bone with its head at ([headX], [headZ]), turned by [turnDegrees] from where it is
	 * drawn now, and scaled by [scaleFactor]: what a move, a turn, or a scale of the whole bone lands as at the pose.
	 *
	 * The turn is added to the keyed angle as it is given, never wrapped, so a turn past a full circle keys the whole
	 * of it.  A head moved under a warp takes the warp's own turn at the new spot into account, so the bone is drawn
	 * at the angle asked for and not one the warp added.  Whatever the edit leaves as it was comes back exactly - the
	 * origin of a head left where it is ([keepsHeadAt]), the scale under a factor of 1 - so a turn poses no move and a
	 * gesture that ends where it began hands back the pivot it started from.
	 *
	 * @param Float headX       The head's new world x.
	 * @param Float headZ       The head's new world z.
	 * @param Float turnDegrees How far the bone turns, counter-clockwise as the viewport shows it.
	 * @param Float scaleFactor What the bone's scale is multiplied by.
	 * @return RotationPivotForm? The pivot, or null when the parent cannot place the head there.
	 */
	fun posedAt(headX: Float, headZ: Float, turnDegrees: Float, scaleFactor: Float): RotationPivotForm? {
		val keepsHead = keepsHeadAt(headX, headZ)
		val origin = originLandedAt(headX, headZ) ?: return null
		val blendOriginX = blend?.originX ?: 0f
		val blendOriginY = blend?.originY ?: 0f
		val blendScale = blend?.scale ?: 0f

		return RotationPivotForm(
			// The blend shapes' share taken back off a sum does not always return the number that went in.
			originX = if (keepsHead) gridPivot.originX else origin[0] - blendOriginX,
			originY = if (keepsHead) gridPivot.originY else origin[1] - blendOriginY,
			angle = gridPivot.angle + storedTurnOf(turnDegrees, origin),
			// The blend shapes add to the scale, so the factor is taken on the rendered scale and they come back off.
			scale = if (scaleFactor == 1f) gridPivot.scale else (gridPivot.scale + blendScale) * scaleFactor - blendScale,
		)
	}

	/**
	 * Whether a head landing at world ([headX], [headZ]) is the head left where it is.  A turn or a scale about the
	 * head itself hands it back a few float steps off, the pivot's own coordinates rounding through the affine, and
	 * that is no move: landed as one, it would write the rounding into the origin beside keys that hold the exact one.
	 *
	 * @param Float headX The head's world x.
	 * @param Float headZ The head's world z.
	 * @return Boolean True when the head has not moved.
	 */
	fun keepsHeadAt(headX: Float, headZ: Float): Boolean = abs(headX - headWorldX) <= UNMOVED_TOLERANCE && abs(headZ - headWorldZ) <= UNMOVED_TOLERANCE

	/**
	 * What changes at rest so the bone runs from a head at ([headX], [headZ]) to a tail at ([tailX], [tailZ]): how far
	 * its origin moves, how far its base angle turns, and its new length.  Its scale is never changed: a bone drawn
	 * longer has a longer length.  Whatever the edit leaves as it was comes back exactly, so an edit writes only what it
	 * changed.
	 *
	 * @param Float headX  The head's new world x.
	 * @param Float headZ  The head's new world z.
	 * @param Float tailX  The tail's new world x.
	 * @param Float tailZ  The tail's new world z.
	 * @param Float length The bone's length now, kept when the head-to-tail vector is unchanged or its scale is zero.
	 * @return BoneRestLanding? The change, or null when the parent cannot place the head there.
	 */
	fun restLandedAt(headX: Float, headZ: Float, tailX: Float, tailZ: Float, length: Float): BoneRestLanding? {
		val origin = originLandedAt(headX, headZ) ?: return null
		val drawnX = tailX - headX
		val drawnZ = tailZ - headZ
		// A bone moved with its head-to-tail vector as it was keeps its angle and its length exactly.
		val keepsAxis = abs(drawnX - (tailWorldX - headWorldX)) <= UNMOVED_TOLERANCE && abs(drawnZ - (tailWorldZ - headWorldZ)) <= UNMOVED_TOLERANCE
		val drawnLength = hypot(drawnX, drawnZ)
		val axisLength = drawnScale
		val acrossAxis = axisWorldX * drawnZ - axisWorldZ * drawnX
		val alongAxis = axisWorldX * drawnX + axisWorldZ * drawnZ
		// The new tail still on the line the bone runs along, on the tail's side of the head: a longer or a shorter
		// bone, turned by nothing.
		val staysOnAxis = keepsAxis || (axisLength > 0f && alongAxis > 0f && abs(acrossAxis) / axisLength <= UNMOVED_TOLERANCE)
		// A head and a tail on one spot name no direction, so the bone keeps the angle it has.
		val turnDegrees =
			if (!staysOnAxis && drawnLength > 0f && axisLength > 0f) {
				atan2(acrossAxis, alongAxis) * DEGREES_PER_RADIAN
			} else {
				0f
			}

		return BoneRestLanding(
			originDeltaX = origin[0] - renderedOriginX,
			originDeltaY = origin[1] - renderedOriginY,
			baseAngleDelta = storedTurnOf(turnDegrees, origin),
			length = if (!keepsAxis && axisLength > 0f) drawnLength / axisLength else length,
		)
	}

	/**
	 * The rendered origin, in the parent's space, that puts the head at world ([headX], [headZ]): the origin it has
	 * for a head left where it is ([keepsHeadAt]), with no trip through the parent's inverse to round it.
	 *
	 * @param Float headX The head's world x.
	 * @param Float headZ The head's world z.
	 * @return FloatArray? The origin's x and y, or null when the parent's inverse does not reach it.
	 */
	private fun originLandedAt(headX: Float, headZ: Float): FloatArray? {
		if (keepsHeadAt(headX, headZ)) {
			return floatArrayOf(renderedOriginX, renderedOriginY)
		}

		val origin = parentMapping.worldToLocalLinearized(floatArrayOf(headX, headZ), floatArrayOf(renderedOriginX, renderedOriginY), HEAD_ALONE)

		return origin.takeIf { landed -> landed[0].isFinite() && landed[1].isFinite() }
	}

	/**
	 * What a turn of [turnDegrees] on screen adds to the bone's stored angle once its origin is [origin]: the turn
	 * itself, clockwise in the cascade's y-down space, and the change in what the parent turns the bone by between
	 * the old origin and the new one.
	 *
	 * @param Float      turnDegrees The turn, counter-clockwise as the viewport shows it.
	 * @param FloatArray origin      The landed origin in the parent's space.
	 * @return Float The degrees to add to the stored angle.
	 */
	private fun storedTurnOf(turnDegrees: Float, origin: FloatArray): Float {
		val inheritedBefore = parentMapping.inheritedAngleAt(renderedOriginX, renderedOriginY)
		val inheritedAfter = parentMapping.inheritedAngleAt(origin[0], origin[1])

		return -turnDegrees + wrapRadians(inheritedAfter - inheritedBefore) * DEGREES_PER_RADIAN
	}
}

/**
 * A change of a bone's rest: what [BonePose.restLandedAt] found.
 *
 * @property Float originDeltaX   How far every pivot's origin moves along x, in the bone's parent space.
 * @property Float originDeltaY   How far it moves along y.
 * @property Float baseAngleDelta The degrees to add to the bone's base angle.
 * @property Float length         The bone's new length, in its own space.
 */
class BoneRestLanding(
	val originDeltaX: Float,
	val originDeltaY: Float,
	val baseAngleDelta: Float,
	val length: Float,
) {
	/** Whether every number of the change is finite: a landing that is not must not be written. */
	val isFinite: Boolean get() = originDeltaX.isFinite() && originDeltaY.isFinite() && baseAngleDelta.isFinite() && length.isFinite()
}

/**
 * Bone [boneId] at [parameters], baking the bone and its ancestors alone ([BonePoseResolver] over that one bone).
 *
 * @param PuppetModel           model         The rig.
 * @param Map                   parameters    Parameter id -> value (partial; the rest default).
 * @param DeformerId            boneId        The bone.
 * @param DeformerFormOverrides formOverrides Pending forms by deformer, standing in for those deformers' grid blends.
 * @return BonePose? The bone, or null when the model holds no bone by that id or the renderer would not draw it:
 *   unkeyed, out of its keyed range, or under an ancestor that is.
 */
fun bonePoseAt(
	model: PuppetModel,
	parameters: Map<ParameterId, Float>,
	boneId: DeformerId,
	formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty,
): BonePose? = BonePoseResolver(model, parameters, formOverrides, listOf(boneId)).bone(boneId)

/**
 * Resolves many bones at one (model, pose), baking the deformer worlds once for all of them: the union of the named
 * bones' ancestor chains ([ancestorChain]).  The warp's twin is [WarpLatticeResolver].
 *
 * @param PuppetModel            model         The rig.
 * @param Map                    parameters    Parameter id -> value (partial; the rest default).
 * @param DeformerFormOverrides  formOverrides Pending forms by deformer, standing in for those deformers' grid blends:
 *   the pivots of the bones asked about, and the lattices and pivots of their ancestors.
 * @param Collection<DeformerId> boneIds       The bones to bake for.
 */
class BonePoseResolver(
	private val model: PuppetModel,
	parameters: Map<ParameterId, Float>,
	private val formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty,
	boneIds: Collection<DeformerId>,
) {
	private val pose = PoseParameters(model, parameters)

	// Baked on the first request, so a resolver asked about nothing bakes nothing.
	private val worlds: Map<DeformerId, DeformerWorld> by lazy {
		val deformers = boneIds.flatMapTo(LinkedHashSet()) { boneId -> ancestorChain(model, boneId) }.toList()
		buildDeformerWorlds(deformers, pose.paramValue, pose.defaultValue, formOverrides = formOverrides)
	}

	/**
	 * Bone [boneId] at this pose.  A bone the resolver was not made for is answered only when a named bone's chain
	 * holds it.
	 *
	 * @param DeformerId boneId The bone.
	 * @return BonePose? The bone, or null when the model holds no bone by that id or it is not drawn.
	 */
	fun bone(boneId: DeformerId): BonePose? {
		val rotation = model.deformerById[boneId] as? Deformer.Rotation ?: return null
		val world = worlds[boneId] as? RotationWorld ?: return null
		val gridPivot = formOverrides.pivots[boneId] ?: rotationFormAt(rotation.geometryGrid, pose.paramValue) ?: return null
		val tailLocal = boneTailLocal(rotation.length)
		val points = FloatArray(2)
		world.xform.apply(tailLocal[0], tailLocal[1], points, 0)
		// A parent the model does not hold is treated as the root, exactly as the bake treats it.
		val parentWorld = rotation.parent?.let { parentId -> worlds[parentId] }

		// The cascade's y grows downward, so world z is its negative.
		return BonePose(
			gridPivot = gridPivot,
			headWorldX = world.xform.ox,
			headWorldZ = -world.xform.oy,
			tailWorldX = points[0],
			tailWorldZ = -points[1],
			parentMapping = ParentSpaceMapping(parentWorld),
			blend = rotationBlendDeltas(rotation, pose.paramValue, pose.defaultValue),
			// One unit along the bone's own axis, (0, -1), through the transform's linear part alone: its direction in
			// world space and the scale it is drawn at.  Taken without the origin, since two points a unit apart at
			// canvas coordinates in the thousands differ by a float's last digits.
			axisWorldX = -world.xform.c15,
			axisWorldZ = world.xform.c13,
		)
	}
}