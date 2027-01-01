package org.umamo.edit.mesh

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.MeshTopology
import org.umamo.edit.NoticePlacement
import org.umamo.edit.change.MeshChange
import org.umamo.edit.editTopologyOf
import org.umamo.edit.structure.duplicateSelectedBones
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.geometry
import org.umamo.runtime.model.meshOf
import org.umamo.runtime.model.withGeometry

/** The notice a topology operation raises when the mesh's skin cannot follow it. */
private const val SKIN_WEIGHTS_DIFFER_NOTICE = "notice.edit.skinWeightsDiffer"

/**
 * Specifies how a vertex in a topology-edited mesh derives its keyform deltas, keyform-space base,
 * skin weights, and glue identity from the old mesh.
 */
sealed interface VertexSource {
	/**
	 * Copies values verbatim from [oldIndex].
	 *
	 * @property Int oldIndex Source vertex index.
	 */
	data class FromOld(val oldIndex: Int) : VertexSource

	/**
	 * Averages values across [oldIndices].
	 *
	 * @property List<Int> oldIndices Merged old vertex indices.
	 */
	data class AverageOf(val oldIndices: List<Int>) : VertexSource

	/**
	 * Linearly interpolates between [oldA] and [oldB] at [fraction].
	 *
	 * @property Int   oldA     First endpoint index.
	 * @property Int   oldB     Second endpoint index.
	 * @property Float fraction Interpolation factor (0 = oldA, 1 = oldB).
	 */
	data class LerpOf(val oldA: Int, val oldB: Int, val fraction: Float) : VertexSource

	/**
	 * Computes a weighted sum of [oldIndices] without claiming old glue identity.
	 * Plain class because it holds arrays.
	 *
	 * @property IntArray   oldIndices Old vertex indices (non-empty).
	 * @property FloatArray weights    Matching weights per index.
	 */
	class Weighted(val oldIndices: IntArray, val weights: FloatArray) : VertexSource {
		init {
			require(oldIndices.isNotEmpty()) { "a weighted source needs at least one old vertex" }
			require(weights.size == oldIndices.size) { "${weights.size} weights for ${oldIndices.size} old vertices" }
		}
	}
}

/**
 * Replacement mesh and per-vertex mapping produced by a topology op builder for [withMeshTopologyEdit].
 *
 * @property DrawableMesh       newMesh       The replacement mesh.
 * @property List<VertexSource> vertexSources One source per new vertex, in vertex order.
 */
class MeshTopologyEdit(
	val newMesh: DrawableMesh,
	val vertexSources: List<VertexSource>,
)

/**
 * Replaces this mesh with [edit]'s, remapping keyform deltas, blend shapes, and skin weights through its vertex sources.
 *
 * @param MeshTopologyEdit edit        The topology edit.
 * @param Function         joinRestsOf Rest positions for joining old vertices as in [withMeshTopologyEdit].
 * @return DrawableGeometry? The edited geometry, or null if the edit is malformed or the skin cannot follow it.
 */
internal fun DrawableGeometry.withTopologyEdit(edit: MeshTopologyEdit, joinRestsOf: (DeformerId) -> FloatArray? = { null }): DrawableGeometry? {
	val oldVertexCount = mesh.vertexCount

	if (edit.vertexSources.size != edit.newMesh.vertexCount) {
		return null
	}

	val newSkin = skin?.let { binding -> binding.throughTopologyEdit(edit.vertexSources, oldVertexCount, joinRestsOf) ?: return null }

	// Rebuild per-vertex geometry cells; non-vertex channel tracks are unchanged.
	val newGrid =
		geometryGrid?.let { grid ->
			KeyformGrid(
				axes = grid.axes,
				cells =
					grid.cells.map { cell ->
						KeyformCell(cell.coordinate, remapMeshDeltas(cell.form, edit.vertexSources, oldVertexCount))
					},
			)
		}
	// Blend-shape forms are also per-vertex and must be remapped to the new vertex count.
	val newBlendShapes =
		blendShapes.map { binding ->
			binding.copy(
				forms =
					binding.forms.map { form ->
						form?.let {
							MeshForm(
								remapMeshDeltas(MeshDeltaForm(it.positionDeltas), edit.vertexSources, oldVertexCount).positionDeltas,
								it.drawOrder,
								it.opacity,
								it.multiplyColor,
								it.screenColor,
							)
						}
					},
			)
		}

	return DrawableGeometry(edit.newMesh, newGrid, newBlendShapes, newSkin)
}

/**
 * Replaces drawable [id]'s mesh with [edit], remapping keyform deltas, blend shapes, skin weights,
 * and glue pairs through [edit.vertexSources].  Returns [this] if the edit is malformed or the skin
 * cannot follow it.
 *
 * @param DrawableId       id          The drawable to edit.
 * @param MeshTopologyEdit edit        The topology edit.
 * @param Function         joinRestsOf Rest positions in a deformer's space for joining old vertices (x, y pairs; NaN if unreachable), or null.
 * @return PuppetModel The updated model, or [this] on a no-op.
 */
fun PuppetModel.withMeshTopologyEdit(id: DrawableId, edit: MeshTopologyEdit, joinRestsOf: (DeformerId) -> FloatArray? = { null }): PuppetModel {
	val oldGeometry = drawables.firstOrNull { candidate -> candidate.id == id }?.geometry() ?: return this
	val newGeometry = oldGeometry.withTopologyEdit(edit, joinRestsOf) ?: return this
	val oldVertexCount = oldGeometry.mesh.vertexCount

	// Map each old vertex to the first new vertex claiming it so duplicates keep glue on the original.
	val oldToNewIndex = IntArray(oldVertexCount) { -1 }
	edit.vertexSources.forEachIndexed { newIndex, source ->
		when (source) {
			is VertexSource.FromOld -> {
				if (source.oldIndex in 0 until oldVertexCount && oldToNewIndex[source.oldIndex] == -1) {
					oldToNewIndex[source.oldIndex] = newIndex
				}
			}

			is VertexSource.AverageOf -> {
				for (oldIndex in source.oldIndices) {
					if (oldIndex in 0 until oldVertexCount && oldToNewIndex[oldIndex] == -1) {
						oldToNewIndex[oldIndex] = newIndex
					}
				}
			}

			// Split and weighted vertices are new and claim no old identity.
			is VertexSource.LerpOf, is VertexSource.Weighted -> {}
		}
	}

	val newDrawables = drawables.map { candidate -> if (candidate.id == id) candidate.withGeometry(newGeometry) else candidate }
	val newGlues =
		glues.map { glue ->
			if (glue.meshA != id && glue.meshB != id) {
				glue
			} else {
				val remappedPairs =
					glue.pairs.mapNotNull { pair ->
						val newIndexA = if (glue.meshA == id) oldToNewIndex.getOrElse(pair.indexA) { -1 } else pair.indexA
						val newIndexB = if (glue.meshB == id) oldToNewIndex.getOrElse(pair.indexB) { -1 } else pair.indexB

						if (newIndexA < 0 || newIndexB < 0) {
							// Drop glue pairs whose welded vertex was removed.
							null
						} else {
							GluePair(newIndexA, newIndexB, pair.weightA, pair.weightB)
						}
					}
				glue.copy(pairs = remappedPairs)
			}
		}

	return copy(drawables = newDrawables, glues = newGlues)
}

/**
 * The vertices of a drawable's mesh that some glue names.
 *
 * @param DrawableId drawableId  The drawable.
 * @param Int        vertexCount How many vertices its mesh has.
 * @return List<Int> The vertices, ascending.
 */
internal fun PuppetModel.gluedVerticesOf(drawableId: DrawableId, vertexCount: Int): List<Int> =
	glues
		.flatMap { glue ->
			glue.pairs.flatMap { pair -> listOfNotNull(pair.indexA.takeIf { glue.meshA == drawableId }, pair.indexB.takeIf { glue.meshB == drawableId }) }
		}.filter { vertexIndex -> vertexIndex in 0 until vertexCount }
		.distinct()
		.sorted()

/**
 * Whether a drawable's skin can follow a topology edit: blended old vertices share deformers, or rest positions for
 * joining vertices are available.  Unskinned drawables always pass.
 *
 * @param DrawableId       id          The drawable whose mesh the edit replaces.
 * @param MeshTopologyEdit edit        The edit.
 * @param Function         joinRestsOf Rest positions for old mesh vertices as in [withMeshTopologyEdit].
 * @return Boolean False when [withMeshTopologyEdit] would refuse the edit for the skin's sake.
 */
fun PuppetModel.skinFollowsTopologyEdit(id: DrawableId, edit: MeshTopologyEdit, joinRestsOf: (DeformerId) -> FloatArray? = { null }): Boolean {
	val drawable = drawables.firstOrNull { candidate -> candidate.id == id } ?: return true
	val binding = drawable.skin ?: return true
	val oldMesh = drawable.mesh ?: return true

	return binding.throughTopologyEdit(edit.vertexSources, oldMesh.vertexCount, joinRestsOf) != null
}

/**
 * Applies topology edits to multiple drawables sequentially; returns null if any edit fails to apply.
 *
 * @param Map<DrawableId, MeshTopologyEdit> edits Edit per drawable.
 * @return PuppetModel? The updated model, or null on failure.
 */
fun PuppetModel.withMeshTopologyEdits(edits: Map<DrawableId, MeshTopologyEdit>): PuppetModel? {
	var edited = this

	for ((drawableId, edit) in edits) {
		val next = edited.withMeshTopologyEdit(drawableId, edit)

		if (next === edited) {
			return null
		}

		edited = next
	}

	return edited
}

/**
 * Rebuilds one keyform cell's [MeshDeltaForm] at the new vertex count: its deltas through [remapPerVertex],
 * one (x, y) pair per new vertex.
 *
 * @param MeshDeltaForm      form           The old cell form (deltas at the old stride).
 * @param List<VertexSource> vertexSources  One source per new vertex.
 * @param Int                oldVertexCount The old mesh's vertex count (bounds the old delta reads).
 * @return MeshDeltaForm The rebuilt form (deltas at the new stride).
 */
private fun remapMeshDeltas(form: MeshDeltaForm, vertexSources: List<VertexSource>, oldVertexCount: Int): MeshDeltaForm =
	MeshDeltaForm(remapPerVertex(form.positionDeltas, vertexSources, oldVertexCount))

/**
 * Remaps an interleaved (x, y) per-vertex array to a new vertex count using [vertexSources].
 * Out-of-range old indices yield 0; weighted sums start from term 0 to preserve signed zero for single weight 1.
 *
 * @param FloatArray         values         Old interleaved (x, y) values.
 * @param List<VertexSource> vertexSources  One source per new vertex.
 * @param Int                oldVertexCount Old mesh vertex count.
 * @return FloatArray Rebuilt interleaved (x, y) values.
 */
internal fun remapPerVertex(values: FloatArray, vertexSources: List<VertexSource>, oldVertexCount: Int): FloatArray {
	/**
	 * Reads an old vertex's first component, or 0 when the index is out of range.
	 *
	 * @param Int oldIndex The old vertex index.
	 * @return Float The component, or 0.
	 */
	fun oldX(oldIndex: Int): Float = if (oldIndex in 0 until oldVertexCount && oldIndex * 2 < values.size) values[oldIndex * 2] else 0f

	/**
	 * Reads an old vertex's second component, or 0 when the index is out of range.
	 *
	 * @param Int oldIndex The old vertex index.
	 * @return Float The component, or 0.
	 */
	fun oldY(oldIndex: Int): Float = if (oldIndex in 0 until oldVertexCount && oldIndex * 2 + 1 < values.size) values[oldIndex * 2 + 1] else 0f
	val newValues = FloatArray(vertexSources.size * 2)
	vertexSources.forEachIndexed { newIndex, source ->
		when (source) {
			is VertexSource.FromOld -> {
				newValues[newIndex * 2] = oldX(source.oldIndex)
				newValues[newIndex * 2 + 1] = oldY(source.oldIndex)
			}

			is VertexSource.AverageOf -> {
				if (source.oldIndices.isNotEmpty()) {
					var sumX = 0f
					var sumY = 0f

					for (oldIndex in source.oldIndices) {
						sumX += oldX(oldIndex)
						sumY += oldY(oldIndex)
					}

					newValues[newIndex * 2] = sumX / source.oldIndices.size
					newValues[newIndex * 2 + 1] = sumY / source.oldIndices.size
				}
			}

			is VertexSource.LerpOf -> {
				newValues[newIndex * 2] = oldX(source.oldA) + (oldX(source.oldB) - oldX(source.oldA)) * source.fraction
				newValues[newIndex * 2 + 1] = oldY(source.oldA) + (oldY(source.oldB) - oldY(source.oldA)) * source.fraction
			}

			is VertexSource.Weighted -> {
				var sumX = source.weights[0] * oldX(source.oldIndices[0])
				var sumY = source.weights[0] * oldY(source.oldIndices[0])

				for (term in 1 until source.oldIndices.size) {
					sumX += source.weights[term] * oldX(source.oldIndices[term])
					sumY += source.weights[term] * oldY(source.oldIndices[term])
				}

				newValues[newIndex * 2] = sumX
				newValues[newIndex * 2 + 1] = sumY
			}
		}
	}

	return newValues
}

/**
 * Commits a topology edit and its resulting element selection as one undo step.
 *
 * @param String           labelKey    History label key for the operation.
 * @param DrawableId       drawableId  The edited drawable.
 * @param TopologyOpResult result      Outcome of the topology op builder.
 * @param Function         joinRestsOf Rest positions for joining old vertices as in [withMeshTopologyEdit].
 * @param Function         placed      Optional post-edit transform positioning the new vertices.
 * @return Boolean True if a step was recorded.
 */
fun EditorSession.commitMeshTopology(
	labelKey: String,
	drawableId: DrawableId,
	result: TopologyOpResult,
	joinRestsOf: (DeformerId) -> FloatArray? = { null },
	placed: (PuppetModel) -> PuppetModel = { edited -> edited },
): Boolean {
	val edited = topologyEdited(model.value, drawableId, result, joinRestsOf, placed)

	if (edited == null) {
		if (!model.value.skinFollowsTopologyEdit(drawableId, result.edit, joinRestsOf)) {
			emitNotice(SKIN_WEIGHTS_DIFFER_NOTICE, NoticePlacement.NearCursor)
		}

		return false
	}

	val (newModel, newSelection) = edited
	commitStep(MeshChange.TopologyEdit(drawableId, labelKey), model = newModel, meshSelection = newSelection)

	return true
}

/**
 * Computes the updated model and post-edit selection for a topology operation.
 *
 * @param PuppetModel      base        The starting model.
 * @param DrawableId       drawableId  The edited drawable.
 * @param TopologyOpResult result      Outcome of the topology op builder.
 * @param Function         joinRestsOf Rest positions for joining old vertices as in [withMeshTopologyEdit].
 * @param Function         placed      Optional post-edit transform positioning the new vertices.
 * @return Pair<PuppetModel, MeshSelection>? The updated model and selection, or null if the edit did not apply.
 */
internal fun EditorSession.topologyEdited(
	base: PuppetModel,
	drawableId: DrawableId,
	result: TopologyOpResult,
	joinRestsOf: (DeformerId) -> FloatArray?,
	placed: (PuppetModel) -> PuppetModel,
): Pair<PuppetModel, MeshSelection>? {
	val editedModel = base.withMeshTopologyEdit(drawableId, result.edit, joinRestsOf)

	if (editedModel === base) {
		return null
	}

	val newModel = placed(editedModel)
	val current = meshSelection.value
	val owner = ElementOwner.Drawable(drawableId)
	val vertexResult =
		MeshSelection(
			owners = current.owners,
			activeOwner = owner,
			selectMode = MeshSelectMode.Vertex,
			elementsByOwner = if (result.newElements.isEmpty()) emptyMap() else mapOf(owner to result.newElements),
			activeElement = result.newElements.firstOrNull()?.let { element -> ActiveMeshElement(owner, element) },
		)

	return newModel to rederiveTopologyResult(vertexResult, current.selectMode, drawableId, newModel)
}

/**
 * Re-derives a vertex-mode result selection into [selectMode] on [newModel], falling back to vertex
 * mode if [selectMode] would omit any new vertex.
 *
 * @param MeshSelection  vertexResult Result selection in vertex mode.
 * @param MeshSelectMode selectMode   Target select mode.
 * @param DrawableId     drawableId   The edited drawable.
 * @param PuppetModel    newModel     Model after the topology edit.
 * @return MeshSelection The re-derived selection, or [vertexResult].
 */
private fun rederiveTopologyResult(
	vertexResult: MeshSelection,
	selectMode: MeshSelectMode,
	drawableId: DrawableId,
	newModel: PuppetModel,
): MeshSelection {
	if (selectMode == MeshSelectMode.Vertex || vertexResult.elementsOf(drawableId).isEmpty()) {
		return vertexResult
	}

	val rederived =
		MeshSelectionOps.changeSelectMode(vertexResult, selectMode) { candidate ->
			newModel.editTopologyOf(candidate)
		}
	val rederivedElements = rederived.elementsOf(drawableId)
	val topology = newModel.editTopologyOf(ElementOwner.Drawable(drawableId)) ?: return vertexResult

	if (MeshTopology.coveredVertexIndices(rederivedElements, topology).size < vertexResult.elementsOf(drawableId).size) {
		return vertexResult
	}

	return rederived.copy(activeElement = ActiveMeshElement(ElementOwner.Drawable(drawableId), rederivedElements.first()))
}

/**
 * Duplicates the active Edit-mode mesh's selected elements (or whole selected bones) in place as
 * one undo step, leaving the copies selected.
 *
 * @return Boolean True if copies were made.
 */
fun EditorSession.duplicateSelectedElements(): Boolean {
	if (mode.value != EditorMode.Edit) {
		return false
	}

	val selection = meshSelection.value

	if (selection.editsBones) {
		return duplicateSelectedBones()
	}

	val drawableId = selection.activeDrawableId ?: return false
	val mesh = model.value.meshOf(drawableId) ?: return false
	val covered = MeshTopology.coveredVertexIndices(selection.elementsOf(drawableId), ElementTopology.ofMesh(mesh))
	val result = MeshTopologyOps.duplicateElements(mesh, covered, selectedTrianglesOf(drawableId), selectedEdgesOf(drawableId)) ?: return false

	return commitMeshTopology("change.mesh.duplicate", drawableId, result)
}

/**
 * The faces of [drawableId] the Edit session's selection holds ([MeshTopology.selectedFaces]).
 *
 * @param DrawableId drawableId The drawable.
 * @return IntArray Three corners per face, in the mesh's order; empty for a drawable the session does not edit.
 */
fun EditorSession.selectedTrianglesOf(drawableId: DrawableId): IntArray {
	val mesh = model.value.meshOf(drawableId) ?: return IntArray(0)
	val selection = meshSelection.value
	val topology = ElementTopology.ofMesh(mesh)
	val faces = MeshTopology.selectedFaces(selection.elementsOf(drawableId), selection.selectMode, topology).map { face -> face.index }.filter(topology::hasFace).sorted()

	return IntArray(faces.size * 3) { corner -> mesh.indices[faces[corner / 3] * 3 + corner % 3] }
}

/**
 * The edges of [drawableId] the Edit session's selection holds ([MeshTopology.selectedEdges]), the sides of its selected
 * faces included.
 *
 * @param DrawableId drawableId The drawable.
 * @return IntArray Two vertices per edge, in the mesh's order; empty for a drawable the session does not edit.
 */
fun EditorSession.selectedEdgesOf(drawableId: DrawableId): IntArray {
	val mesh = model.value.meshOf(drawableId) ?: return IntArray(0)
	val selection = meshSelection.value
	val topology = ElementTopology.ofMesh(mesh)
	val selected = MeshTopology.selectedEdges(selection.elementsOf(drawableId), selection.selectMode, topology)
	val edges = topology.edges.filter { edge -> edge in selected }

	return IntArray(edges.size * 2) { end -> if (end % 2 == 0) edges[end / 2].endpointLow else edges[end / 2].endpointHigh }
}

/**
 * Merges the active mesh's selected vertices as one undo step and registers the step on the
 * adjustment strip.  Requires vertex select mode.
 *
 * @param MergeTarget target      Where the survivor lands (center, first, or last).
 * @param String?     areaId      Area hosting the adjustment strip, or null.
 * @param Function    joinRestsOf Rest positions for joining old vertices sampled on the pre-merge model.
 */
fun EditorSession.mergeSelectedVertices(target: MergeTarget, areaId: String? = null, joinRestsOf: (DeformerId) -> FloatArray? = { null }) {
	if (mode.value != EditorMode.Edit) {
		return
	}

	val selection = meshSelection.value

	val drawableId = selection.activeDrawableId ?: return

	if (selection.selectMode != MeshSelectMode.Vertex) {
		emitNotice("notice.merge.needsVertices", NoticePlacement.NearCursor)

		return
	}

	// Selection is insertion-ordered; move the active vertex last so AtLast picks the most recent click.
	val orderedVertices = selection.elementsOf(drawableId).filterIsInstance<MeshElement.Vertex>().map { vertex -> vertex.index }.toMutableList()
	val activeVertex = selection.activeElement?.takeIf { active -> active.owner == selection.activeOwner }?.element as? MeshElement.Vertex

	if (activeVertex != null && orderedVertices.remove(activeVertex.index)) {
		orderedVertices.add(activeVertex.index)
	}

	if (orderedVertices.size < 2) {
		emitNotice("notice.merge.needsVertices", NoticePlacement.NearCursor)

		return
	}

	val mesh = model.value.meshOf(drawableId) ?: return
	val result = MeshTopologyOps.mergeVertices(mesh, orderedVertices, target) ?: return

	if (!commitMeshTopology("change.mesh.merge", drawableId, result, joinRestsOf)) {
		return
	}

	val mergedVertices = orderedVertices.toList()
	// All targets place the survivor at the same index, so re-running from base keeps the selection valid.
	registerAdjustableOperation(AdjustableOperationKind.MergeVertices, model.value, areaId, mergeParameters(target)) { record ->
		val adjustedTarget = mergeTargetOf(record.parameters, target)
		val baseModel = record.baseSnapshot.model
		val baseMesh = baseModel.meshOf(drawableId) ?: return@registerAdjustableOperation
		val rerun = MeshTopologyOps.mergeVertices(baseMesh, mergedVertices, adjustedTarget) ?: return@registerAdjustableOperation

		val rerunModel = baseModel.withMeshTopologyEdit(drawableId, rerun.edit, joinRestsOf)

		// Keep the existing commit if the skin refuses the rerun target.
		if (rerunModel === baseModel && !baseModel.skinFollowsTopologyEdit(drawableId, rerun.edit, joinRestsOf)) {
			emitNotice(SKIN_WEIGHTS_DIFFER_NOTICE, NoticePlacement.NearCursor)

			return@registerAdjustableOperation
		}

		amendLastCommit(record, rerunModel)
	}
}

/**
 * Connects the active mesh's two selected vertices with a cut as one undo step.
 * Requires exactly two selected vertices in vertex mode.
 *
 * @param Function joinRestsOf Rest positions for joining old vertices as in [withMeshTopologyEdit].
 */
fun EditorSession.connectSelectedVertices(joinRestsOf: (DeformerId) -> FloatArray? = { null }) {
	if (mode.value != EditorMode.Edit) {
		return
	}

	val selection = meshSelection.value

	val drawableId = selection.activeDrawableId ?: return
	val vertices = selection.elementsOf(drawableId).filterIsInstance<MeshElement.Vertex>().map { vertex -> vertex.index }

	if (selection.selectMode != MeshSelectMode.Vertex || vertices.size != 2) {
		emitNotice("notice.connect.needsTwoVertices", NoticePlacement.NearCursor)

		return
	}

	val mesh = model.value.meshOf(drawableId) ?: return
	val result = MeshTopologyOps.connectVertices(mesh, vertices[0], vertices[1])

	if (result == null) {
		emitNotice("notice.connect.refused", NoticePlacement.NearCursor)

		return
	}

	commitMeshTopology("change.mesh.connect", drawableId, result, joinRestsOf)
}