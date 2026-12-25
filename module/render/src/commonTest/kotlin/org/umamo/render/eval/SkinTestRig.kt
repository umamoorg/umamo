package org.umamo.render.eval

import org.umamo.render.puppet.BONE_RIG_SPINE
import org.umamo.render.puppet.BONE_RIG_SPINE_LENGTH
import org.umamo.render.puppet.BONE_RIG_TURN
import org.umamo.render.puppet.boneRigModel
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding

/** A bone on the spine's tail that swings from -60 to 60 degrees across the turn, so it and the spine move apart. */
internal val SKIN_RIG_ELBOW = DeformerId("elbow")

/** The skinned drawable of the rig. */
internal val SKIN_RIG_STRIP = DrawableId("strip")

/** Four points in the cage warp's lattice space, a quad well inside it. */
internal val SKIN_RIG_CAGE_RESTS = floatArrayOf(0.25f, 0.25f, 0.75f, 0.25f, 0.25f, 0.75f, 0.75f, 0.75f)

/** The same four vertices in the spine's space, along the bone. */
internal val SKIN_RIG_SPINE_RESTS = floatArrayOf(10f, -20f, 20f, -20f, 10f, -40f, 20f, -40f)

/** Where [SKIN_RIG_SPINE_RESTS] sit in the elbow's space at the rest pose: the spine's less the elbow's pivot. */
internal val SKIN_RIG_ELBOW_RESTS = floatArrayOf(10f, 30f, 20f, 30f, 10f, 10f, 20f, 10f)

/**
 * The bone rig with [SKIN_RIG_ELBOW] added and the given drawables and glues in it.
 *
 * @param List<Drawable> drawables The drawables.
 * @param List<Glue>     glues     The glues.
 * @return PuppetModel The rig.
 */
internal fun skinRigModel(drawables: List<Drawable>, glues: List<Glue> = emptyList()): PuppetModel {
	val rig = boneRigModel()
	val elbow =
		Deformer.Rotation(
			id = SKIN_RIG_ELBOW,
			name = "elbow",
			parent = BONE_RIG_SPINE,
			partId = null,
			baseAngle = 0f,
			geometryGrid =
				KeyformGrid(
					listOf(KeyformAxis(BONE_RIG_TURN, floatArrayOf(-1f, 1f))),
					listOf(
						KeyformCell(intArrayOf(0), RotationPivotForm(0f, -BONE_RIG_SPINE_LENGTH, -60f, 1f)),
						KeyformCell(intArrayOf(1), RotationPivotForm(0f, -BONE_RIG_SPINE_LENGTH, 60f, 1f)),
					),
				),
			length = 30f,
		)

	return rig.copy(
		deformers = rig.deformers + elbow,
		drawables = drawables,
		rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
		glues = glues,
	)
}

/**
 * A two-triangle quad of the rig, its four vertices resting at [localPositions] in its parent's space.
 *
 * @param DrawableId                  id             The drawable's id.
 * @param DeformerId?                 parent         The parent deformer, or null at the root.
 * @param FloatArray                  localPositions The four rest positions in the parent's space.
 * @param KeyformGrid<MeshDeltaForm>? grid           The drawable's own keyforms.
 * @param SkinBinding?                skin           The drawable's skin.
 * @return Drawable The drawable.
 */
internal fun skinRigDrawable(
	id: DrawableId,
	parent: DeformerId?,
	localPositions: FloatArray,
	grid: KeyformGrid<MeshDeltaForm>? = null,
	skin: SkinBinding? = null,
): Drawable =
	Drawable(
		id = id,
		name = id.raw,
		parentDeformerId = parent,
		blendMode = BlendMode.Normal,
		maskedBy = emptyList(),
		mesh = DrawableMesh(FloatArray(localPositions.size), localPositions, FloatArray(localPositions.size), intArrayOf(0, 1, 2, 1, 2, 3)),
		geometryGrid = grid,
		skin = skin,
	)