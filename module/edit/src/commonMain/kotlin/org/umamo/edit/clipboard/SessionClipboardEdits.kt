package org.umamo.edit.clipboard

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.change.Change
import org.umamo.edit.mesh.MeshTopologyOps
import org.umamo.edit.mesh.commitMeshTopology
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.meshOf

/**
 * Commits a paste as one undo step and selects everything it made, so that a following Grab moves all of it.  What a
 * pasted part holds is selected too, since a transform passes over the part itself.
 *
 * @param PastedObjects pasted   What the paste made.
 * @param Change        change   What the step is recorded as.
 * @param PuppetModel   newModel The session's model with the objects in it: the one [pasted] holds, or that one with
 *   its art packed.
 */
fun EditorSession.commitObjectsPasted(pasted: PastedObjects, change: Change, newModel: PuppetModel = pasted.model) {
	val newSelection = Selection(pasted.copies.values.toSet(), pasted.active)
	elementMemory.rememberActiveOwnerOf(newModel, newSelection)
	commitStep(change, model = newModel, selection = newSelection)
}

/**
 * Pastes copied vertices and their faces and edges into the mesh they were copied from as one undo step, and selects
 * them.  They get the keys, weights, and texture coordinates the original vertices have now, as Duplicate's copies do.
 *
 * @param VertexCopy copy  The copied vertices.
 * @param Function   place Given the model with the pasted vertices still where the originals are, and the index of the
 *   first of them, the model with each where it was copied from.
 * @return Int How many vertices were pasted: none when the mesh no longer has the indices they were copied under
 *   ([hasIndicesOf]).
 */
fun EditorSession.commitVerticesPastedIntoTheirMesh(copy: VertexCopy, place: (edited: PuppetModel, firstPasted: Int) -> PuppetModel): Int {
	val mesh = model.value.meshOf(copy.drawableId)?.takeIf { current -> copy.hasIndicesOf(current) } ?: return 0
	val triangles = IntArray(copy.triangles.size) { corner -> copy.vertices[copy.triangles[corner]] }
	val edges = IntArray(copy.looseEdges.size) { end -> copy.vertices[copy.looseEdges[end]] }
	val result = MeshTopologyOps.duplicateElements(mesh, copy.vertices.toSet(), triangles, edges) ?: return 0
	val recorded = commitMeshTopology("change.mesh.paste", copy.drawableId, result, placed = { edited -> place(edited, mesh.vertexCount) })

	return if (recorded) copy.vertices.size else 0
}