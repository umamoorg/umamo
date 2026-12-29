package org.umamo.runtime.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Which edges a mesh holds as loose ([looseEdgesOf]), and that a mesh moved or mapped anew keeps them.
 */
class LooseEdgesTest {
	/** Two triangles over the vertices 0 to 3, sharing the edge 1-2. */
	private val strip = intArrayOf(0, 1, 2, 1, 3, 2)

	/** The strip with a line of two edges off vertex 3. */
	private val withLine =
		DrawableMesh(
			positions = FloatArray(12) { component -> component.toFloat() },
			localPositions = FloatArray(12) { component -> component / 10f },
			uvs = FloatArray(12) { component -> component / 20f },
			indices = strip,
			looseEdges = intArrayOf(3, 4, 4, 5),
		)

	@Test
	fun aSideOfATriangleIsNotLoose() {
		assertContentEquals(intArrayOf(3, 4), looseEdgesOf(intArrayOf(0, 1, 2, 1, 3, 4, 3, 2), strip, 5))
	}

	@Test
	fun anEdgeComesOutOnceLowVertexFirstInTheOrderOffered() {
		assertContentEquals(intArrayOf(4, 5, 0, 3), looseEdgesOf(intArrayOf(5, 4, 3, 0, 4, 5, 0, 3), strip, 6))
	}

	@Test
	fun aCandidateThatIsNoEdgeOfTheMeshIsLeftOut() {
		assertContentEquals(intArrayOf(0, 3), looseEdgesOf(intArrayOf(4, 4, -1, 2, 1, 5, 0, 3), strip, 5))
	}

	@Test
	fun aMeshWithoutAnyHoldsTheOneEmptyList() {
		assertSame(NO_LOOSE_EDGES, looseEdgesOf(IntArray(0), strip, 4))
		assertSame(NO_LOOSE_EDGES, looseEdgesOf(intArrayOf(0, 1, 2, 2), strip, 4))
	}

	@Test
	fun aMeshMovedOrMappedAnewKeepsItsLooseEdges() {
		assertSame(withLine.looseEdges, withLine.withPositions(FloatArray(12), FloatArray(12)).looseEdges)
		assertSame(withLine.looseEdges, withLine.withUvs(FloatArray(12)).looseEdges)
	}

	@Test
	fun halfAnEdgeIsRefused() {
		assertFailsWith<IllegalArgumentException> { DrawableMesh.withLocalEqualToCanvas(FloatArray(8), FloatArray(8), strip, intArrayOf(0, 3, 1)) }
	}

	/** The quad's other diagonal is a loose edge someone added, so a reload must not replace the mesh. */
	@Test
	fun aBirthQuadWithALooseEdgeIsNoLongerUntouched() {
		val corners = floatArrayOf(0f, 0f, 8f, 0f, 8f, 8f, 0f, 8f)
		val artUvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
		val indices = intArrayOf(0, 1, 2, 0, 2, 3)

		assertTrue(DrawableMesh.withLocalEqualToCanvas(corners, artUvs, indices).isUntouchedBirthQuad(artUvs, 8, 8, 0f, 0f))
		assertFalse(DrawableMesh.withLocalEqualToCanvas(corners, artUvs, indices, intArrayOf(1, 3)).isUntouchedBirthQuad(artUvs, 8, 8, 0f, 0f))
	}
}