package org.umamo.ui.viewport.uv

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshTopology
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.MovedMesh
import org.umamo.edit.change.MeshChange
import org.umamo.edit.mesh.commitMeshUvs
import org.umamo.edit.mesh.withMeshUvs
import org.umamo.edit.transform.UvEditFrame
import org.umamo.edit.transform.storedUvsWithMoved
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.meshOf
import org.umamo.ui.model.PuppetRenderSync
import org.umamo.ui.transform.relaxFollowedMesh
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.gizmo.BrushCapture
import org.umamo.ui.viewport.gizmo.BrushTarget
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry

/**
 * What brushes edit in a UV editor: the UVs of the edit's meshes over the shown page or layer, in its texels.
 *
 * @param EditorSession session         The session owning the model and the selection.
 * @param Function      shownGeometries Returns the meshes over the shown surface, as last composed by the overlay.
 * @param Function      shownFrame      Returns the shown surface's frame, which a stroke keeps until it ends.
 * @param Function      renderSync      Returns the handle that shows uncommitted strokes, or null without a renderer.
 */
internal class UvBrushTarget(
	private val session: EditorSession,
	private val shownGeometries: () -> List<GizmoMeshGeometry>,
	private val shownFrame: () -> UvEditFrame,
	private val renderSync: () -> PuppetRenderSync?,
) : BrushTarget<FloatArray, UvBrushResult> {
	override fun capture(settings: BrushSettings): UvBrushCapture {
		val model = session.model.value
		val selection = session.meshSelection.value
		val frame = shownFrame()
		val brushed =
			shownGeometries().mapNotNull { geometry ->
				val drawableId = geometry.drawableId?.takeIf { geometry.owner in selection.owners } ?: return@mapNotNull null
				// A press can arrive before recomposition reflects the previous stroke, so the UVs come from the session.
				val mesh = model.meshOf(drawableId) ?: return@mapNotNull null
				val topology = ElementTopology.ofMesh(mesh)
				val canMove = if (settings.selectedOnly) selectedPoints(selection.elementsOf(geometry.owner), topology) else null

				BrushedUvs(drawableId, mesh.uvs, BrushMesh(frame.displayPositions(mesh.uvs), topology, canMove) { relaxFollowedMesh(model, drawableId) })
			}

		return UvBrushCapture(brushed, frame)
	}

	override fun show(baseModel: PuppetModel, result: UvBrushResult) {
		val current = session.model.value

		renderSync()?.previewModel(if (baseModel === current) result.folded else current.withMeshUvs(result.storedUvs))
	}

	override fun clear() {
		renderSync()?.resync()
	}

	/**
	 * Marks the points that the selected elements cover, which are all that Selected Only lets a brush move.
	 *
	 * @param Set<MeshElement> elements The selected elements of one mesh.
	 * @param ElementTopology  topology The mesh's topology.
	 * @return BooleanArray Whether each point may move.
	 */
	private fun selectedPoints(elements: Set<MeshElement>, topology: ElementTopology): BooleanArray {
		val selected = MeshTopology.coveredVertexIndicesWithin(elements, topology, topology.vertexCount)

		return BooleanArray(topology.vertexCount) { pointIndex -> pointIndex in selected }
	}
}

/**
 * One mesh's UVs at the press of a stroke.
 *
 * @property DrawableId drawableId The mesh's drawable.
 * @property FloatArray storedUvs  Its UVs as the document stores them, interleaved (u, v).
 * @property BrushMesh  mesh       The same UVs in the shown surface's texels.
 */
internal class BrushedUvs(
	val drawableId: DrawableId,
	val storedUvs: FloatArray,
	val mesh: BrushMesh,
)

/**
 * What a stroke over UVs comes to in the model.
 *
 * @property Map<DrawableId, FloatArray> storedUvs Each moved mesh's UVs as the document stores them.
 * @property PuppetModel                 folded    The model the stroke was computed for, with [storedUvs] in it.
 */
internal class UvBrushResult(
	val storedUvs: Map<DrawableId, FloatArray>,
	val folded: PuppetModel,
)

/**
 * The meshes over the shown page or layer as a stroke in a UV editor was pressed over them.
 *
 * @param List<BrushedUvs> brushed The meshes.
 * @param UvEditFrame      frame   The surface's frame at the press.  The stroke lands through it even when the area shows
 *                                 another surface by then.
 */
internal class UvBrushCapture(
	private val brushed: List<BrushedUvs>,
	private val frame: UvEditFrame,
) : BrushCapture<FloatArray, UvBrushResult> {
	override val meshes: List<BrushMesh> = brushed.map { uvs -> uvs.mesh }

	/** The drawable this mesh belongs to. */
	private val MovedMesh.drawableId: DrawableId get() = brushed[mesh.meshIndex].drawableId

	override fun shareOf(moved: MovedMesh): FloatArray = storedUvsWithMoved(brushed[moved.mesh.meshIndex].storedUvs, moved.moved, moved.positions, frame)

	override fun fold(baseModel: PuppetModel, moved: List<MovedMesh>, shares: List<FloatArray>): UvBrushResult {
		val storedUvs = moved.mapIndexed { movedIndex, mesh -> mesh.drawableId to shares[movedIndex] }.toMap()

		return UvBrushResult(storedUvs, baseModel.withMeshUvs(storedUvs))
	}

	override fun commit(session: EditorSession, result: UvBrushResult, moved: List<MovedMesh>, kind: ElementEditKind): Boolean {
		val modelBefore = session.model.value
		session.commitMeshUvs(MeshChange.TransformUvs(moved.associate { mesh -> mesh.drawableId to mesh.moved.toList() }, kind), result.storedUvs)

		return session.model.value !== modelBefore
	}

	override fun amend(session: EditorSession, record: AdjustableOperation, result: UvBrushResult) {
		session.amendLastCommit(record, result.folded)
	}
}