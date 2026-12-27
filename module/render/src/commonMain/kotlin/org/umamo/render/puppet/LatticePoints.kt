package org.umamo.render.puppet

import org.umamo.render.eval.WarpWorld
import org.umamo.runtime.model.WarpLatticeLayout

/** The dots a slim outline draws: its four corners, which the layout lists first. */
private const val OUTLINE_DOT_COUNT = 4

/** The four sides between a slim outline's dotted corners, which its points list first and around the ring. */
private val OUTLINE_CORNER_SIDES = intArrayOf(0, 1, 1, 2, 2, 3, 3, 0)

/**
 * One warp's lattice as the current pose draws it: its layout and its control points in world space.  A lattice
 * shown only because its area shows every warp draws slim, so an area full of them stays readable; a selected or
 * active one shows its whole grid ([shapeFor]).
 *
 * @property WarpLatticeLayout layout The lattice's points, grid lines, and cells.
 * @property FloatArray        world  The control points, interleaved x, z, in the layout's point order.
 */
class LatticePoints(
	val layout: WarpLatticeLayout,
	override val world: FloatArray,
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

	/** The whole grid as drawn: every control point dotted, every grid line. */
	val full: DeformerShape by lazy(LazyThreadSafetyMode.PUBLICATION) {
		DeformerShape(world, layout.edgeEndpoints, layout.pointCount, dotSpacing = pointSpacing(world, layout.edgeEndpoints, layout.pointCount))
	}

	/**
	 * The slim outline as drawn: the border points gathered out of [world] in the layout's outline order
	 * ([WarpLatticeLayout.outlinePointIndices]), the four corners first and dotted alone, and the border ring's edges.
	 */
	val outline: DeformerShape by lazy(LazyThreadSafetyMode.PUBLICATION) {
		val indices = layout.outlinePointIndices
		val positions = FloatArray(indices.size * 2)

		for (slot in indices.indices) {
			positions[slot * 2] = world[indices[slot] * 2]
			positions[slot * 2 + 1] = world[indices[slot] * 2 + 1]
		}

		// Only the corners are dotted, so the spacing is theirs, measured along the outline's four sides and not
		// along the border points between them.
		DeformerShape(positions, layout.outlineEdgeEndpoints, OUTLINE_DOT_COUNT, dotSpacing = pointSpacing(positions, OUTLINE_CORNER_SIDES, OUTLINE_DOT_COUNT))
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
 * A warp's lattice from its baked world: the world control points ([WarpWorld.worldControlPoints]) over the layout
 * its size gives.  [earlier] is handed back when its points did not move, and its layout is kept when the size did
 * not change.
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
	val unmoved = earlier != null && earlier.layout === layout && earlier.world.contentEquals(points)

	return if (unmoved) earlier else LatticePoints(layout, points)
}