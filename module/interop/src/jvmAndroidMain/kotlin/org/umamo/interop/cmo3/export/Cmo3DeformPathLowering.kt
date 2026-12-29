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
 * Keeps a file's deform paths in step with the meshes an export writes (CMO3 §3 Deform Paths).
 *
 * A path is the official editor's own handle for reshaping a mesh, and nothing in the puppet model.  It names the
 * vertices of its mesh, and of any other mesh it moves, by number, so it holds only while those are the same vertices.
 */
internal class Cmo3DeformPathLowering(
	context: Cmo3ExportContext,
	private val index: Cmo3GraphIndex,
	private val notices: Cmo3ExportNotices,
) {
	private val editor = context.editor

	/** The drawables a path no longer moves, for the one notice. */
	private val releasedNames = LinkedHashSet<String>()

	/** Whether a path was changed, which can leave the graph holding objects nothing names any more. */
	private var changedAnything = false

	/**
	 * The meshes that can have a path: the file's drawables, and the copies of a drawable that only a path still names.  An
	 * editor-written file can hold such copies, each with paths of its own.
	 */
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

	/** Every deform path of the file. */
	private val paths: List<CControllerExtension> get() = sources.flatMap(::pathsOf)

	/**
	 * Whether the paths over a mesh still fit it once it is written: it has every face the file gives it, and no fewer
	 * vertices, so those are numbered as they were.  Nothing else says which vertex of a changed mesh was which.
	 *
	 * @param CArtMeshSource source The drawable's graph source, not yet written to.
	 * @param DrawableMesh   mesh   The mesh to write.
	 * @return Boolean True when they fit.
	 */
	fun stillFit(source: CArtMeshSource, mesh: DrawableMesh): Boolean {
		// CMO3: CArtMeshSource fields indices / positions.
		val storedFaces = facesOf(source.indices as? IntArray ?: return false)
		val storedVertexCount = ((source.positions as? FloatArray)?.size ?: return false) / 2

		return storedFaces.isNotEmpty() && storedVertexCount <= mesh.vertexCount && facesOf(mesh.indices).containsAll(storedFaces)
	}

	/**
	 * Takes a mesh out of every path: its own are removed, and any other mesh's keeps what else it moves, if anything.
	 *
	 * @param CArtMeshSource source The drawable's graph source.
	 * @param String         name   The drawable's name, for the notice.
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

				// The editor writes none that moves nothing.  The path of a mesh copied there can name the original's vertices alone.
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
	 * Gives the paths over a mesh the ids its vertices are written with.
	 *
	 * @param CArtMeshSource source     The drawable's graph source.
	 * @param IntArray       storedUids The ids the file gives its vertices.
	 * @param IntArray       uids       The ids they are written with.
	 */
	fun renumber(source: CArtMeshSource, storedUids: IntArray, uids: IntArray) {
		val uuid = uuidOf(source.guid)

		for (point in paths.flatMap(::pointsOf)) {
			// CMO3: MeshPointRef fields pointUid / _index.  An entry that moves nothing has the id -1.
			if (uuidOf(point.artMeshGuid) == uuid && storedUids.getOrNull(point._index)?.toLong() == point.pointUid) {
				point.pointUid = uids.getOrNull(point._index)?.toLong() ?: point.pointUid
			}
		}
	}

	/**
	 * Points every path at the forms as they were written, has no mesh watched by a path that is gone, and reports the
	 * drawables that lost one.  Call after the last form is written.
	 *
	 * @return Boolean True when a path was changed, so that the graph has to be pruned.
	 */
	fun settle(): Boolean {
		val listed = index.drawableSources.flatMap(::pathsOf)

		for (watching in index.drawableSources.flatMap { source -> elementsOf(source._extensions).filterIsInstance<CTopologyObserverExtension>() }) {
			// CMO3: CTopologyObserverExtension field observers, the paths that watch a mesh for a change of its vertices.  An
			// empty list is what the editor writes for a mesh with none.  The path of a deleted mesh is gone too.
			if (mutableGraphListOf(watching.observers)?.removeAll { path -> listed.none { candidate -> candidate === path } } == true) {
				changedAnything = true
			}
		}

		for (point in paths.flatMap(::pointsOf)) {
			// CMO3: MeshPointRef field positions, the very array of the CArtMeshForm in its field keyForm.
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
	 * The paths on a mesh.
	 *
	 * CMO3: ACParameterControllableSource field _extensions -> CControllerExtension.
	 *
	 * @param CArtMeshSource source The mesh's graph source.
	 * @return List<CControllerExtension> The paths.
	 */
	private fun pathsOf(source: CArtMeshSource): List<CControllerExtension> = elementsOf(source._extensions).filterIsInstance<CControllerExtension>()

	/**
	 * The vertices a path moves.
	 *
	 * @param CControllerExtension path The path.
	 * @return List<MeshPointRef> The vertices.
	 */
	private fun pointsOf(path: CControllerExtension): List<MeshPointRef> = elementsOf(path.targetPoints).mapNotNull(::pointOf)

	/**
	 * The vertex an entry of a path's list names.
	 *
	 * CMO3: TargetPoint field _point.
	 *
	 * @param Any? target The entry.
	 * @return MeshPointRef? The vertex, or null when it names none.
	 */
	private fun pointOf(target: Any?): MeshPointRef? = (target as? TargetPoint)?._point as? MeshPointRef

	/**
	 * A mesh's faces, each as its corners whichever way it winds.
	 *
	 * @param IntArray indices Three vertex indices per face.
	 * @return Set<Set<Int>> The faces.
	 */
	private fun facesOf(indices: IntArray): Set<Set<Int>> = indices.toList().chunked(3).mapTo(HashSet()) { corners -> corners.toSet() }
}