package org.umamo.render.puppet

import org.umamo.render.device.GpuTexture
import org.umamo.render.device.RenderDevice
import org.umamo.render.device.TextureFilter
import org.umamo.runtime.eval.cellsByLinearIndex
import org.umamo.runtime.eval.meshGridDefaultDeltas
import org.umamo.runtime.keyform.cellCount
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.ParameterId

/**
 * Returns the delta texture width for a keyform grid (product of each axis's key count, floored at 1).
 * Unkeyed drawables get a single zero column so they share the keyed shader path.
 *
 * @param KeyformGrid? grid The mesh's keyform grid, or null when the drawable is unkeyed.
 * @return Int The cell count, floored at 1.
 */
internal fun keyformCellCount(grid: KeyformGrid<MeshDeltaForm>?): Int = maxOf(1, grid?.cellCount ?: 1)

/**
 * Builds a mesh's per-keyform-cell vertex deltas as row-major RG texels (row = vertex id,
 * column = cell linear index, RG = Δx, Δy) for the vertex shader to fetch per active corner.
 *
 * @param KeyformGrid? grid        The mesh's keyform grid, or null for an unkeyed rest column.
 * @param Int          vertexCount The mesh's vertex count.
 * @param Int          cellCount   The grid's linear cell extent from [keyformCellCount], the columns per vertex.
 * @param Map          cells       The grid's cells by linear index, reusable when already computed.
 * @return FloatArray The texels, row-major, length `vertexCount * cellCount * 2`.
 */
internal fun buildDeltaTexels(
	grid: KeyformGrid<MeshDeltaForm>?,
	vertexCount: Int,
	cellCount: Int,
	cells: Map<Int, KeyformCell<MeshDeltaForm>> = if (grid != null) cellsByLinearIndex(grid) else emptyMap(),
): FloatArray {
	val texels = FloatArray(vertexCount * cellCount * 2)
	var writeIndex = 0

	for (vertexIndex in 0 until vertexCount) {
		for (cellIndex in 0 until cellCount) {
			val deltas = cells[cellIndex]?.form?.positionDeltas

			if (deltas != null && vertexIndex * 2 + 1 < deltas.size) {
				texels[writeIndex] = deltas[vertexIndex * 2]
				texels[writeIndex + 1] = deltas[vertexIndex * 2 + 1]
			}

			// Leave missing cells or short delta arrays at (0, 0): no offset from rest.
			writeIndex += 2
		}
	}

	return texels
}

/**
 * Uploads a mesh's delta texels: one texture row per vertex when [vertexCount] fits within the
 * device's max texture edge, otherwise packed sequentially into wider rows that wrap at the edge.
 * The deform shader indexes texels linearly by offset and texture width, so both layouts sample
 * identically.
 *
 * @param FloatArray texels      The texels, [columnCount] per vertex in vertex order.
 * @param Int        vertexCount The mesh's vertex count.
 * @param Int        columnCount The columns per vertex.
 * @return GpuTexture The uploaded delta texture.
 */
internal fun RenderDevice.createDeltaTexture(texels: FloatArray, vertexCount: Int, columnCount: Int): GpuTexture {
	val maxEdge = maxTextureSize()

	if (vertexCount <= maxEdge) {
		return createFloatTexture(columnCount, vertexCount, TextureFilter.Nearest, texels)
	}

	val texelCount = vertexCount.toLong() * columnCount
	val width = ((texelCount + maxEdge - 1) / maxEdge).toInt()
	val height = ((texelCount + width - 1) / width).toInt()

	// Pad the final row with unused texels.
	return createFloatTexture(width, height, TextureFilter.Nearest, texels.copyOf(width * height * 2))
}

/**
 * Maps a drawable's non-neutral blend-shape delta forms to texture columns appended after the
 * grid's [cellCount] columns, in (binding order, key order).
 *
 * @property Int cellCount        The grid's own column count (blend columns start here).
 * @property Int blendColumnCount Number of appended blend columns.
 */
internal class BlendColumnLayout(
	val cellCount: Int,
	val blendColumnCount: Int,
	private val columnByKey: Map<Long, Int>,
) {
	/** Columns per vertex, combining grid cells and blend-shape columns. */
	val columnCount: Int get() = cellCount + blendColumnCount

	/**
	 * The texture column of one binding's key form, or null when that key holds no form (neutral).
	 *
	 * @param Int bindingIndex Index into the drawable's blendShapes.
	 * @param Int keyIndex     Key index within that binding.
	 * @return Int? The absolute texture column, or null.
	 */
	fun columnOf(bindingIndex: Int, keyIndex: Int): Int? = columnByKey[packKey(bindingIndex, keyIndex)]

	internal companion object {
		/**
		 * Packs a (binding, key) pair into one map key.
		 *
		 * @param Int bindingIndex The binding's index.
		 * @param Int keyIndex     The key's index on that binding.
		 * @return Long The binding in the high word, the key in the low.
		 */
		internal fun packKey(bindingIndex: Int, keyIndex: Int): Long = bindingIndex.toLong() shl 32 or keyIndex.toLong()
	}
}

/**
 * Builds the blend-column layout for [drawable] over a grid of [cellCount] columns.
 *
 * @param Drawable drawable  The drawable (its blendShapes define the columns).
 * @param Int      cellCount The grid's own column count.
 * @return BlendColumnLayout The layout (zero blend columns when binding-free).
 */
internal fun blendColumnLayout(drawable: Drawable, cellCount: Int): BlendColumnLayout {
	val columnByKey = HashMap<Long, Int>()
	var nextColumn = cellCount

	for (bindingIndex in drawable.blendShapes.indices) {
		val binding = drawable.blendShapes[bindingIndex]

		for (keyIndex in binding.forms.indices) {
			if (binding.forms[keyIndex] != null) {
				columnByKey[BlendColumnLayout.packKey(bindingIndex, keyIndex)] = nextColumn
				nextColumn++
			}
		}
	}

	return BlendColumnLayout(cellCount, nextColumn - cellCount, columnByKey)
}

/**
 * Builds a mesh's delta texels including appended blend-shape columns holding each non-neutral
 * form's delta relative to the grid-at-default reference.
 *
 * @param KeyformGrid       grid         The mesh's keyform grid.
 * @param Drawable          drawable     The drawable (blend forms and reference resolution).
 * @param Function          defaultValue Default value per parameter id (the reference pose).
 * @param Int               vertexCount  The mesh's vertex count.
 * @param BlendColumnLayout layout       The column assignment from [blendColumnLayout].
 * @param Map               cells        The grid's cells by linear index, reusable when already computed.
 * @return FloatArray The texels, row-major, length `vertexCount * (cellCount + blendColumnCount) * 2`.
 */
internal fun buildDeltaTexelsWithBlend(
	grid: KeyformGrid<MeshDeltaForm>?,
	drawable: Drawable,
	defaultValue: (ParameterId) -> Float,
	vertexCount: Int,
	layout: BlendColumnLayout,
	cells: Map<Int, KeyformCell<MeshDeltaForm>> = if (grid != null) cellsByLinearIndex(grid) else emptyMap(),
): FloatArray {
	val width = layout.columnCount
	val texels = FloatArray(vertexCount * width * 2)
	val reference = meshGridDefaultDeltas(drawable, defaultValue)

	for (vertexIndex in 0 until vertexCount) {
		val rowBase = vertexIndex * width * 2

		for (cellIndex in 0 until layout.cellCount) {
			val deltas = cells[cellIndex]?.form?.positionDeltas

			if (deltas != null && vertexIndex * 2 + 1 < deltas.size) {
				texels[rowBase + cellIndex * 2] = deltas[vertexIndex * 2]
				texels[rowBase + cellIndex * 2 + 1] = deltas[vertexIndex * 2 + 1]
			}
		}

		for (bindingIndex in drawable.blendShapes.indices) {
			val binding = drawable.blendShapes[bindingIndex]

			for (keyIndex in binding.forms.indices) {
				val form = binding.forms[keyIndex] ?: continue
				val column = layout.columnOf(bindingIndex, keyIndex) ?: continue

				if (vertexIndex * 2 + 1 < form.positionDeltas.size) {
					val referenceX = reference?.getOrNull(vertexIndex * 2) ?: 0f
					val referenceY = reference?.getOrNull(vertexIndex * 2 + 1) ?: 0f
					texels[rowBase + column * 2] = form.positionDeltas[vertexIndex * 2] - referenceX
					texels[rowBase + column * 2 + 1] = form.positionDeltas[vertexIndex * 2 + 1] - referenceY
				}
			}
		}
	}

	return texels
}