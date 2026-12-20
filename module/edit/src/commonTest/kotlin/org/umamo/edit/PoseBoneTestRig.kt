package org.umamo.edit

import org.umamo.edit.PoseLatticeTestRig.parameterP
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm

/**
 * The rig the Pose-mode bone tests share: the lattice rig ([PoseLatticeTestRig]) with three bones added.  The spine
 * swings from -30 to 30 degrees across P, the tip hangs under it, and the late bone is keyed only above the default,
 * so the rest pose hides it.  Every pivot sits at (10, 20) in its parent's space at a scale of 1.
 */
internal object PoseBoneTestRig {
	val spine = DeformerId("spine")
	val tip = DeformerId("tip")
	val late = DeformerId("late")

	/**
	 * A bone of length 40 keyed on P at [keys], its pivot at (10, 20) turned by [angles] at each key.
	 *
	 * @param DeformerId  id     The bone.
	 * @param DeformerId? parent Its parent deformer, or null at the root.
	 * @param FloatArray  keys   The keys.
	 * @param FloatArray  angles The keyed angle at each key, in degrees.
	 * @return Deformer.Rotation The bone.
	 */
	fun bone(
		id: DeformerId,
		parent: DeformerId?,
		keys: FloatArray,
		angles: FloatArray,
	): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(parameterP, keys)), keys.indices.map { keyIndex -> KeyformCell(intArrayOf(keyIndex), RotationPivotForm(10f, 20f, angles[keyIndex], 1f)) }),
			length = 40f,
		)

	/**
	 * The rig.
	 *
	 * @return PuppetModel The model.
	 */
	fun model(): PuppetModel {
		val base = PoseLatticeTestRig.model()

		return base.copy(
			deformers =
				base.deformers +
					bone(spine, null, floatArrayOf(-1f, 1f), floatArrayOf(-30f, 30f)) +
					bone(tip, spine, floatArrayOf(-1f, 1f), floatArrayOf(0f, 0f)) +
					bone(late, null, floatArrayOf(0.5f, 1f), floatArrayOf(0f, 0f)),
		)
	}

	/**
	 * A session over the rig posed at [pose] with the bones [selected] selected, the last active, and Pose mode
	 * entered: whole bones are what is selected there.
	 *
	 * @param List<DeformerId> selected The bones to select.
	 * @param Pose             pose     The pose to scrub to before entering.
	 * @return EditorSession The session.
	 */
	fun posing(selected: List<DeformerId>, pose: Pose = emptyMap()): EditorSession = PoseLatticeTestRig.posing(selected.map { boneId -> SelectionTarget.Deformer(boneId) }, pose, model())
}