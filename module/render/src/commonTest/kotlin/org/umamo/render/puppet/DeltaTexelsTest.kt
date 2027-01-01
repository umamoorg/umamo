package org.umamo.render.puppet

import org.umamo.render.device.RecordedTexture
import org.umamo.render.device.RecordingRenderDevice
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.ParameterId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Tests [keyformCellCount] and [buildDeltaTexels] for the RG delta texture layout. */
class DeltaTexelsTest {
	private val paramA = ParameterId("A")
	private val paramB = ParameterId("B")

	/**
	 * Reads texel (vertex, cell) out of the row-major RG buffer.
	 *
	 * @param FloatArray texels      The flattened RG texel buffer.
	 * @param Int        cellCount   The number of columns (cells) per vertex.
	 * @param Int        vertexIndex The vertex row index.
	 * @param Int        cellIndex   The cell column index.
	 * @return Pair<Float, Float> The (dx, dy) delta at that texel.
	 */
	private fun texelAt(texels: FloatArray, cellCount: Int, vertexIndex: Int, cellIndex: Int): Pair<Float, Float> {
		val at = (vertexIndex * cellCount + cellIndex) * 2

		return texels[at] to texels[at + 1]
	}

	@Test
	fun keyformCellCountIsTheProductOfAxisKeyCounts() {
		val grid =
			KeyformGrid<MeshDeltaForm>(
				axes = listOf(KeyformAxis(paramA, floatArrayOf(-1f, 0f, 1f)), KeyformAxis(paramB, floatArrayOf(0f, 1f))),
				cells = emptyList(),
			)
		assertEquals(6, keyformCellCount(grid), "3 keys x 2 keys = 6 cells")
	}

	@Test
	fun keyformCellCountFloorsAtOneForAnAxislessGrid() {
		val grid = KeyformGrid<MeshDeltaForm>(axes = emptyList(), cells = emptyList())
		assertEquals(1, keyformCellCount(grid), "an axis-less grid still has its single rest cell")
	}

	@Test
	fun buildDeltaTexelsPlacesEachCellInItsLinearColumn() {
		// Cell 0 shifts vertex 1 only; cell 1 shifts vertex 0 only, catching transposes or column offsets.
		val grid =
			KeyformGrid(
				axes = listOf(KeyformAxis(paramA, floatArrayOf(0f, 1f))),
				cells =
					listOf(
						KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(0f, 0f, 5f, 6f))),
						KeyformCell(intArrayOf(1), MeshDeltaForm(floatArrayOf(7f, 8f, 0f, 0f))),
					),
			)
		val texels = buildDeltaTexels(grid, vertexCount = 2, cellCount = 2)
		assertEquals(2 * 2 * 2, texels.size, "vertexCount * cellCount * 2")
		assertEquals(0f to 0f, texelAt(texels, 2, vertexIndex = 0, cellIndex = 0))
		assertEquals(7f to 8f, texelAt(texels, 2, vertexIndex = 0, cellIndex = 1))
		assertEquals(5f to 6f, texelAt(texels, 2, vertexIndex = 1, cellIndex = 0))
		assertEquals(0f to 0f, texelAt(texels, 2, vertexIndex = 1, cellIndex = 1))
	}

	/** A device with too few rows gets a wider texture of no more rows than it can hold, with room for every texel. */
	@Test
	fun aDeltaTextureRunsOnPastTheDevicesRows() {
		val device = RecordingRenderDevice(maxTextureEdge = 16)
		val fitting = assertIs<RecordedTexture>(device.createDeltaTexture(FloatArray(16 * 3 * 2), vertexCount = 16, columnCount = 3))
		assertEquals(3 to 16, fitting.width to fitting.height, "a row per vertex while they fit")

		val dense = assertIs<RecordedTexture>(device.createDeltaTexture(FloatArray(17 * 3 * 2), vertexCount = 17, columnCount = 3))
		assertEquals(4 to 13, dense.width to dense.height, "51 texels in rows of 4")
	}

	@Test
	fun buildDeltaTexelsUsesTheAxisMajorLinearIndex() {
		// Axis 0 runs fastest (stride 1), matching WeightedCell.linearIndex.
		val grid =
			KeyformGrid(
				axes = listOf(KeyformAxis(paramA, floatArrayOf(0f, 1f)), KeyformAxis(paramB, floatArrayOf(0f, 1f))),
				cells = listOf(KeyformCell(intArrayOf(0, 1), MeshDeltaForm(floatArrayOf(9f, 9f)))),
			)
		val texels = buildDeltaTexels(grid, vertexCount = 1, cellCount = 4)
		assertEquals(9f to 9f, texelAt(texels, 4, vertexIndex = 0, cellIndex = 2), "coordinate (0,1) lands in column 2")
		assertEquals(0f to 0f, texelAt(texels, 4, vertexIndex = 0, cellIndex = 1), "column 1 is coordinate (1,0), unkeyed here")
	}

	@Test
	fun buildDeltaTexelsZeroFillsAMissingCell() {
		// A grid whose cells do not cover every combination: the absent cell means no offset from rest.
		val grid =
			KeyformGrid(
				axes = listOf(KeyformAxis(paramA, floatArrayOf(0f, 1f))),
				cells = listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(3f, 4f)))),
			)
		val texels = buildDeltaTexels(grid, vertexCount = 1, cellCount = 2)
		assertEquals(3f to 4f, texelAt(texels, 2, 0, 0))
		assertEquals(0f to 0f, texelAt(texels, 2, 0, 1), "the unkeyed cell contributes no delta")
	}

	@Test
	fun buildDeltaTexelsZeroFillsWhenTheDeltaArrayIsShorterThanTheMesh() {
		// A form can carry fewer vertices than the mesh; the missing tail reads as rest.
		val grid =
			KeyformGrid(
				axes = listOf(KeyformAxis(paramA, floatArrayOf(0f))),
				cells = listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(1f, 2f)))),
			)
		val texels = buildDeltaTexels(grid, vertexCount = 3, cellCount = 1)
		assertEquals(1f to 2f, texelAt(texels, 1, vertexIndex = 0, cellIndex = 0))
		assertEquals(0f to 0f, texelAt(texels, 1, vertexIndex = 1, cellIndex = 0), "vertex past the delta array reads rest")
		assertEquals(0f to 0f, texelAt(texels, 1, vertexIndex = 2, cellIndex = 0))
	}
}