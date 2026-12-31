package org.umamo.render.puppet

import org.umamo.render.eval.WarpWorld
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.WarpLatticeLayout
import org.umamo.runtime.model.latticeDepthsEqual

/** The dot count for a slim outline, covering its four corners (listed first by the layout). */
private const val OUTLINE_DOT_COUNT = 4

/**
 * The four sides between a slim outline's dotted corners, which its points list first and around the ring.  Each side
 * is numbered by the corner it starts at.
 */
private val OUTLINE_CORNER_SIDES = intArrayOf(0, 1, 1, 2, 2, 3, 3, 0)

/**
 * One warp lattice in world space.  Idle lattices draw as a slim outline; selected and active lattices draw the
 * full grid ([shapeFor]).
 *
 * @property WarpLatticeLayout layout The lattice's points, grid lines, and cells.
 * @property FloatArray        world  The control points, interleaved x, z, in the layout's point order.
 * @property LatticeDepth      depth  How deep each control point sits, which only the spacing of the dots reads.
 */
class LatticePoints(
	val layout: WarpLatticeLayout,
	override val world: FloatArray,
	val depth: LatticeDepth = LatticeDepth.Flat,
) : DeformerPoints {
	/** The mean of the control points. */
	override val center: FloatArray by lazy(LazyThreadSafetyMode.PUBLICATION) {
		var sumX = 0f
		var sumZ = 0f

		for (pointIndex in 0 until layout.pointCount) {
			sumX += world[pointIndex * 2]
			sumZ += world[pointIndex * 2 + 1]
		}

		floatArrayOf(sumX / layout.pointCount, sumZ / layout.pointCount)
	}

	/** The whole grid as drawn, with every control point dotted and every grid line included. */
	val full: DeformerShape by lazy(LazyThreadSafetyMode.PUBLICATION) {
		DeformerShape(world, layout.edgeEndpoints, layout.pointCount, dotSpacing = pointSpacing(world, layout.edgeEndpoints, layout.pointCount, depth))
	}

	/**
	 * The slim outline as drawn, made of the border points gathered out of [world] in the layout's outline order
	 * ([WarpLatticeLayout.outlinePointIndices]), the four corners first and dotted alone, and the border ring's edges.
	 */
	val outline: DeformerShape by lazy(LazyThreadSafetyMode.PUBLICATION) {
		val indices = layout.outlinePointIndices
		val positions = FloatArray(indices.size * 2)

		for (slot in indices.indices) {
			positions[slot * 2] = world[indices[slot] * 2]
			positions[slot * 2 + 1] = world[indices[slot] * 2 + 1]
		}

		DeformerShape(positions, layout.outlineEdgeEndpoints, OUTLINE_DOT_COUNT, dotSpacing = cornerSpacing())
	}

	/**
	 * How far apart the outline's four corners sit, going along the border.  A lattice wrapped into a closed shape
	 * brings two corners to the same place, and the straight distance between them would shrink their dots to nothing.
	 *
	 * @return Float The spacing.
	 */
	private fun cornerSpacing(): Float {
		val indices = layout.outlinePointIndices
		val edges = layout.outlineEdgeEndpoints
		val sideLengths = FloatArray(OUTLINE_DOT_COUNT)
		var side = 0

		for (edgeStart in edges.indices step 2) {
			val slot = edges[edgeStart]

			// The edges run around the ring, so a side goes on until one starts at the next corner.
			if (slot < OUTLINE_DOT_COUNT) {
				side = slot
			}

			sideLengths[side] += pointGap(world, depth, indices[slot], indices[edges[edgeStart + 1]])
		}

		return medianNearestGap(OUTLINE_CORNER_SIDES, OUTLINE_DOT_COUNT) { corner, _ -> sideLengths[corner] }
	}

	/**
	 * The [outline] for an idle lattice, else the [full] grid: the one rule the lattice's draws and the picks over
	 * them read.
	 *
	 * @param DeformerRole role The lattice's role.
	 * @return DeformerShape The drawn shape.
	 */
	override fun shapeFor(role: DeformerRole): DeformerShape = if (role == DeformerRole.Idle) outline else full
}

/**
 * Builds a warp's lattice from its baked world using the world control points ([WarpWorld.worldControlPoints]) over the layout
 * its size gives.  [earlier] is handed back when its points moved neither on the art plane nor in depth, and its
 * layout is kept when the size did not change.
 *
 * @param WarpWorld      world   The warp's baked world.
 * @param LatticePoints? earlier The lattice the previous pose produced for this warp, or null.
 * @return LatticePoints? The lattice, or null when the bake's point count does not match the warp's size.
 */
internal fun latticePointsOf(world: WarpWorld, earlier: LatticePoints?): LatticePoints? {
	val layout =
		earlier?.layout?.takeIf { held -> held.rows == world.rows && held.columns == world.cols }
			?: WarpLatticeLayout(world.rows, world.cols)

	if (world.controlPoints.size != layout.pointCount * 2) {
		return null
	}

	val points = world.worldControlPoints()
	val unmoved = earlier != null && earlier.layout === layout && earlier.world.contentEquals(points) && latticeDepthsEqual(earlier.depth, world.depth, layout.pointCount)

	return if (unmoved) earlier else LatticePoints(layout, points, world.depth)
}