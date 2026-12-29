package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.clipboard.VertexCopy
import org.umamo.edit.clipboard.commitVerticesPastedIntoTheirMesh
import org.umamo.edit.clipboard.vertexCopyOf
import org.umamo.edit.mesh.selectedEdgesOf
import org.umamo.edit.mesh.selectedTrianglesOf
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.weight.selectedVerticesOf
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/** Said when a drawable has no place on the canvas at the default pose, which is where its vertices are copied and pasted. */
private const val NOT_DRAWN_NOTICE = "notice.clipboard.verticesNotDrawn"

/**
 * Copies the selected vertices of the active mesh, with the selected faces and edges.  A notice says when the mesh is
 * not drawn at the default pose, which leaves nowhere to paste them.
 *
 * @return VertexCopy? The copy, or null when nothing is selected on the active mesh or it is not drawn.
 */
internal fun EditorSession.copySelectedVertices(): VertexCopy? {
	val drawableId = meshSelection.value.activeDrawableId ?: return null
	val vertices = selectedVerticesOf(drawableId)

	if (vertices.isEmpty()) {
		return null
	}

	val current = model.value
	val geometry = captureDrawableWorld(current, emptyMap(), drawableId)

	if (geometry == null) {
		emitNotice(NOT_DRAWN_NOTICE)

		return null
	}

	return current.vertexCopyOf(drawableId, vertices, selectedTrianglesOf(drawableId), selectedEdgesOf(drawableId), geometry.world)
}

/**
 * Pastes copied vertices into the mesh they were copied from, where they were drawn at the copy, and says how many.
 *
 * @param VertexCopy copy The copied vertices.
 */
internal fun EditorSession.pasteVertices(copy: VertexCopy) {
	if (captureDrawableWorld(model.value, emptyMap(), copy.drawableId) == null) {
		emitNotice(NOT_DRAWN_NOTICE)

		return
	}

	val pastedCount = commitVerticesPastedIntoTheirMesh(copy) { edited, firstPasted -> edited.withVerticesDrawnAt(copy.drawableId, firstPasted, copy.world) }

	if (pastedCount > 0) {
		emitNotice("notice.clipboard.pastedVertices", arguments = listOf(pastedCount.toString()))
	}
}

/**
 * This model with some of a mesh's vertices moved to where they are to be drawn at the default pose.  They keep their
 * keys, as vertices moved with Grab do.  One that is drawn there already keeps its exact position.
 *
 * @param DrawableId drawableId  The drawable.
 * @param Int        firstVertex The first of the vertices, which follow one another.
 * @param FloatArray places      Where each is to be drawn, x right and z up.
 * @return PuppetModel The model, or this one when nothing moves or the drawable is not drawn.
 */
internal fun PuppetModel.withVerticesDrawnAt(drawableId: DrawableId, firstVertex: Int, places: FloatArray): PuppetModel {
	val geometry = captureDrawableWorld(this, emptyMap(), drawableId) ?: return this
	val target = geometry.world.copyOf()
	places.copyInto(target, destinationOffset = firstVertex * 2)

	val moved =
		(firstVertex until firstVertex + places.size / 2).filterTo(HashSet()) { vertexIndex ->
			target[vertexIndex * 2] != geometry.world[vertexIndex * 2] || target[vertexIndex * 2 + 1] != geometry.world[vertexIndex * 2 + 1]
		}

	return if (moved.isEmpty()) this else withMeshPositions(drawableId, geometry.worldToRest(target, moved))
}