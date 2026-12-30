package org.umamo.interop.cmo3.export

import org.umamo.interop.DrawableField
import org.umamo.interop.cmo3.editableMeshOf
import org.umamo.interop.drawableFields
import org.umamo.interop.skinning.LiftedChain
import org.umamo.interop.skinning.LoweredChain
import org.umamo.interop.skinning.LoweredSkins
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/*
 * The vertex ids a skinning chain's meshes are written with.  A file says nowhere that a mesh was cut: the hidden
 * mesh and its segments are found again by the vertex ids they share (CMO3 §3 Skinning Chains; GEditableMesh2 fields
 * pointUid and nextPointUid).  So the meshes of one chain are numbered from one table, where every other mesh is
 * numbered on its own.
 */

/**
 * One mesh's vertex ids.
 *
 * @property IntArray uids    The id of each of the mesh's vertices.
 * @property Int      nextUid The id counter the mesh carries, which every mesh of its chain carries too.
 */
internal class Cmo3VertexIdTable(val uids: IntArray, val nextUid: Int)

/**
 * The vertex ids of every chain mesh an export writes.
 *
 * A chain whose mesh the session left as the file has it keeps the ids the file gives its vertices, so a segment
 * written anew joins the segments that are left alone.  Any other chain is numbered by its skinned mesh's own
 * vertices, and then every mesh of it has to carry the new numbers, the ones nothing else changed included.
 *
 * @property Map<DrawableId, Cmo3VertexIdTable> tableByDrawable The table of each chain mesh, by its drawable.
 * @property Set<DrawableId>                    renumbered      The meshes whose stored vertex ids differ from the written
 *                                                              ones: every mesh of a renumbered chain, plus any segment whose vertices changed (a weight edit can swap vertices
 *                                                              one for one without changing count or triangles).
 */
internal class Cmo3ChainVertexIds(private val tableByDrawable: Map<DrawableId, Cmo3VertexIdTable>, val renumbered: Set<DrawableId>) {
	/**
	 * The vertex ids a drawable's mesh is written with.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @return Cmo3VertexIdTable? The table, or null for a mesh of no chain, which is numbered on its own.
	 */
	fun tableOf(drawableId: DrawableId): Cmo3VertexIdTable? = tableByDrawable[drawableId]

	companion object {
		/** The ids of an export that writes no chain. */
		val None = Cmo3ChainVertexIds(emptyMap(), emptySet())

		/**
		 * Works out every lowered chain's vertex ids, reading the file's own from the graph before a pass writes to it.
		 *
		 * @param Cmo3GraphIndex    index        The graph as read.
		 * @param PuppetModel       session      The session's model, its skins not yet lowered.
		 * @param PuppetModel?      lifted       The file's puppet with its chains merged, or null when it was not read that way.
		 * @param List<LiftedChain> liftedChains The record of each chain the file's import merged.
		 * @param LoweredSkins      lowered      The session's skins as they are written.
		 * @return Cmo3ChainVertexIds The tables.
		 */
		fun of(index: Cmo3GraphIndex, session: PuppetModel, lifted: PuppetModel?, liftedChains: List<LiftedChain>, lowered: LoweredSkins): Cmo3ChainVertexIds {
			if (lowered.chains.isEmpty()) {
				return None
			}

			val sessionById = session.drawables.associateBy { drawable -> drawable.id }
			val liftedById = lifted?.drawables?.associateBy { drawable -> drawable.id }.orEmpty()
			val tables = HashMap<DrawableId, Cmo3VertexIdTable>()
			val renumbered = HashSet<DrawableId>()

			for (chain in lowered.chains) {
				val record = liftedChains.firstOrNull { candidate -> candidate.drawableId == chain.drawableId }
				val before = liftedById[chain.drawableId]
				val after = sessionById[chain.drawableId]
				// The ids name the file's vertices, so they hold only while the mesh has the vertices and triangles
				// the file gave it: nothing says which vertex of a changed mesh was which.
				val keepsItsVertices = before != null && after != null && DrawableField.MESH_TOPOLOGY !in drawableFields(before, after)
				val stored = if (record != null && keepsItsVertices) storedTableOf(index, record, chain.vertexCount) else null
				val merged = stored ?: Cmo3VertexIdTable(IntArray(chain.vertexCount) { vertexIndex -> vertexIndex }, chain.vertexCount)

				if (stored == null) {
					renumbered.addAll(meshesOf(chain))
				}

				chain.segmentIds.forEachIndexed { segmentIndex, segmentId ->
					val vertices = chain.segmentVertices[segmentIndex]
					val table = Cmo3VertexIdTable(IntArray(vertices.size) { place -> merged.uids[vertices[place]] }, merged.nextUid)
					// CMO3: GEditableMesh2 field pointUid.
					val storedUids = index.drawableByIdStr[segmentId.raw]?.let(::editableMeshOf)?.pointUid as? IntArray

					tables[segmentId] = table

					if (storedUids != null && !storedUids.contentEquals(table.uids)) {
						renumbered.add(segmentId)
					}
				}

				chain.originalId?.let { originalId -> tables[originalId] = merged }
			}

			return Cmo3ChainVertexIds(tables, renumbered)
		}

		/**
		 * A lowered chain's meshes: its segments and its hidden mesh.
		 *
		 * @param LoweredChain chain The chain.
		 * @return List<DrawableId> The meshes' drawables.
		 */
		private fun meshesOf(chain: LoweredChain): List<DrawableId> = chain.segmentIds + listOfNotNull(chain.originalId)

		/**
		 * The id the file gives each vertex of a chain's merged mesh, gathered from its segments.
		 *
		 * @param Cmo3GraphIndex index       The graph as read.
		 * @param LiftedChain    record      The chain as the file's import merged it.
		 * @param Int            vertexCount The merged mesh's vertex count.
		 * @return Cmo3VertexIdTable? The table, or null when a segment's own table is missing or does not fit.
		 */
		private fun storedTableOf(index: Cmo3GraphIndex, record: LiftedChain, vertexCount: Int): Cmo3VertexIdTable? {
			val uids = IntArray(vertexCount) { -1 }
			var nextUid: Int? = null

			for ((segmentIndex, segmentId) in record.segmentIds.withIndex()) {
				// CMO3: CArtMeshSource _extensions -> CEditableMeshExtension field editableMesh -> GEditableMesh2 fields
				// pointUid and nextPointUid.
				val editableMesh = index.drawableByIdStr[segmentId.raw]?.let(::editableMeshOf) ?: return null
				val segmentUids = editableMesh.pointUid as? IntArray ?: return null
				val vertices = record.segmentVertices[segmentIndex]

				if (segmentUids.size != vertices.size || vertices.any { vertexIndex -> vertexIndex !in uids.indices }) {
					return null
				}

				vertices.forEachIndexed { place, vertexIndex -> uids[vertexIndex] = segmentUids[place] }
				nextUid = editableMesh.nextPointUid
			}

			return if (nextUid == null || uids.any { uid -> uid < 0 }) null else Cmo3VertexIdTable(uids, nextUid)
		}
	}
}