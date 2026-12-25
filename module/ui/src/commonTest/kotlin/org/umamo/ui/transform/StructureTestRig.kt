package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.render.eval.bonePoseAt
import org.umamo.render.eval.warpLatticeAt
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
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The rig the structure tests re-parent and delete over: two drawables at the root; a root warp holding a keyed
 * drawable and a keyed bone with art of its own; and a root bone, turned 30 degrees and scaled by half again, that
 * carries art, a bone with art, and a warp with art.  Every drawable is in one part.
 */
internal object StructureTestRig {
	val parameterId = ParameterId("P")
	val partId = PartId("body")
	val cage = DeformerId("cage")
	val spin = DeformerId("spin")
	val arm = DeformerId("arm")
	val hand = DeformerId("hand")
	val cuff = DeformerId("cuff")

	/** The pose the keyed items are measured at beside the rest. */
	val swung = mapOf(parameterId to 1f)

	/** Every drawable of the rig, by id. */
	val drawableIds = listOf("left", "right", "caged", "spun", "sleeve", "palm", "lace")

	/** Every bone, and every warp. */
	val boneIds = listOf(spin, arm, hand)
	val warpIds = listOf(cage, cuff)

	/**
	 * A drawable over [canvas] with base [local] (the same array when [local] is omitted).
	 *
	 * @param String      id     The id.
	 * @param DeformerId? parent The parent deformer.
	 * @param FloatArray  canvas The canvas mesh.
	 * @param FloatArray  local  The base.
	 * @param Float       sweep  The delta its keyform at P = 1 moves every coordinate by; 0 for an unkeyed drawable.
	 * @return Drawable The drawable.
	 */
	private fun drawable(id: String, parent: DeformerId?, canvas: FloatArray, local: FloatArray = canvas, sweep: Float = 0f): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh(positions = canvas, localPositions = local, uvs = FloatArray(canvas.size), indices = intArrayOf(0, 1, 2)),
			geometryGrid =
				if (sweep != 0f) {
					KeyformGrid(listOf(KeyformAxis(parameterId, floatArrayOf(0f, 1f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(canvas.size))), KeyformCell(intArrayOf(1), MeshDeltaForm(FloatArray(canvas.size) { sweep }))))
				} else {
					null
				},
		)

	/**
	 * A one-cell warp over [corners] with one keyform.
	 *
	 * @param DeformerId  id      The id.
	 * @param DeformerId? parent  The parent deformer.
	 * @param FloatArray  corners The four corners, row-major, u across, in the parent's space.
	 * @return Deformer.Warp The warp.
	 */
	private fun warp(id: DeformerId, parent: DeformerId?, corners: FloatArray): Deformer.Warp =
		Deformer.Warp(id = id, name = id.raw, parent = parent, partId = partId, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(corners)))))

	/**
	 * The rig.
	 *
	 * @return PuppetModel The model.
	 */
	fun model(): PuppetModel {
		val unit = floatArrayOf(0.2f, 0.2f, 0.4f, 0.2f, 0.4f, 0.4f)
		val placeholder = FloatArray(6)

		return PuppetModel(
			parameters = listOf(Parameter(parameterId, "P", -1f, 1f, 0f)),
			parts = listOf(Part(partId, "body", children = drawableIds.map { id -> OrgChild.Drawable(DrawableId(id)) })),
			deformers =
				listOf(
					warp(cage, null, floatArrayOf(300f, 300f, 500f, 300f, 300f, 500f, 500f, 500f)),
					Deformer.Rotation(spin, "spin", cage, partId, 0f, KeyformGrid(listOf(KeyformAxis(parameterId, floatArrayOf(0f, 1f))), listOf(KeyformCell(intArrayOf(0), RotationPivotForm(0.3f, 0.7f, 0f, 1f)), KeyformCell(intArrayOf(1), RotationPivotForm(0.35f, 0.7f, 20f, 1f)))), length = 30f),
					Deformer.Rotation(arm, "arm", null, partId, 30f, KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(700f, 200f, 0f, 1.5f)))), length = 50f),
					Deformer.Rotation(hand, "hand", arm, partId, 0f, KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, -50f, 15f, 1f)))), length = 20f),
					warp(cuff, arm, floatArrayOf(-20f, -30f, 20f, -30f, -20f, -10f, 20f, -10f)),
				),
			drawables =
				listOf(
					drawable("left", null, floatArrayOf(100f, 100f, 140f, 100f, 140f, 140f)),
					drawable("right", null, floatArrayOf(200f, 120f, 260f, 120f, 260f, 180f), sweep = 5f),
					drawable("caged", cage, placeholder, unit, sweep = 0.05f),
					drawable("spun", spin, placeholder, floatArrayOf(-8f, -25f, 8f, -25f, 0f, -5f)),
					drawable("sleeve", arm, placeholder, floatArrayOf(-10f, -40f, 10f, -40f, 0f, -10f)),
					drawable("palm", hand, placeholder, floatArrayOf(-5f, -18f, 5f, -18f, 0f, -4f)),
					drawable("lace", cuff, placeholder, unit),
				),
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
			canvasWidth = 1000f,
			canvasHeight = 800f,
		)
	}

	/**
	 * A session over the rig in Object mode with [targets] selected, the last one active.
	 *
	 * @param List<SelectionTarget> targets The selection.
	 * @return EditorSession The session.
	 */
	fun sessionSelecting(vararg targets: SelectionTarget): EditorSession =
		EditorSession(model()).apply {
			setSelection(Selection(targets.toSet(), targets.lastOrNull()))
		}

	fun drawable(id: String): SelectionTarget = SelectionTarget.Drawable(DrawableId(id))

	fun deformer(id: DeformerId): SelectionTarget = SelectionTarget.Deformer(id)

	/**
	 * Where everything the rig holds is drawn in [model] at [pose]: each drawable's points, each bone's head and
	 * tail, and each warp's lattice, by name.  What [model] no longer holds, or does not draw there, is left out.
	 *
	 * @param PuppetModel             model The model.
	 * @param Map<ParameterId, Float> pose  The pose.
	 * @return Map<String, FloatArray> The world points by item name.
	 */
	fun placesAt(model: PuppetModel, pose: Map<ParameterId, Float> = emptyMap()): Map<String, FloatArray> {
		val places = LinkedHashMap<String, FloatArray>()

		for (id in drawableIds) {
			if (model.drawables.any { drawable -> drawable.id == DrawableId(id) }) {
				captureDrawableWorld(model, pose, DrawableId(id))?.let { geometry -> places[id] = geometry.world }
			}
		}

		for (boneId in boneIds) {
			bonePoseAt(model, pose, boneId)?.let { bone -> places[boneId.raw] = floatArrayOf(bone.headWorldX, bone.headWorldZ, bone.tailWorldX, bone.tailWorldZ) }
		}

		for (warpId in warpIds) {
			warpLatticeAt(model, pose, warpId)?.world?.let { lattice -> places[warpId.raw] = lattice }
		}

		return places
	}

	/**
	 * Asserts every item of [names] is drawn in [after] where [before] drew it, at rest, within a hundredth of a pixel.
	 *
	 * @param PuppetModel             before The model before the edit.
	 * @param PuppetModel             after  The model after it.
	 * @param List<String>            names  The items that must not have moved.
	 * @param Map<ParameterId, Float> pose   The pose to measure at.
	 */
	fun assertStayed(before: PuppetModel, after: PuppetModel, names: List<String>, pose: Map<ParameterId, Float> = emptyMap()) {
		val was = placesAt(before, pose)
		val now = placesAt(after, pose)

		for (name in names) {
			val expected = assertNotNull(was[name], "$name is drawn before the edit")
			val actual = assertNotNull(now[name], "$name is still drawn after the edit")
			assertEquals(expected.size, actual.size, name)

			for (componentIndex in expected.indices) {
				assertTrue(abs(expected[componentIndex] - actual[componentIndex]) <= 0.01f, "$name: component $componentIndex moved from ${expected[componentIndex]} to ${actual[componentIndex]} at $pose")
			}
		}
	}
}