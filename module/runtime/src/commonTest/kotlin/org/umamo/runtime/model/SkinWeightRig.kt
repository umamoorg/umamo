package org.umamo.runtime.model

/*
 * A six-vertex strip under a head bone, with three bones to weight it to: an upper bone under the head, a lower bone
 * under the upper one, and a side bone that hangs from the head beside them.  A warp sits under the lower bone, for
 * a deformer whose bone is not itself.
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

/** A warp under the lower bone. */
val WEIGHT_RIG_WARP = DeformerId("warp")

/** The strip. */
val WEIGHT_RIG_STRIP = DrawableId("strip")

/**
 * An influence over [vertices], every member resting at the deformer's origin.
 *
 * @param DeformerId deformerId The deformer.
 * @param IntArray   vertices   The member vertices, ascending.
 * @param FloatArray weights    One weight per member.
 * @return SkinInfluence The influence.
 */
fun weightRigInfluence(deformerId: DeformerId, vertices: IntArray, weights: FloatArray): SkinInfluence = SkinInfluence(deformerId, vertices, weights, restPositions = FloatArray(vertices.size * 2))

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
				Deformer.Warp(id = WEIGHT_RIG_WARP, name = WEIGHT_RIG_WARP.raw, parent = WEIGHT_RIG_LOWER, partId = null, rows = 2, columns = 2, isQuadTransform = false, geometryGrid = null),
			),
		drawables = listOf(strip),
		rootChildren = emptyList(),
		rootPartId = null,
	)
}