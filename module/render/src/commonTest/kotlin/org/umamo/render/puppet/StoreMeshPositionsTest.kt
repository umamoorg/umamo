package org.umamo.render.puppet

import org.umamo.render.glsl.MAX_GLUES
import org.umamo.render.glsl.WELD_REACH_LIMIT
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * Pins the CPU's copy of the store draw's weld ([weldedStorePositions]) rule by rule, against positions worked
 * out by hand: what it reads is the plan's weld attributes and the pose's intensities, as the draw's shader does.
 */
class StoreMeshPositionsTest {
	private val leftId = DrawableId("left")
	private val rightId = DrawableId("right")
	private val leftPositions = floatArrayOf(0f, 0f, 10f, 0f)
	private val rightPositions = floatArrayOf(20f, 4f, 30f, 4f)

	/** Each side moves toward the other's unwelded vertex by its own weight, and an unglued vertex stays. */
	@Test
	fun eachSideMovesTowardTheOthersUnweldedVertexByItsOwnWeight() {
		val layout = layoutOf(Glue(leftId, rightId, listOf(GluePair(1, 0, 0.5f, 0.25f))))

		assertContentEquals(floatArrayOf(0f, 0f, 15f, 2f), weldedOf(leftId, layout), "left's second vertex goes half of the way to right's first")
		assertContentEquals(floatArrayOf(17.5f, 3f, 30f, 4f), weldedOf(rightId, layout), "right's first goes a quarter of the way to where left's second started")
	}

	/** The glue's intensity at the pose scales the move. */
	@Test
	fun theIntensityScalesTheMove() {
		val layout = layoutOf(Glue(leftId, rightId, listOf(GluePair(1, 0, 1f, 0f))))

		assertContentEquals(floatArrayOf(0f, 0f, 12.5f, 1f), weldedOf(leftId, layout, intensity = 0.25f))
	}

	/** A mesh no vertex of which welds at the pose comes back as the array it was given, not a copy. */
	@Test
	fun aMeshThatDoesNotWeldComesBackAsItself() {
		val layout = layoutOf(Glue(leftId, rightId, listOf(GluePair(1, 0, 1f, 0f))))

		assertSame(leftPositions, weldedOf(leftId, layout, intensity = 0f), "a glue with no intensity welds nothing")
		assertSame(rightPositions, weldedOf(rightId, layout), "a side with no weight welds nothing")
		assertSame(leftPositions, weldedOf(leftId, layout, partner = null), "a partner with no positions welds nothing")
		assertSame(leftPositions, weldedOf(leftId, layout, partner = FloatArray(0)), "and neither does one with fewer vertices than the plan gave it")
		val welded = weldedOf(leftId, layout)
		assertNotSame(leftPositions, welded, "a weld writes a copy")
		assertContentEquals(floatArrayOf(0f, 0f, 10f, 0f), leftPositions, "and leaves the mesh's own positions as they were")
	}

	/** A weld that would move a vertex the reach limit or further, or to no number, leaves it where it is. */
	@Test
	fun aWeldPastTheReachLimitOrToNoNumberIsLeftOut() {
		val layout = layoutOf(Glue(leftId, rightId, listOf(GluePair(1, 0, 1f, 0f))))
		val limit = WELD_REACH_LIMIT.toFloat()

		assertSame(leftPositions, weldedOf(leftId, layout, partner = floatArrayOf(10f + limit, 0f, 30f, 4f)), "a move of the limit itself is left out")
		assertContentEquals(floatArrayOf(0f, 0f, 9f + limit, 0f), weldedOf(leftId, layout, partner = floatArrayOf(9f + limit, 0f, 30f, 4f)), "a move just inside it is made")
		assertSame(leftPositions, weldedOf(leftId, layout, partner = floatArrayOf(Float.NaN, 0f, 30f, 4f)), "a partner at no number is left out")
		assertSame(leftPositions, weldedOf(leftId, layout, partner = floatArrayOf(0f, Float.POSITIVE_INFINITY, 30f, 4f)), "and so is one at infinity")
	}

	/** A vertex two pairs name takes the last pair's weld alone, as the attributes its mesh uploads say. */
	@Test
	fun aVertexInTwoPairsTakesTheLastPairsWeld() {
		val layout = layoutOf(Glue(leftId, rightId, listOf(GluePair(1, 0, 1f, 0f), GluePair(1, 1, 0.5f, 0f))))

		assertContentEquals(floatArrayOf(0f, 0f, 20f, 2f), weldedOf(leftId, layout), "half of the way to right's second vertex, and nothing of the first pair")
	}

	/**
	 * One mesh's welded positions under [layout], with the other mesh at [partner].
	 *
	 * @param DrawableId          id        The mesh to weld.
	 * @param PositionStoreLayout layout    The store's layout.
	 * @param Float               intensity The one glue's intensity at the pose.
	 * @param FloatArray?         partner   The other mesh's unwelded positions, or null for none.
	 * @return FloatArray The positions.
	 */
	private fun weldedOf(
		id: DrawableId,
		layout: PositionStoreLayout,
		intensity: Float = 1f,
		partner: FloatArray? = if (id == leftId) rightPositions else leftPositions,
	): FloatArray {
		val own = if (id == leftId) leftPositions else rightPositions
		val intensities = FloatArray(MAX_GLUES) { 1f }
		intensities[0] = intensity

		return weldedStorePositions(id, own, layout, intensities) { partnerId -> if (partnerId == id) own else partner }
	}

	/**
	 * The store layout of the two two-vertex meshes under one glue.
	 *
	 * @param Glue glue The glue.
	 * @return PositionStoreLayout The layout.
	 */
	private fun layoutOf(glue: Glue): PositionStoreLayout {
		val drawables = listOf(segment(leftId, leftPositions), segment(rightId, rightPositions))

		return planPositionStoreLayout(
			PuppetModel(
				parameters = emptyList(),
				parts = emptyList(),
				deformers = emptyList(),
				drawables = drawables,
				rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
				rootPartId = null,
				glues = listOf(glue),
			),
		)
	}

	/**
	 * A two-vertex mesh with no triangles.
	 *
	 * @param DrawableId id        The drawable.
	 * @param FloatArray positions Its positions.
	 * @return Drawable The drawable.
	 */
	private fun segment(id: DrawableId, positions: FloatArray): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), IntArray(0)),
			geometryGrid = null,
		)
}