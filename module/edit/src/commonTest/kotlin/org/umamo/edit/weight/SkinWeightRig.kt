package org.umamo.edit.weight

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence

/*
 * A six-vertex strip under a head bone, with three bones to weight it to: an upper bone under the head, a lower bone
 * under the upper one, and a side bone that hangs from the head beside them.
 */

/** The strip's vertex count. */
const val WEIGHT_RIG_VERTEX_COUNT: Int = 6

/** The bone the strip hangs from. */
val WEIGHT_RIG_HEAD = DeformerId("head")

/** The bone under the head. */
val WEIGHT_RIG_UPPER = DeformerId("upper")

/** The bone under the upper one. */
val WEIGHT_RIG_LOWER = DeformerId("lower")

/** A bone beside the upper one, under the head. */
val WEIGHT_RIG_SIDE = DeformerId("side")

/** The parameter the rig's keyed offsets are on. */
val WEIGHT_RIG_PARAMETER = ParameterId("swing")

/** The strip. */
val WEIGHT_RIG_STRIP = DrawableId("strip")

/**
 * Where vertex [vertexIndex] rests under a deformer in this rig: a pair no two vertices or deformers share, so a
 * carried rest position can be told from any other.
 *
 * @param Int   vertexIndex The vertex.
 * @param Float base        The deformer's own number.
 * @return FloatArray The x and y.
 */
fun weightRigRest(vertexIndex: Int, base: Float): FloatArray = floatArrayOf(base + vertexIndex, base + vertexIndex + 0.5f)

/**
 * An influence over [vertices], each member resting at [weightRigRest] of [base].
 *
 * @param DeformerId deformerId The deformer.
 * @param IntArray   vertices   The member vertices, ascending.
 * @param FloatArray weights    One weight per member.
 * @param Float      base       The deformer's own number.
 * @param Boolean    keyed      Whether the members have keyed offsets, two keys of them.
 * @return SkinInfluence The influence.
 */
fun weightRigInfluence(deformerId: DeformerId, vertices: IntArray, weights: FloatArray, base: Float = 100f, keyed: Boolean = false): SkinInfluence =
	SkinInfluence(
		deformerId = deformerId,
		vertices = vertices,
		weights = weights,
		restPositions = FloatArray(vertices.size * 2) { componentIndex -> weightRigRest(vertices[componentIndex / 2], base)[componentIndex % 2] },
		offsetGrid =
			if (keyed) {
				KeyformGrid(
					listOf(KeyformAxis(WEIGHT_RIG_PARAMETER, floatArrayOf(0f, 1f))),
					List(2) { keyIndex -> KeyformCell(intArrayOf(keyIndex), MeshDeltaForm(FloatArray(vertices.size * 2) { componentIndex -> (keyIndex + 1) * 1000f + vertices[componentIndex / 2] * 10f + componentIndex % 2 })) },
				)
			} else {
				null
			},
	)

/**
 * The strip under the head bone with the given skin.
 *
 * @param SkinBinding? skin The skin.
 * @return Drawable The strip.
 */
fun weightRigStrip(skin: SkinBinding?): Drawable =
	Drawable(
		id = WEIGHT_RIG_STRIP,
		name = WEIGHT_RIG_STRIP.raw,
		parentDeformerId = WEIGHT_RIG_HEAD,
		blendMode = BlendMode.Normal,
		maskedBy = emptyList(),
		mesh = DrawableMesh.withLocalEqualToCanvas(FloatArray(WEIGHT_RIG_VERTEX_COUNT * 2), FloatArray(WEIGHT_RIG_VERTEX_COUNT * 2), intArrayOf(0, 1, 2, 1, 3, 2, 2, 3, 4, 3, 5, 4)),
		geometryGrid = null,
		skin = skin,
	)

/**
 * The rig's deformers around the given strip.
 *
 * @param Drawable strip The strip.
 * @return PuppetModel The puppet.
 */
fun weightRigPuppet(strip: Drawable): PuppetModel {
	/**
	 * An unkeyed bone.
	 *
	 * @param DeformerId  id     The bone.
	 * @param DeformerId? parent The deformer it hangs from.
	 * @return Deformer.Rotation The bone.
	 */
	fun bone(id: DeformerId, parent: DeformerId?): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, 0f, 0f, 1f)))),
		)

	return PuppetModel(
		parameters = emptyList(),
		parts = emptyList(),
		deformers =
			listOf(
				bone(WEIGHT_RIG_HEAD, null),
				bone(WEIGHT_RIG_UPPER, WEIGHT_RIG_HEAD),
				bone(WEIGHT_RIG_LOWER, WEIGHT_RIG_UPPER),
				bone(WEIGHT_RIG_SIDE, WEIGHT_RIG_HEAD),
			),
		drawables = listOf(strip),
		rootChildren = emptyList(),
		rootPartId = null,
	)
}