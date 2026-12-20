package org.umamo.render.puppet

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm

/** The parameter the spine turns and grows over, from -1 to 1. */
internal val BONE_RIG_TURN = ParameterId("ParamTurn")

/** The parameter the ranged bone is keyed over, from 0 to 1, with keys only up to 0.5. */
internal val BONE_RIG_RANGE = ParameterId("ParamRange")

/** A root 1x1 warp, a square from (200, 0) to (260, 60) in the cascade's space. */
internal val BONE_RIG_CAGE = DeformerId("cage")

/** A root bone of length 50 pivoting at (100, 200): across the turn it swings from -90 to 90 degrees and grows from half its size to one and a half, so at rest it is upright at its own size. */
internal val BONE_RIG_SPINE = DeformerId("spine")

/** A bone of length 30 inside the spine, pivoting on the spine's tail. */
internal val BONE_RIG_ARM = DeformerId("arm")

/** A root bone with no length, at (-40, -40). */
internal val BONE_RIG_STUB = DeformerId("stub")

/** A root bone of length 20 keyed on the range parameter from 0 to 0.5 only, so a pose past 0.5 hides it. */
internal val BONE_RIG_RANGED = DeformerId("ranged")

/** A bone of length 10 inside the cage, pivoting at its middle. */
internal val BONE_RIG_HELD = DeformerId("held")

/** The spine's length. */
internal const val BONE_RIG_SPINE_LENGTH = 50f

/** The arm's length. */
internal const val BONE_RIG_ARM_LENGTH = 30f

/**
 * A bone whose pivot stays at ([originX], [originY]) while its angle and scale run between two keys of [parameter].
 *
 * @param DeformerId  id        The bone's id.
 * @param DeformerId? parent    The parent deformer, or null at the root.
 * @param Float       originX   The pivot's x in the parent's space.
 * @param Float       originY   The pivot's y in the parent's space.
 * @param Float       length    The bone's length.
 * @param ParameterId parameter The parameter its two keys sit on.
 * @param FloatArray  keys      The two key values.
 * @param FloatArray  angles    The angle at each key, in degrees.
 * @param FloatArray  scales    The scale at each key.
 * @return Deformer.Rotation The bone.
 */
private fun boneRigBone(
	id: DeformerId,
	parent: DeformerId?,
	originX: Float,
	originY: Float,
	length: Float,
	parameter: ParameterId = BONE_RIG_TURN,
	keys: FloatArray = floatArrayOf(-1f, 1f),
	angles: FloatArray = floatArrayOf(0f, 0f),
	scales: FloatArray = floatArrayOf(1f, 1f),
): Deformer.Rotation =
	Deformer.Rotation(
		id = id,
		name = id.raw,
		parent = parent,
		partId = null,
		baseAngle = 0f,
		geometryGrid =
			KeyformGrid(
				listOf(KeyformAxis(parameter, keys)),
				listOf(
					KeyformCell(intArrayOf(0), RotationPivotForm(originX, originY, angles[0], scales[0])),
					KeyformCell(intArrayOf(1), RotationPivotForm(originX, originY, angles[1], scales[1])),
				),
			),
		length = length,
	)

/**
 * A rig with a warp and five bones, in this model order: [BONE_RIG_CAGE], [BONE_RIG_SPINE] turning and growing with
 * the turn parameter, [BONE_RIG_ARM] on the spine's tail, [BONE_RIG_STUB] with no length, [BONE_RIG_RANGED] hidden
 * past half of the range parameter, and [BONE_RIG_HELD] inside the cage.
 *
 * @return PuppetModel The rig.
 */
internal fun boneRigModel(): PuppetModel {
	val cagePoints = floatArrayOf(200f, 0f, 260f, 0f, 200f, 60f, 260f, 60f)
	val cage =
		Deformer.Warp(
			id = BONE_RIG_CAGE,
			name = "cage",
			parent = null,
			partId = null,
			rows = 1,
			columns = 1,
			isQuadTransform = true,
			geometryGrid =
				KeyformGrid(
					listOf(KeyformAxis(BONE_RIG_TURN, floatArrayOf(-1f, 1f))),
					listOf(KeyformCell(intArrayOf(0), WarpLatticeForm(cagePoints)), KeyformCell(intArrayOf(1), WarpLatticeForm(cagePoints))),
				),
		)
	val spine = boneRigBone(BONE_RIG_SPINE, null, 100f, 200f, BONE_RIG_SPINE_LENGTH, angles = floatArrayOf(-90f, 90f), scales = floatArrayOf(0.5f, 1.5f))
	val arm = boneRigBone(BONE_RIG_ARM, BONE_RIG_SPINE, 0f, -BONE_RIG_SPINE_LENGTH, BONE_RIG_ARM_LENGTH)
	val stub = boneRigBone(BONE_RIG_STUB, null, -40f, -40f, 0f)
	val ranged = boneRigBone(BONE_RIG_RANGED, null, -100f, 100f, 20f, parameter = BONE_RIG_RANGE, keys = floatArrayOf(0f, 0.5f))
	val held = boneRigBone(BONE_RIG_HELD, BONE_RIG_CAGE, 0.5f, 0.5f, 10f)

	return PuppetModel(
		parameters = listOf(Parameter(BONE_RIG_TURN, "Turn", -1f, 1f, 0f), Parameter(BONE_RIG_RANGE, "Range", 0f, 1f, 0f)),
		parts = emptyList(),
		deformers = listOf(cage, spine, arm, stub, ranged, held),
		drawables = emptyList(),
		rootChildren = emptyList(),
		rootPartId = null,
	)
}