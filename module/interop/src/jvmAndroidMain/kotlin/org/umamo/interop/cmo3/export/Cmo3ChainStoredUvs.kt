package org.umamo.interop.cmo3.export

import org.umamo.interop.skinning.LoweredSkins
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/*
 * The stored texture coordinates a skinning chain's meshes already hold.  A file holds a vertex two meshes of a chain
 * share once in each, and the copies are known for one vertex by holding the same coordinates, bit for bit (CMO3 §3
 * Skinning Chains).  A mesh written anew has its coordinates brought into the frame its file stores them in, which
 * lands within a few ULPs of what a mesh beside it holds for the same vertex.  So a chain's mesh is written with the
 * stored pair its chain holds, wherever it holds one.
 */

/**
 * What each chain's meshes store for a model texture coordinate, as the graph held them before any pass wrote to it.
 *
 * @property Map<DrawableId, Map<Long, Long>> storedByMesh Per mesh of a chain: its chain's stored pair under each
 *                                                         model pair, both packed by [packed].
 */
internal class Cmo3ChainStoredUvs(private val storedByMesh: Map<DrawableId, Map<Long, Long>>) {
	/**
	 * The stored coordinates a drawable's chain holds for a mesh's model coordinates.
	 *
	 * @param DrawableId drawableId The drawable being written.
	 * @param FloatArray modelUvs   Its model coordinates, interleaved (u, v).
	 * @return FloatArray? One stored pair per model pair, NaN where the chain holds none, or null for a mesh of no
	 *                     chain the graph holds anything of.
	 */
	fun heldFor(drawableId: DrawableId, modelUvs: FloatArray): FloatArray? {
		val storedByModel = storedByMesh[drawableId] ?: return null
		val held = FloatArray(modelUvs.size) { Float.NaN }
		var componentIndex = 0

		while (componentIndex + 1 < modelUvs.size) {
			val stored = storedByModel[packed(modelUvs[componentIndex], modelUvs[componentIndex + 1])]

			if (stored != null) {
				held[componentIndex] = Float.fromBits((stored ushr 32).toInt())
				held[componentIndex + 1] = Float.fromBits(stored.toInt())
			}

			componentIndex += 2
		}

		return held
	}

	companion object {
		/** The coordinates of an export that writes no chain. */
		val None = Cmo3ChainStoredUvs(emptyMap())

		/**
		 * Reads what every lowered chain's meshes store, from the graph before a pass writes to it.
		 *
		 * @param Cmo3GraphIndex index    The graph as read.
		 * @param PuppetModel    baseline The graph's puppet as imported, whose model coordinates the stored ones give.
		 * @param LoweredSkins   lowered  The session's skins as they are written.
		 * @return Cmo3ChainStoredUvs The coordinates.
		 */
		fun of(index: Cmo3GraphIndex, baseline: PuppetModel, lowered: LoweredSkins): Cmo3ChainStoredUvs {
			if (lowered.chains.isEmpty()) {
				return None
			}

			val baselineById = baseline.drawables.associateBy { drawable -> drawable.id }
			val storedByMesh = HashMap<DrawableId, Map<Long, Long>>()

			for (chain in lowered.chains) {
				val meshIds = chain.segmentIds + listOfNotNull(chain.originalId)
				val storedByModel = HashMap<Long, Long>()

				for (meshId in meshIds) {
					// CMO3: CArtMeshSource field uvs, in the frame the mesh stores.
					val storedUvs = index.drawableByIdStr[meshId.raw]?.uvs as? FloatArray ?: continue
					val modelUvs = baselineById[meshId]?.mesh?.uvs ?: continue

					if (storedUvs.size != modelUvs.size) {
						continue
					}

					var componentIndex = 0

					while (componentIndex + 1 < modelUvs.size) {
						// The first mesh to hold a coordinate gives its pair, as the lift takes a vertex from its first copy.
						storedByModel.getOrPut(packed(modelUvs[componentIndex], modelUvs[componentIndex + 1])) { packed(storedUvs[componentIndex], storedUvs[componentIndex + 1]) }
						componentIndex += 2
					}
				}

				if (storedByModel.isNotEmpty()) {
					meshIds.forEach { meshId -> storedByMesh[meshId] = storedByModel }
				}
			}

			return Cmo3ChainStoredUvs(storedByMesh)
		}

		/**
		 * A coordinate pair as one number, bit for bit.
		 *
		 * @param Float u The first coordinate.
		 * @param Float v The second.
		 * @return Long The pair.
		 */
		private fun packed(u: Float, v: Float): Long = (u.toRawBits().toLong() shl 32) or (v.toRawBits().toLong() and 0xFFFFFFFFL)
	}
}