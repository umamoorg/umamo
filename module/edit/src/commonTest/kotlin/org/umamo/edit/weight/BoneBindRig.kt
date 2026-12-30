package org.umamo.edit.weight

import org.umamo.geometry.weight.WeightEnvelope
import org.umamo.geometry.weight.WeightSegment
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
import org.umamo.runtime.model.WarpLatticeForm

/*
 * A limb fixture built as a sheet 12 long and 2 wide, with a vertex at every whole number, over three bones that run end to end
 * along its middle.  It hangs from a head bone that lies along its own first quarter, so the head has a place to weigh
 * from when a bind chooses it.  Beside the chain are a bone far off the art, and warps for the binds that take them:
 * two under the middle bone, and one at the root with no bone above it.
 */

/** How many vertices the limb has along its length. */
const val LIMB_COLUMNS: Int = 13

/** How many it has across. */
const val LIMB_ROWS: Int = 3

/** The limb's vertex count. */
const val LIMB_VERTEX_COUNT: Int = LIMB_COLUMNS * LIMB_ROWS

/** The bone the limb hangs from. */
val LIMB_HEAD = DeformerId("head")

/** The first bone of the chain, from 0 to 4. */
val LIMB_FIRST = DeformerId("first")

/** The second, from 4 to 8. */
val LIMB_SECOND = DeformerId("second")

/** The third, from 8 to 12. */
val LIMB_THIRD = DeformerId("third")

/** A bone far off the art. */
val LIMB_FAR = DeformerId("far")

/** A warp under the second bone. */
val LIMB_WARP = DeformerId("warp")

/** Another, after it in the model. */
val LIMB_LATER_WARP = DeformerId("laterWarp")

/** A warp with no bone above it. */
val LIMB_LOOSE_WARP = DeformerId("looseWarp")

/** The limb. */
val LIMB = DrawableId("limb")

/** The parameter the limb's shapes are keyed on. */
val LIMB_PARAMETER = ParameterId("bulge")

/** Every vertex of the limb. */
val LIMB_VERTICES: IntArray = IntArray(LIMB_VERTEX_COUNT) { vertexIndex -> vertexIndex }

/** The limb as it is drawn. */
val LIMB_POSITIONS: FloatArray = FloatArray(LIMB_VERTEX_COUNT * 2) { component -> if (component % 2 == 0) (component / 2 % LIMB_COLUMNS).toFloat() else (component / 2 / LIMB_COLUMNS - 1).toFloat() }

/** The limb's triangles, two to a square. */
val LIMB_TRIANGLES: IntArray =
	(0 until LIMB_ROWS - 1)
		.flatMap { row ->
			(0 until LIMB_COLUMNS - 1).flatMap { column ->
				listOf(limbVertex(column, row), limbVertex(column + 1, row), limbVertex(column, row + 1), limbVertex(column + 1, row), limbVertex(column + 1, row + 1), limbVertex(column, row + 1))
			}
		}.toIntArray()

/** The bones as the default pose draws them. */
val LIMB_BONES: Map<DeformerId, WeightSegment> =
	mapOf(
		LIMB_HEAD to WeightSegment(0.0, 1.0, 3.0, 1.0),
		LIMB_FIRST to WeightSegment(0.0, 0.0, 4.0, 0.0),
		LIMB_SECOND to WeightSegment(4.0, 0.0, 8.0, 0.0),
		LIMB_THIRD to WeightSegment(8.0, 0.0, 12.0, 0.0),
		LIMB_FAR to WeightSegment(500.0, 500.0, 504.0, 500.0),
	)

/**
 * The vertex at a place on the limb.
 *
 * @param Int column How far along, 0 to 12.
 * @param Int row    How far across, 0 to 2; 1 is the middle, where the bones lie.
 * @return Int The vertex.
 */
fun limbVertex(column: Int, row: Int = 1): Int = row * LIMB_COLUMNS + column

/**
 * An envelope that reaches 2 from a bone's line, whole within 1 of it.
 *
 * @param DeformerId boneId The bone.
 * @return WeightEnvelope? The envelope, or null for a deformer that is no drawn bone.
 */
fun limbEnvelope(boneId: DeformerId): WeightEnvelope? = LIMB_BONES[boneId]?.let { bone -> WeightEnvelope(bone, 1.0, 1.0, 1.0) }

/**
 * A number for each deformer, so that what a vertex has under one can be told from what it has under another.  Only
 * [LIMB_LATER_WARP] and [LIMB_LOOSE_WARP] share theirs.
 *
 * @param DeformerId deformerId The deformer.
 * @return Float The number.
 */
fun limbDeformerNumber(deformerId: DeformerId): Float = 1000f * (1 + deformerId.raw.length) + deformerId.raw.first().code

/**
 * Keyed offsets over a set of vertices, on two keys.  Each says its key, its vertex, and [base].
 *
 * @param IntArray   vertices The vertices.
 * @param Float      base     The number the offsets start from.
 * @param FloatArray keys     The keys.
 * @return KeyformGrid<MeshDeltaForm> The offsets.
 */
fun limbOffsets(vertices: IntArray, base: Float, keys: FloatArray = floatArrayOf(0f, 1f)): KeyformGrid<MeshDeltaForm> =
	KeyformGrid(
		listOf(KeyformAxis(LIMB_PARAMETER, keys)),
		keys.indices.map { keyIndex -> KeyformCell(intArrayOf(keyIndex), MeshDeltaForm(FloatArray(vertices.size * 2) { component -> base + keyIndex * 100f + vertices[component / 2] + component % 2 * 0.5f })) },
	)

/**
 * Returns a unique rest coordinate pair for a vertex under a deformer, built on [limbDeformerNumber].
 *
 * @param DeformerId deformerId  The deformer.
 * @param Int        vertexIndex The vertex.
 * @return List<Float> The x and y.
 */
fun limbRest(deformerId: DeformerId, vertexIndex: Int): List<Float> = listOf(limbDeformerNumber(deformerId) + vertexIndex, limbDeformerNumber(deformerId) + vertexIndex + 0.5f)

/**
 * Where the limb's vertices go when they join a deformer's group ([limbRest]).
 *
 * @param DeformerId deformerId The deformer.
 * @param Boolean    keyed      Whether the limb brings keyed shapes.
 * @return BindPlaces The places.
 */
fun limbPlaces(deformerId: DeformerId, keyed: Boolean = false): BindPlaces =
	BindPlaces(LIMB_VERTICES.flatMap { vertexIndex -> limbRest(deformerId, vertexIndex) }.toFloatArray(), if (keyed) limbOffsets(LIMB_VERTICES, limbDeformerNumber(deformerId)) else null)

/**
 * The limb as the default pose draws it.
 *
 * @param Boolean   keyed    Whether it brings keyed shapes.
 * @param IntArray? vertices The vertices to weight, or null for all of them.
 * @param Function  placesOf Where its vertices go when they join a deformer's group.
 * @return BindDrawable The limb to bind.
 */
fun limbToBind(keyed: Boolean = false, vertices: IntArray? = null, placesOf: (DeformerId) -> BindPlaces? = { deformerId -> limbPlaces(deformerId, keyed) }): BindDrawable = BindDrawable(LIMB, LIMB_POSITIONS, vertices, placesOf)

/**
 * A puppet with the limb on its bones.
 *
 * @param SkinBinding? skin     The limb's skin.
 * @param DeformerId?  parentId The deformer it hangs from.
 * @return PuppetModel The puppet.
 */
fun limbPuppet(skin: SkinBinding? = null, parentId: DeformerId? = LIMB_HEAD): PuppetModel {
	/**
	 * An unkeyed bone.
	 *
	 * @param DeformerId  id     The bone.
	 * @param DeformerId? parent The deformer it hangs from.
	 * @return Deformer.Rotation The bone.
	 */
	fun bone(id: DeformerId, parent: DeformerId?): Deformer.Rotation =
		Deformer.Rotation(id = id, name = id.raw, parent = parent, partId = null, baseAngle = 0f, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, 0f, 0f, 1f)))))

	/**
	 * An unkeyed warp of one cell.
	 *
	 * @param DeformerId  id     The warp.
	 * @param DeformerId? parent The deformer it hangs from.
	 * @return Deformer.Warp The warp.
	 */
	fun warp(id: DeformerId, parent: DeformerId?): Deformer.Warp =
		Deformer.Warp(id = id, name = id.raw, parent = parent, partId = null, rows = 1, columns = 1, isQuadTransform = false, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(FloatArray(8))))))

	return PuppetModel(
		parameters = emptyList(),
		parts = emptyList(),
		deformers =
			listOf(
				bone(LIMB_HEAD, null),
				bone(LIMB_FIRST, LIMB_HEAD),
				bone(LIMB_SECOND, LIMB_FIRST),
				bone(LIMB_THIRD, LIMB_SECOND),
				bone(LIMB_FAR, LIMB_HEAD),
				warp(LIMB_WARP, LIMB_SECOND),
				warp(LIMB_LATER_WARP, LIMB_SECOND),
				warp(LIMB_LOOSE_WARP, null),
			),
		drawables =
			listOf(
				Drawable(
					id = LIMB,
					name = LIMB.raw,
					parentDeformerId = parentId,
					blendMode = BlendMode.Normal,
					maskedBy = emptyList(),
					mesh = DrawableMesh.withLocalEqualToCanvas(LIMB_POSITIONS, FloatArray(LIMB_VERTEX_COUNT * 2), LIMB_TRIANGLES),
					geometryGrid = null,
					skin = skin,
				),
			),
		rootChildren = emptyList(),
		rootPartId = null,
	)
}