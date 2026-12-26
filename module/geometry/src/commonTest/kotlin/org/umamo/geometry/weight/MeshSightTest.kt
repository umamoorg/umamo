package org.umamo.geometry.weight

import org.umamo.geometry.mesh.PlanarTriangleMesh
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What blocks the line between two places over a mesh, and what does not. */
class MeshSightTest {
	private val left = sheet(0.0, 0.0, 2.0, 2.0, 4, 4)

	@Test
	fun leavingTheMeshIsClearAndComingBackIsNot() {
		val sight = MeshSight(joined(left, sheet(3.0, 0.0, 5.0, 2.0, 4, 4)))

		assertTrue(sight.isClear(0.3, 1.1, 1.7, 0.4), "over one piece")
		assertTrue(sight.isClear(0.3, 1.1, 2.5, 1.1), "off it, into the gap")
		assertFalse(sight.isClear(0.3, 1.1, 4.0, 1.1), "across the gap")
		assertFalse(sight.isClear(2.0, 1.1, 4.0, 1.1), "across the gap from its very edge")
		assertFalse(sight.isClear(2.5, 1.1, 4.0, 1.1), "onto the mesh from off it")
	}

	/** Art is not cut to the last pixel: a gap far narrower than the art is no gap, and one that can be seen is. */
	@Test
	fun aHairlineGapIsNotAGap() {
		assertTrue(MeshSight(joined(left, sheet(2.0002, 0.0, 5.0, 2.0, 6, 4))).isClear(0.3, 1.1, 4.0, 1.1))
		assertFalse(MeshSight(joined(left, sheet(2.02, 0.0, 5.0, 2.0, 6, 4))).isClear(0.3, 1.1, 4.0, 1.1))
	}

	@Test
	fun aCornerThatIsNotANumberLeavesTheRestAsItWas() {
		val mesh = joined(left, sheet(2.0002, 0.0, 5.0, 2.0, 6, 4), left)
		val positions = mesh.positions.copyOf()

		for (component in positions.size - left.positions.size until positions.size) {
			positions[component] = Float.NaN
		}

		val sight = MeshSight(PlanarTriangleMesh(positions, mesh.triangles, IntArray(0)))

		assertEquals(5.0, sight.extent, 1e-6)
		assertTrue(sight.isClear(0.3, 1.1, 4.0, 1.1))
	}

	/**
	 * A line along an edge that two triangles share is on the mesh, whichever way the art is turned.  Rounding can put
	 * it a hair outside both, which would read as a gap before the triangles past the edge's end.
	 */
	@Test
	fun aLineAlongASharedEdgeStaysOnTheMesh() {
		val flat = sheet(-1.0, -1.0, 1.0, 1.0, 8, 2)
		// The first two vertices of the middle row, and how many such edges the row holds.
		val first = 9
		val second = 10
		val edgesInRow = 8

		for (turn in 1..720) {
			val angle = turn * 0.0087
			val size = 100.0 + turn
			val positions = FloatArray(flat.positions.size)

			for (vertex in 0 until flat.vertexCount) {
				val x = flat.positions[vertex * 2] * size
				val y = flat.positions[vertex * 2 + 1] * size
				positions[vertex * 2] = (x * cos(angle) - y * sin(angle)).toFloat()
				positions[vertex * 2 + 1] = (x * sin(angle) + y * cos(angle)).toFloat()
			}

			val firstX = positions[first * 2].toDouble()
			val firstY = positions[first * 2 + 1].toDouble()
			val alongX = positions[second * 2] - firstX
			val alongY = positions[second * 2 + 1] - firstY
			val sight = MeshSight(PlanarTriangleMesh(positions, flat.triangles, IntArray(0)))

			for (startShare in listOf(0.0, 0.1, 0.3, 0.7)) {
				assertTrue(sight.isClear(firstX + alongX * startShare, firstY + alongY * startShare, firstX + alongX * edgesInRow, firstY + alongY * edgesInRow), "turned by $angle, from $startShare along the edge")
			}
		}
	}

	@Test
	fun aPlaceSeesItself() {
		assertTrue(MeshSight(left).isClear(1.0, 1.0, 1.0, 1.0))
		assertTrue(MeshSight(PlanarTriangleMesh(FloatArray(0), IntArray(0), IntArray(0))).isClear(0.0, 0.0, 1.0, 1.0), "nothing blocks over no mesh")
	}
}