package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.clipboard.VertexCopy
import org.umamo.edit.clipboard.VertexPaste
import org.umamo.edit.clipboard.commitVerticesPasted
import org.umamo.edit.clipboard.vertexCopyOf
import org.umamo.edit.clipboard.vertexPasteInto
import org.umamo.edit.mesh.selectedEdgesOf
import org.umamo.edit.mesh.selectedTrianglesOf
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.weight.selectedVerticesOf
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import kotlin.math.hypot

/** Said when a drawable has no place on the canvas at the default pose, which is where its vertices are copied and pasted. */
private const val NOT_DRAWN_NOTICE = "notice.clipboard.verticesNotDrawn"

/** How far from its place, in pixels, a pasted vertex can be drawn before the log says so. */
private const val LANDING_TOLERANCE = 0.1f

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
 * Pastes copied vertices into the active mesh, where they were drawn at the copy, and says how many.
 *
 * @param VertexCopy copy                The copied vertices.
 * @param Boolean    fromAnotherDocument Whether they were copied in another document.
 */
internal fun EditorSession.pasteVertices(copy: VertexCopy, fromAnotherDocument: Boolean) {
	val drawableId = meshSelection.value.activeDrawableId ?: return
	val current = model.value
	val geometry = captureDrawableWorld(current, emptyMap(), drawableId)

	if (geometry == null) {
		emitNotice(NOT_DRAWN_NOTICE)

		return
	}

	val joinRestsOf = activeMeshGroupRests()
	val paste = current.vertexPasteInto(drawableId, copy, fromAnotherDocument, geometry.world, joinRestsOf)

	if (paste == null) {
		emitNotice("notice.clipboard.noFacesToPasteOnto")

		return
	}

	val recorded = commitVerticesPasted(paste, joinRestsOf) { edited, firstPasted -> edited.withVerticesDrawnAt(drawableId, firstPasted, paste.places).also { placed -> placed.logVerticesElsewhere(paste) } }

	if (!recorded) {
		return
	}

	val pastedCount = copy.vertices.size.toString()

	if (paste.outsideArtCount == 0) {
		emitNotice("notice.clipboard.pastedVertices", arguments = listOf(pastedCount))
	} else {
		emitNotice("notice.clipboard.pastedVerticesOutsideArt", arguments = listOf(pastedCount, paste.outsideArtCount.toString()))
	}
}

/**
 * Logs the pasted vertices that are not drawn where they should be, which a deformer that folds over itself can leave
 * out of reach.
 *
 * @param VertexPaste paste The paste, whose vertices this model has.
 */
private fun PuppetModel.logVerticesElsewhere(paste: VertexPaste) {
	val world = captureDrawableWorld(this, emptyMap(), paste.drawableId)?.world ?: return
	val misses =
		(0 until paste.places.size / 2)
			.map { index -> hypot(world[(paste.firstPasted + index) * 2] - paste.places[index * 2], world[(paste.firstPasted + index) * 2 + 1] - paste.places[index * 2 + 1]) }
			.filter { miss -> miss > LANDING_TOLERANCE }

	if (misses.isNotEmpty()) {
		val name = drawables.firstOrNull { drawable -> drawable.id == paste.drawableId }?.name
		UmamoLog.warn("paste: ${misses.size} vertices in '$name' are not drawn where they were copied, by up to ${misses.max()} px")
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