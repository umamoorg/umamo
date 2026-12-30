package org.umamo.interop.cmo3.export

import org.umamo.format.cmo3.model.custom.GEditableMesh2
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CGlueSource
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.Cmo3TextureFrames
import org.umamo.interop.cmo3.editableMeshOf
import org.umamo.interop.cmo3.uuidOf
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.looseEdgesOf
import org.umamo.runtime.model.storedToArtAffineForTile

/*
 * Mesh-topology lowering for CMO3 export reconcile.  Rebuilds GEditableMesh2 identity data (point
 * mirror, vertex uids, edges) when triangulation changes and rebinds glues to the new uid tables.
 * Skinning-chain meshes draw uids and stored UVs from their chain tables; deform paths are updated
 * or released when vertex topology changes.
 *
 * One instance spans the drawables pass: expected rewrites are registered up front so glues between
 * two rewritten drawables rebind once both carry their new tables.
 */
internal class Cmo3MeshTopologyLowering(
	context: Cmo3ExportContext,
	private val index: Cmo3GraphIndex,
	private val notices: Cmo3ExportNotices,
	private val deformPaths: Cmo3DeformPathLowering,
) {
	private val editor = context.editor
	private val edited = context.edited
	private val textureFrames = context.textureFrames
	private val chainVertexIds = context.chainVertexIds
	private val chainStoredUvs = context.chainStoredUvs
	private val skinnedNameByMesh = context.skinnedNameByMesh

	/** Drawables whose topology pass this export has still to run; see [expectTopologyRewrites]. */
	private val pendingTopology = HashSet<DrawableId>()

	/** Drawables whose topology pass has run, each carrying the vertex-id table it is written with. */
	private val rewritten = HashSet<DrawableId>()

	/** Glues a topology pass left to a partner whose own pass was still pending. */
	private val deferredGlues = LinkedHashSet<Glue>()

	/**
	 * Names the drawables whose topology this export is about to rewrite, so a glue between two of them
	 * re-binds once both carry their new vertex-id tables rather than against the later one's old table.
	 *
	 * @param Collection<DrawableId> drawableIds The drawables whose topology passes follow.
	 */
	fun expectTopologyRewrites(drawableIds: Collection<DrawableId>) {
		pendingTopology.addAll(drawableIds)
	}

	/**
	 * Rebinds deferred glues and applies pending vertex-id updates for renumbered chain meshes.
	 */
	fun settleTopologyRewrites() {
		pendingTopology.clear()
		val renumbered = HashSet<DrawableId>()

		for (drawableId in chainVertexIds.renumbered) {
			val table = chainVertexIds.tableOf(drawableId)
			val source = index.drawableByIdStr[drawableId.raw]
			val editableMesh = source?.let(::editableMeshOf)

			if (drawableId in rewritten || table == null || editableMesh == null) {
				continue
			}

			writeVertexIds(source, editableMesh, table.uids, table.nextUid)
			renumbered.add(drawableId)
		}

		val waiting = LinkedHashSet(deferredGlues)
		edited.glues.filterTo(waiting) { glue -> glue.meshA in renumbered || glue.meshB in renumbered }
		deferredGlues.clear()

		for (glue in waiting) {
			lowerGluePairsFor(glue)
		}
	}

	/**
	 * Writes an editable mesh's vertex ids and updates any deform paths referencing them.
	 *
	 * @param CArtMeshSource source       Drawable graph source.
	 * @param GEditableMesh2 editableMesh Editable mesh.
	 * @param IntArray       uids         Vertex uid table.
	 * @param Int            nextUid      Next uid counter value.
	 */
	private fun writeVertexIds(source: CArtMeshSource, editableMesh: GEditableMesh2, uids: IntArray, nextUid: Int) {
		// CMO3: GEditableMesh2 fields pointUid and nextPointUid.
		(editableMesh.pointUid as? IntArray)?.let { storedUids -> deformPaths.renumber(source, storedUids, uids) }
		editableMesh.pointUid = uids.copyOf()
		editor.ensureChildSlot(editableMesh, "GEditableMesh2", "pointUid", "meshGuid")
		editableMesh.nextPointUid = nextUid
		editor.ensurePresentAttr(editableMesh, "GEditableMesh2", "nextPointUid")
	}

	/**
	 * Rewrites a drawable's topology arrays and GEditableMesh2 surface, then rebinds touching glues
	 * (deferring any glue whose partner's topology pass is still pending).
	 *
	 * @param CArtMeshSource source         Drawable graph source.
	 * @param Drawable       editedDrawable Edited drawable.
	 * @return Boolean True on success.
	 */
	fun lowerMeshTopology(source: CArtMeshSource, editedDrawable: Drawable): Boolean {
		val subject = editedDrawable.id.raw
		pendingTopology.remove(editedDrawable.id)
		rewritten.add(editedDrawable.id)
		val mesh = editedDrawable.mesh

		if (mesh == null) {
			notices.unsupported(ExportEntityCategory.Drawable, subject, ExportNoticeReason.DrawableHasNoMesh)

			return false
		}

		if (!deformPaths.stillFit(source, mesh)) {
			deformPaths.release(source, skinnedNameByMesh[editedDrawable.id] ?: editedDrawable.name)
		}

		// CMO3: CArtMeshSource fields indices / positions / uvs (canvas-frame positions; keyform forms use localPositions).
		source.indices = mesh.indices.copyOf()
		editor.ensureChildSlot(source, "CArtMeshSource", "indices", "keyforms")
		source.positions = mesh.positions.copyOf()
		editor.ensureChildSlot(source, "CArtMeshSource", "positions", "uvs")
		source.uvs = storedUvsFor(source, mesh.uvs, editedDrawable)
		editor.ensureChildSlot(source, "CArtMeshSource", "uvs", "texture")

		val editableMesh = editableMeshOf(source)

		if (editableMesh != null) {
			val vertexCount = mesh.vertexCount
			// A chain's mesh is numbered from its chain's table, and any other on its own.
			val chainTable = chainVertexIds.tableOf(editedDrawable.id)?.takeIf { table -> table.uids.size == vertexCount }
			// CMO3: GEditableMesh2 - point mirrors the positions as its own array; pointUid gets a
			// freshly minted 0..n-1 table (glues re-bind below, so re-minting is safe); edge is the
			// triangles' unique undirected sides and then the loose edges; the Delaunay flag drops (the
			// triangulation is authored by the indices now).
			editableMesh.point = mesh.positions.copyOf()
			editor.ensureChildSlot(editableMesh, "GEditableMesh2", "point", "pointPriority")
			writeVertexIds(source, editableMesh, chainTable?.uids ?: IntArray(vertexCount) { vertexOrdinal -> vertexOrdinal }, chainTable?.nextUid ?: vertexCount)
			editableMesh.useDelaunayTriangulation = false
			editor.ensurePresentAttr(editableMesh, "GEditableMesh2", "useDelaunayTriangulation")

			if (vertexCount <= Short.MAX_VALUE.toInt()) {
				editableMesh.edge = editableEdges(mesh)
				editor.ensureChildSlot(editableMesh, "GEditableMesh2", "edge", "edgePriority")
			} else {
				notices.unsupported(
					ExportEntityCategory.Drawable,
					subject,
					ExportNoticeReason.VertexCountExceedsEdgeTable(vertexCount, Short.MAX_VALUE.toInt()),
				)
			}

			// Priority arrays resize to the new counts, keeping whichever array type was stored.
			editableMesh.pointPriority = resizedPriorityArray(editableMesh.pointPriority, vertexCount, freshDefault = 10)
			editor.ensureChildSlot(editableMesh, "GEditableMesh2", "pointPriority", "edge")
			(editableMesh.edge as? ShortArray)?.let { edges ->
				editableMesh.edgePriority = resizedPriorityArray(editableMesh.edgePriority, edges.size / 2, freshDefault = 30)
				editor.ensureChildSlot(editableMesh, "GEditableMesh2", "edgePriority", "pointUid")
			}
		}

		for (glue in edited.glues) {
			if (glue.meshA != editedDrawable.id && glue.meshB != editedDrawable.id) {
				continue
			}

			// A partner with no uid table yet is a fresh shell rewritten later in this pass.
			if (uidTableOf(glue.meshA) == null || uidTableOf(glue.meshB) == null) {
				continue
			}

			// Defer until the partner's pass writes its new uid table.
			if (glue.meshA in pendingTopology || glue.meshB in pendingTopology) {
				deferredGlues.add(glue)

				continue
			}

			deferredGlues.remove(glue)
			lowerGluePairsFor(glue)
		}

		return true
	}

	/**
	 * Rewrites a glue's vertex binding (weights + bindVertexUids) from the edited model's
	 * index-based pairs against both meshes' CURRENT uid tables.
	 *
	 * @param Glue editedGlue The edited glue.
	 * @return Boolean True on success.
	 */
	fun lowerGluePairsFor(editedGlue: Glue): Boolean {
		val subject = "${editedGlue.meshA.raw}+${editedGlue.meshB.raw}"
		val editedByPair = edited.glues.filter { it.meshA == editedGlue.meshA && it.meshB == editedGlue.meshB }
		val ordinal = editedByPair.indexOfFirst { it === editedGlue }.coerceAtLeast(0)
		val glueSource =
			index.glueSources.filter { candidate ->
				index.drawableIdStrByUuid[uuidOf(candidate.targetArtMeshA_guid)] == editedGlue.meshA.raw &&
					index.drawableIdStrByUuid[uuidOf(candidate.targetArtMeshB_guid)] == editedGlue.meshB.raw
			}.getOrNull(ordinal)

		if (glueSource == null) {
			notices.unsupported(ExportEntityCategory.Glue, subject, ExportNoticeReason.NoMatchingSourceToReconcile)

			return false
		}

		val uidTableA = uidTableOf(editedGlue.meshA)
		val uidTableB = uidTableOf(editedGlue.meshB)

		if (uidTableA == null || uidTableB == null) {
			notices.unsupported(ExportEntityCategory.Glue, subject, ExportNoticeReason.GluedMeshHasNoUidTable)

			return false
		}

		val pairCount = editedGlue.pairs.size
		val weights = FloatArray(pairCount * 2)
		val uids = LongArray(pairCount * 2)

		for (pairIndex in 0 until pairCount) {
			val pair = editedGlue.pairs[pairIndex]
			val uidA = uidTableA.getOrNull(pair.indexA)
			val uidB = uidTableB.getOrNull(pair.indexB)

			if (uidA == null || uidB == null) {
				notices.unsupported(ExportEntityCategory.Glue, subject, ExportNoticeReason.GluePairIndexesPastUidTable)

				return false
			}

			// CMO3: CGlueSource fields weights / bindVertexUids - [A, B]-interleaved per pair.
			weights[pairIndex * 2] = pair.weightA
			weights[pairIndex * 2 + 1] = pair.weightB
			uids[pairIndex * 2] = uidA.toLong()
			uids[pairIndex * 2 + 1] = uidB.toLong()
		}

		glueSource.weights = weights
		editor.ensureChildSlot(glueSource, "CGlueSource", "weights", "keyforms")
		glueSource.bindVertexUids = uids
		editor.ensureChildSlot(glueSource, "CGlueSource", "bindVertexUids", "tabPosOnCanvas")

		return true
	}

	/**
	 * The point uid table of a drawable's editable mesh.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @return IntArray? The table, or null when the drawable has no source or no table.
	 */
	private fun uidTableOf(drawableId: DrawableId): IntArray? =
		index.drawableByIdStr[drawableId.raw]?.let { source -> editableMeshOf(source)?.pointUid as? IntArray }

	/**
	 * A mesh's edges as the editable mesh lists them: each side of a triangle once, then the loose edges.
	 *
	 * CMO3: GEditableMesh2 field edge.
	 *
	 * @param DrawableMesh mesh The mesh.
	 * @return ShortArray Two vertex indices per edge, the lower first.
	 */
	private fun editableEdges(mesh: DrawableMesh): ShortArray {
		val indices = mesh.indices
		val sides = IntArray(indices.size * 2) { end -> (end / 2).let { corner -> if (end % 2 == 0) indices[corner] else indices[corner / 3 * 3 + (corner + 1) % 3] } }
		// Passing empty triangles keeps every distinct edge.
		val edges = looseEdgesOf(sides + mesh.looseEdges, IntArray(0), mesh.vertexCount)

		return ShortArray(edges.size) { end -> edges[end].toShort() }
	}

	/**
	 * A priority array of [count] entries matching [existing]'s stored type, or a fresh byte
	 * array filled with [freshDefault] when none was stored.
	 *
	 * CMO3: GEditableMesh2 fields pointPriority / edgePriority - byte arrays on every corpus
	 * mesh, never null (the editor NPEs on a null); points carry 10, drawn edges 30, loose ones included.
	 *
	 * @param Any? existing     The stored priority array, or null.
	 * @param Int  count        The entry count the new array needs.
	 * @param Byte freshDefault The priority a fresh byte array is filled with.
	 * @return Any? The new array.
	 */
	private fun resizedPriorityArray(existing: Any?, count: Int, freshDefault: Byte): Any =
		when (existing) {
			is IntArray -> IntArray(count)
			is ShortArray -> ShortArray(count)
			is FloatArray -> FloatArray(count)
			is ByteArray -> ByteArray(count) { freshDefault }
			else -> ByteArray(count) { freshDefault }
		}

	/**
	 * The UVs as CMO3 stores them, in the frame the drawable stores ([Cmo3TextureFrames.storedUvsOf]), off
	 * its tile's page through the edited placement when the tile has one.
	 *
	 * A mesh of a skinning chain keeps the pair its chain stores for a coordinate, where that pair still reads back
	 * as the coordinate from this mesh's own frame and placement, so it stores what its chain's other meshes do.
	 *
	 * @param CArtMeshSource source         The drawable's graph source.
	 * @param FloatArray     uvs            The model-frame UVs.
	 * @param Drawable       editedDrawable The edited drawable, whose tile the UVs address.
	 * @return FloatArray The stored-frame UVs.
	 */
	private fun storedUvsFor(source: CArtMeshSource, uvs: FloatArray, editedDrawable: Drawable): FloatArray {
		val storedToArt = editedDrawable.atlasTileId?.let { tileId -> edited.atlas.storedToArtAffineForTile(tileId) }
		val heldByChain = chainStoredUvs.heldFor(editedDrawable.id, uvs)

		return textureFrames.storedUvsOf(source, uvs, storedToArt, heldByChain, heldByChain?.let { held -> textureFrames.modelUvsOf(source, held, storedToArt) })
	}
}