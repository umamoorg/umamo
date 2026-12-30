package org.umamo.interop.cmo3.export

import org.umamo.format.cmo3.model.type.CAffine
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.PuppetModel
import kotlin.math.roundToLong

/**
 * Co-locates canvas meshes of baked atlas twins before fresh-graph synthesis.
 *
 * A `.moc3` bake can pack mirrored duplicates into a single atlas slot sampled at different canvas
 * placements.  Because a CMO3 `CModelImage` holds only one canvas placement, co-locating twins onto a
 * shared representative prevents Cubism's source-image mode from dropping the extra placements.
 */
internal object Cmo3TwinColocation {
	/** The co-located inputs for the fresh-graph pipeline. */
	internal class Result(
		val puppet: PuppetModel,
		/** The drawables whose canvas mesh was replaced by their slot representative's, for tests and reports. */
		val colocatedDrawableIds: List<String>,
	)

	/** One atlas slot shared by several drawables: page + the mesh's uv and index arrays. */
	private class SlotKey(
		val pageIndex: Int,
		private val uvs: FloatArray,
		private val indices: IntArray,
	) {
		override fun equals(other: Any?): Boolean =
			other is SlotKey &&
				pageIndex == other.pageIndex &&
				uvs.contentEquals(other.uvs) &&
				indices.contentEquals(other.indices)

		override fun hashCode(): Int {
			var result = pageIndex
			result = 31 * result + uvs.contentHashCode()
			result = 31 * result + indices.contentHashCode()

			return result
		}
	}

	/** The drawables sampling a slot from one canvas placement, with the fit that placement has. */
	private class Placement(val fit: CAffine) {
		val drawables = ArrayList<Drawable>()
	}

	/**
	 * Replaces each secondary placement's canvas mesh with the slot representative's canvas mesh.
	 *
	 * Prefers the first orientation-preserving placement in drawable order so the shared material stays
	 * upright; falls back to the first placement if all are mirrored.  Keyform bases, UVs, and indices
	 * remain unchanged.
	 *
	 * @param PuppetModel puppet                Model to convert; `mesh.positions` is the canvas editable mesh.
	 * @param List        pages                 Atlas pages in model3 texture order (only dimensions are read).
	 * @param Map         pageIndexByDrawableId Atlas page index per drawable id.
	 * @return Result The co-located puppet and the ids of drawables whose canvas mesh moved.
	 */
	fun colocate(
		puppet: PuppetModel,
		pages: List<Cmo3PageImage>,
		pageIndexByDrawableId: Map<String, Int>,
	): Result {
		// Group drawables by slot, then by quantized placement within the slot.
		val placementsBySlot = LinkedHashMap<SlotKey, LinkedHashMap<List<Long>, Placement>>()

		for (drawable in puppet.drawables) {
			val pageIndex = pageIndexByDrawableId[drawable.id.raw] ?: continue
			val page = pages.getOrNull(pageIndex) ?: continue
			val mesh = drawable.mesh ?: continue
			patchRectOf(mesh.uvs, page.width, page.height) ?: continue
			val fit = fitAtlasPageToCanvasTransform(mesh.uvs, mesh.positions, page.width, page.height)
			val placementKey =
				listOf(
					(fit.m00.toDouble() * 1024).roundToLong(),
					(fit.m01.toDouble() * 1024).roundToLong(),
					(fit.m10.toDouble() * 1024).roundToLong(),
					(fit.m11.toDouble() * 1024).roundToLong(),
					fit.m02.toDouble().roundToLong(),
					fit.m12.toDouble().roundToLong(),
				)
			placementsBySlot
				.getOrPut(SlotKey(pageIndex, mesh.uvs, mesh.indices)) { LinkedHashMap() }
				.getOrPut(placementKey) { Placement(fit) }
				.drawables
				.add(drawable)
		}

		// Every drawable of a non-representative placement takes the representative's canvas mesh.
		val canvasByDrawableId = HashMap<String, FloatArray>()
		val colocatedIds = ArrayList<String>()

		for (placements in placementsBySlot.values) {
			if (placements.size < 2) {
				continue
			}

			val representative =
				placements.values.firstOrNull { placement -> placement.fit.m00 * placement.fit.m11 - placement.fit.m01 * placement.fit.m10 > 0f }
					?: placements.values.first()
			val representativeCanvas = checkNotNull(representative.drawables.first().mesh) { "a grouped drawable has a mesh" }.positions

			for (placement in placements.values) {
				if (placement === representative) {
					continue
				}

				for (drawable in placement.drawables) {
					canvasByDrawableId[drawable.id.raw] = representativeCanvas
					colocatedIds.add(drawable.id.raw)
				}
			}
		}

		if (canvasByDrawableId.isEmpty()) {
			return Result(puppet, emptyList())
		}

		val colocatedDrawables =
			puppet.drawables.map { drawable ->
				val canvas = canvasByDrawableId[drawable.id.raw] ?: return@map drawable
				val mesh = drawable.mesh ?: return@map drawable

				drawable.copy(mesh = mesh.withPositions(canvas, mesh.localPositions, mesh.defaultPositions))
			}

		return Result(puppet.copy(drawables = colocatedDrawables), colocatedIds)
	}
}