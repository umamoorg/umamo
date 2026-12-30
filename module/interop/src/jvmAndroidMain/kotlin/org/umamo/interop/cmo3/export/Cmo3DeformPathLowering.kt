package org.umamo.interop.cmo3.export

import org.umamo.format.cmo3.model.drawable.MeshPointRef
import org.umamo.format.cmo3.model.gen.CArtMeshForm
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CControllerExtension
import org.umamo.format.cmo3.model.gen.CTopologyObserverExtension
import org.umamo.format.cmo3.model.gen.TargetPoint
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.elementsOf
import org.umamo.interop.cmo3.mutableGraphListOf
import org.umamo.interop.cmo3.uuidOf
import org.umamo.runtime.model.DrawableMesh

/**
 * Keeps CMO3 deform paths synchronized with exported meshes (CMO3 §3 Deform Paths).
 *
 * Deform paths are editor-only handles that reference mesh vertices by index and uid, so they remain
 * valid only while the underlying vertex numbering is unchanged.
 */
internal class Cmo3DeformPathLowering(
	context: Cmo3ExportContext,
	private val index: Cmo3GraphIndex,
	private val notices: Cmo3ExportNotices,
) {
	private val editor = context.editor

	/** Names of drawables released from deform paths, collected for a single notice. */
	private val releasedNames = LinkedHashSet<String>()

	/** True if any path was modified and the shared pool may need pruning. */
	private var changedAnything = false

	/** Drawable sources and any detached mesh copies still referenced by deform paths. */
	private val sources: Set<CArtMeshSource> by lazy {
		val found = LinkedHashSet(index.drawableSources)
		val waiting = ArrayDeque(index.drawableSources)

		while (waiting.isNotEmpty()) {
			// CMO3: MeshPointRef field _artMeshSource.
			val named = pathsOf(waiting.removeFirst()).flatMap(::pointsOf).mapNotNull { point -> point._artMeshSource as? CArtMeshSource }
			named.filterTo(waiting) { source -> found.add(source) }
		}

		found
	}

	/** All deform paths across [sources]. */
	private val paths: List<CControllerExtension> get() = sources.flatMap(::pathsOf)

	/**
	 * Returns whether deform paths targeting [source] remain valid after writing [mesh].
	 *
	 * Paths stay valid when every stored face is still present and vertex count has not decreased,
	 * preserving existing vertex indices.
	 *
	 * @param CArtMeshSource source Drawable graph source prior to writing.
	 * @param DrawableMesh   mesh   Mesh to be written.
	 * @return Boolean True if existing deform paths remain valid.
	 */
	fun stillFit(source: CArtMeshSource, mesh: DrawableMesh): Boolean {
		// CMO3: CArtMeshSource fields indices / positions.
		val storedFaces = facesOf(source.indices as? IntArray ?: return false)
		val storedVertexCount = ((source.positions as? FloatArray)?.size ?: return false) / 2

		return storedFaces.isNotEmpty() && storedVertexCount <= mesh.vertexCount && facesOf(mesh.indices).containsAll(storedFaces)
	}

	/**
	 * Removes [source] from all deform paths, dropping any path left with no targets.
	 *
	 * @param CArtMeshSource source Drawable graph source to detach.
	 * @param String         name   Drawable display name for the notice.
	 */
	fun release(source: CArtMeshSource, name: String) {
		var released = mutableGraphListOf(source._extensions)?.removeAll { extension -> extension is CControllerExtension } == true
		val uuid = uuidOf(source.guid)

		for (holder in sources) {
			for (path in pathsOf(holder)) {
				// CMO3: CControllerExtension fields targetPoints / subArtMeshGuids.
				if (mutableGraphListOf(path.targetPoints)?.removeAll { target -> pointOf(target)?.let { point -> uuidOf(point.artMeshGuid) } == uuid } != true) {
					continue
				}

				mutableGraphListOf(path.subArtMeshGuids)?.removeAll { guid -> uuidOf(guid) == uuid }
				released = true

				// The editor rejects empty deform paths, which can occur when a copied mesh references only the original's vertices.
				if (pointsOf(path).isEmpty()) {
					mutableGraphListOf(holder._extensions)?.removeAll { extension -> extension === path }
				}
			}
		}

		if (released) {
			releasedNames.add(name)
			changedAnything = true
		}
	}

	/**
	 * Updates point uids on all deform path entries targeting [source].
	 *
	 * @param CArtMeshSource source     Drawable graph source.
	 * @param IntArray       storedUids Previous vertex uids.
	 * @param IntArray       uids       New vertex uids.
	 */
	fun renumber(source: CArtMeshSource, storedUids: IntArray, uids: IntArray) {
		val uuid = uuidOf(source.guid)

		for (point in paths.flatMap(::pointsOf)) {
			// CMO3: MeshPointRef fields pointUid / _index.  Unused entries store -1.
			if (uuidOf(point.artMeshGuid) == uuid && storedUids.getOrNull(point._index)?.toLong() == point.pointUid) {
				point.pointUid = uids.getOrNull(point._index)?.toLong() ?: point.pointUid
			}
		}
	}

	/**
	 * Prunes stale topology observers, syncs path point arrays with written forms, and emits any drop notice.
	 *
	 * Call after the final mesh form is written.
	 *
	 * @return Boolean True if any path changed and the shared pool needs pruning.
	 */
	fun settle(): Boolean {
		val listed = index.drawableSources.flatMap(::pathsOf)

		for (watching in index.drawableSources.flatMap { source -> elementsOf(source._extensions).filterIsInstance<CTopologyObserverExtension>() }) {
			// CMO3: CTopologyObserverExtension field observers; empty list when no paths observe the mesh.
			if (mutableGraphListOf(watching.observers)?.removeAll { path -> listed.none { candidate -> candidate === path } } == true) {
				changedAnything = true
			}
		}

		for (point in paths.flatMap(::pointsOf)) {
			// CMO3: MeshPointRef field positions shares the array instance of keyForm's CArtMeshForm.positions.
			val written = (point.keyForm as? CArtMeshForm)?.positions as? FloatArray ?: continue

			if (point.positions !== written) {
				point.positions = written
				editor.shareArray(written)
				changedAnything = true
			}
		}

		if (releasedNames.isNotEmpty()) {
			notices.unsupported(ExportEntityCategory.Drawable, null, ExportNoticeReason.DeformPathsDropped(releasedNames.toList()))
		}

		return changedAnything
	}

	/**
	 * Returns all deform path extensions on [source].
	 *
	 * CMO3: ACParameterControllableSource field _extensions -> CControllerExtension.
	 *
	 * @param CArtMeshSource source Drawable graph source.
	 * @return List<CControllerExtension> The deform paths.
	 */
	private fun pathsOf(source: CArtMeshSource): List<CControllerExtension> = elementsOf(source._extensions).filterIsInstance<CControllerExtension>()

	/**
	 * Returns the vertex references moved by [path].
	 *
	 * @param CControllerExtension path Deform path extension.
	 * @return List<MeshPointRef> The referenced vertices.
	 */
	private fun pointsOf(path: CControllerExtension): List<MeshPointRef> = elementsOf(path.targetPoints).mapNotNull(::pointOf)

	/**
	 * Extracts the vertex reference from a path target entry.
	 *
	 * CMO3: TargetPoint field _point.
	 *
	 * @param Any? target Path target entry.
	 * @return MeshPointRef? The vertex reference, or null if absent.
	 */
	private fun pointOf(target: Any?): MeshPointRef? = (target as? TargetPoint)?._point as? MeshPointRef

	/**
	 * Returns the mesh's faces as unordered vertex index sets.
	 *
	 * @param IntArray indices Triangle index list (three indices per face).
	 * @return Set<Set<Int>> The unordered faces.
	 */
	private fun facesOf(indices: IntArray): Set<Set<Int>> = indices.toList().chunked(3).mapTo(HashSet()) { corners -> corners.toSet() }
}