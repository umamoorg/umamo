package org.umamo.ui.transform

import org.umamo.render.eval.DrawableSpaceResolver
import org.umamo.render.eval.parentSpaceAt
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
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.assertNotNull

/**
 * The rig the skin tests move and re-home over: a strip of four vertices under a cage that leans as the rig turns,
 * weighted to an upper bone and to a lower bone on its end, both of which swing with the turn.  The first vertex is
 * the upper bone's whole and the last the lower bone's; the two between are on both bones and leave the cage a
 * quarter.  The strip's own keyforms and the lower bone's offsets are not zero at the default pose, and one of the
 * lower bone's members rests a pixel from where the upper bone holds the same vertex, so no share of the strip is
 * its stored rest array and the shares do not rest on one another.  Its runtime target allows a vertex two deformers, so
 * the two in the middle are over the limit.
 *
 * Beside the strip the rig holds each of its shares as a plain drawable of its own: the strip with no skin under the
 * cage, and each influence's members under that influence's bone.  They are what the strip is measured against,
 * since each one moves and is kept in place by the code a drawable with no skin goes through.
 */
internal object SkinTestRig {
	val turn = ParameterId("Turn")
	val cage = DeformerId("cage")
	val upper = DeformerId("upper")
	val lower = DeformerId("lower")
	val strip = DrawableId("strip")
	val parentShare = DrawableId("parentShare")
	val upperShare = DrawableId("upperShare")
	val lowerShare = DrawableId("lowerShare")

	/** The rest pose, both ends of the turn, and a pose between keys. */
	val poses: List<Map<ParameterId, Float>> = listOf(emptyMap(), mapOf(turn to -1f), mapOf(turn to 1f), mapOf(turn to 0.4f))

	/** Where the strip is laid out on the canvas, y down. */
	private val canvas = floatArrayOf(100f, 90f, 130f, 110f, 160f, 90f, 190f, 110f)

	/**
	 * A grid over the turn at -1, 0, and 1.
	 *
	 * @param TForm low  The form at -1.
	 * @param TForm rest The form at 0.
	 * @param TForm high The form at 1.
	 * @return KeyformGrid<TForm> The grid.
	 */
	private fun <TForm> turnGrid(low: TForm, rest: TForm, high: TForm): KeyformGrid<TForm> =
		KeyformGrid(listOf(KeyformAxis(turn, floatArrayOf(-1f, 0f, 1f))), listOf(KeyformCell(intArrayOf(0), low), KeyformCell(intArrayOf(1), rest), KeyformCell(intArrayOf(2), high)))

	/**
	 * A bone that swings [swing] degrees either way with the turn about an origin that stays put.
	 *
	 * @param DeformerId  id      The bone.
	 * @param DeformerId? parent  Its parent.
	 * @param Float       originX Its origin's x in its parent's space.
	 * @param Float       originY Its origin's y there.
	 * @param Float       swing   How far it swings at each end of the turn, in degrees.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, parent: DeformerId?, originX: Float, originY: Float, swing: Float): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid = turnGrid(RotationPivotForm(originX, originY, -swing, 1f), RotationPivotForm(originX, originY, 0f, 1f), RotationPivotForm(originX, originY, swing, 1f)),
			length = 60f,
		)

	/**
	 * A plain drawable holding one influence's members under that influence's deformer, with the influence's own
	 * rest positions and keyed offsets.
	 *
	 * @param DrawableId    id        The drawable.
	 * @param SkinInfluence influence The influence.
	 * @return Drawable The share.
	 */
	private fun shareOf(id: DrawableId, influence: SkinInfluence): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = influence.deformerId,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh(influence.restPositions.copyOf(), influence.restPositions.copyOf(), FloatArray(influence.restPositions.size), intArrayOf(0, 1, 2)),
			geometryGrid = influence.offsetGrid,
		)

	/**
	 * The rig.
	 *
	 * @return PuppetModel The model, over fresh arrays.
	 */
	fun model(): PuppetModel {
		val upright = floatArrayOf(0f, 0f, 200f, 0f, 0f, 200f, 200f, 200f)
		val leaning = floatArrayOf(20f, 0f, 220f, 0f, 0f, 200f, 200f, 200f)
		val cageWarp =
			Deformer.Warp(
				id = cage,
				name = cage.raw,
				parent = null,
				partId = null,
				rows = 1,
				columns = 1,
				isQuadTransform = true,
				geometryGrid = KeyformGrid(listOf(KeyformAxis(turn, floatArrayOf(-1f, 1f))), listOf(KeyformCell(intArrayOf(0), WarpLatticeForm(upright)), KeyformCell(intArrayOf(1), WarpLatticeForm(leaning)))),
			)
		val skeleton =
			PuppetModel(
				parameters = listOf(Parameter(turn, "Turn", -1f, 1f, 0f)),
				parts = emptyList(),
				deformers = listOf(cageWarp, bone(upper, null, 100f, 100f, 40f), bone(lower, upper, 60f, 0f, 30f)),
				drawables = emptyList(),
				rootChildren = emptyList(),
				rootPartId = null,
			)
		// The strip's base in the cage's own coordinates, so that with no keyform delta it rests on its canvas layout.
		val world = FloatArray(canvas.size) { componentIndex -> if (componentIndex % 2 == 0) canvas[componentIndex] else -canvas[componentIndex] }
		val base = assertNotNull(parentSpaceAt(skeleton, cage)).worldToLocalLinearized(world, FloatArray(canvas.size) { 0.5f }, (0 until 4).toSet())
		val ownGrid =
			turnGrid(
				MeshDeltaForm(FloatArray(8) { componentIndex -> if (componentIndex % 2 == 0) -0.01f else 0f }),
				MeshDeltaForm(floatArrayOf(0f, 0f, 0.005f, 0f, 0f, 0f, 0f, 0f)),
				MeshDeltaForm(FloatArray(8) { componentIndex -> if (componentIndex % 2 == 0) 0.01f else 0f }),
			)
		val lowerOffsets = turnGrid(MeshDeltaForm(floatArrayOf(2f, 0f, 0f, 0f, 0f, 3f)), MeshDeltaForm(floatArrayOf(0f, 0f, 0.5f, 0f, 0f, 0f)), MeshDeltaForm(floatArrayOf(-2f, 0f, 0f, 0f, 0f, -3f)))
		val skin =
			SkinBinding(
				listOf(
					// The upper bone's frame starts at (100, 100) on the canvas at rest.
					SkinInfluence(upper, intArrayOf(0, 1, 2), floatArrayOf(1f, 0.5f, 0.25f), floatArrayOf(0f, -10f, 30f, 10f, 60f, -10f)),
					// The lower bone's starts at (160, 100); its second member rests off the layout.
					SkinInfluence(lower, intArrayOf(1, 2, 3), floatArrayOf(0.25f, 0.5f, 1f), floatArrayOf(-30f, 10f, 0.75f, -10.5f, 30f, 10f), lowerOffsets),
				),
			)
		val skinned =
			Drawable(
				id = strip,
				name = strip.raw,
				parentDeformerId = cage,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh(canvas.copyOf(), base, FloatArray(8), intArrayOf(0, 1, 2, 1, 3, 2)),
				geometryGrid = ownGrid,
				skin = skin,
			)
		val shares = listOf(skinned.copy(id = parentShare, name = parentShare.raw, skin = null), shareOf(upperShare, skin.influences[0]), shareOf(lowerShare, skin.influences[1]))

		return skeleton.copy(drawables = listOf(skinned) + shares, runtimeTarget = RuntimeTarget.Cubism53)
	}

	/**
	 * A drawable's world positions at [pose].
	 *
	 * @param PuppetModel             model      The rig.
	 * @param DrawableId              drawableId The drawable.
	 * @param Map<ParameterId, Float> pose       The pose.
	 * @return FloatArray The world positions, interleaved.
	 */
	fun worldOf(model: PuppetModel, drawableId: DrawableId, pose: Map<ParameterId, Float>): FloatArray =
		assertNotNull(DrawableSpaceResolver(model, pose).worldPosed(drawableId), "$drawableId is drawn at $pose")

	/**
	 * Where the strip's three shares put it at [pose], summed by the strip's weights: the strip's own world positions
	 * worked out from drawables with no skin.
	 *
	 * @param PuppetModel             model The rig, its shares moved as the strip was.
	 * @param Map<ParameterId, Float> pose  The pose.
	 * @return FloatArray The strip's world positions, interleaved.
	 */
	fun blendOfShares(model: PuppetModel, pose: Map<ParameterId, Float>): FloatArray {
		val skin = assertNotNull(model.drawables.single { drawable -> drawable.id == strip }.skin)
		val parentWorld = worldOf(model, parentShare, pose)
		val blend = FloatArray(parentWorld.size) { componentIndex -> skin.parentWeightAt(componentIndex / 2) * parentWorld[componentIndex] }

		for ((influence, shareId) in skin.influences.zip(listOf(upperShare, lowerShare))) {
			val shareWorld = worldOf(model, shareId, pose)

			for (memberIndex in 0 until influence.memberCount) {
				val vertexIndex = influence.vertices[memberIndex]
				blend[vertexIndex * 2] += influence.weights[memberIndex] * shareWorld[memberIndex * 2]
				blend[vertexIndex * 2 + 1] += influence.weights[memberIndex] * shareWorld[memberIndex * 2 + 1]
			}
		}

		return blend
	}

	/**
	 * The share drawables, each with the strip's vertex every one of its own stands for.
	 *
	 * @param PuppetModel model The rig.
	 * @return Map<DrawableId, IntArray> Per share, the strip vertex of each of its vertices.
	 */
	fun shareVertices(model: PuppetModel): Map<DrawableId, IntArray> {
		val skin = assertNotNull(model.drawables.single { drawable -> drawable.id == strip }.skin)

		return mapOf(parentShare to intArrayOf(0, 1, 2, 3), upperShare to skin.influences[0].vertices, lowerShare to skin.influences[1].vertices)
	}
}