package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorSession
import org.umamo.edit.clipboard.ExistingMesh
import org.umamo.edit.clipboard.VertexCopy
import org.umamo.edit.clipboard.VertexPaste
import org.umamo.edit.clipboard.amendVerticesPasted
import org.umamo.edit.clipboard.commitVerticesPasted
import org.umamo.edit.clipboard.existingMesh
import org.umamo.edit.clipboard.vertexCopyOf
import org.umamo.edit.clipboard.vertexPasteInto
import org.umamo.edit.clipboard.vertexPasteParameters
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
 * Pastes copied vertices into the active mesh, where they were drawn at the copy, and says how many.  Where they could also
 * take the place of that mesh, the operation strip offers it.
 *
 * @param VertexCopy copy                The copied vertices.
 * @param Boolean    fromAnotherDocument Whether they were copied in another document.
 * @param String?    areaId              The area the strip shows in, or null for none.
 */
internal fun EditorSession.pasteVertices(copy: VertexCopy, fromAnotherDocument: Boolean, areaId: String? = null) {
	val drawableId = meshSelection.value.activeDrawableId ?: return
	val current = model.value
	val geometry = captureDrawableWorld(current, emptyMap(), drawableId)

	if (geometry == null) {
		emitNotice(NOT_DRAWN_NOTICE)

		return
	}

	val joinRestsOf = activeMeshGroupRests()

	/**
	 * Works the paste out over the model it started from.
	 *
	 * @param ExistingMesh existingMesh What becomes of the mesh.
	 * @return VertexPaste? The paste, or null when the mesh has no face large enough to put anything on.
	 */
	fun pasteWith(existingMesh: ExistingMesh): VertexPaste? = current.vertexPasteInto(drawableId, copy, fromAnotherDocument, geometry.world, joinRestsOf, existingMesh)

	/**
	 * Puts the vertices of a paste where they are to be drawn.
	 *
	 * @param VertexPaste paste The paste.
	 * @return Function Given the model with them in the mesh, and the index of the first, the model with each in its place.
	 */
	fun placesOf(paste: VertexPaste): (PuppetModel, Int) -> PuppetModel =
		{ edited, firstPasted -> edited.withVerticesDrawnAt(drawableId, firstPasted, paste.places).also { placed -> placed.logVerticesElsewhere(paste) } }

	val existingMesh = adjustedRows(AdjustableOperationKind.PasteVertices).existingMesh()
	val paste = pasteWith(existingMesh)

	if (paste == null) {
		emitNotice("notice.clipboard.noFacesToPasteOnto")

		return
	}

	if (!commitVerticesPasted(paste, joinRestsOf, placesOf(paste))) {
		return
	}

	reportVerticesPasted(current, paste)

	if (!paste.canReplaceMesh) {
		return
	}

	registerAdjustableOperation(AdjustableOperationKind.PasteVertices, model.value, areaId, vertexPasteParameters(existingMesh)) { record ->
		val again = pasteWith(record.parameters.existingMesh()) ?: return@registerAdjustableOperation

		if (amendVerticesPasted(record, again, joinRestsOf, placesOf(again))) {
			reportVerticesPasted(current, again)
		}
	}
}

/**
 * Says how many vertices a paste added, and what about them wants a look.  The log names what lost its place in the glue.
 *
 * @param PuppetModel before The model it started from.
 * @param VertexPaste paste  The paste.
 */
private fun EditorSession.reportVerticesPasted(before: PuppetModel, paste: VertexPaste) {
	val pastedCount = (paste.places.size / 2).toString()
	val outsideArtCount = paste.outsideArtCount

	if (paste.gluedOffFaces.isEmpty()) {
		if (outsideArtCount == 0) {
			emitNotice("notice.clipboard.pastedVertices", arguments = listOf(pastedCount))
		} else {
			emitNotice("notice.clipboard.pastedVerticesOutsideArt", arguments = listOf(pastedCount, outsideArtCount.toString()))
		}

		return
	}

	describeGluedOffFaces(before, paste).forEach { line -> UmamoLog.warn("paste: $line") }

	if (outsideArtCount != 0) {
		UmamoLog.warn("paste: $outsideArtCount of the pasted vertices are outside the art")
	}

	emitNotice("notice.clipboard.pastedVerticesGlueOffFaces", arguments = listOf(pastedCount, paste.gluedOffFaces.size.toString()))
}

/**
 * Words the glue a paste left without a face, one line for each drawable at its other end.
 *
 * @param PuppetModel before The model the paste started from.
 * @param VertexPaste paste  The paste.
 * @return List<String> The lines.
 */
private fun describeGluedOffFaces(before: PuppetModel, paste: VertexPaste): List<String> {
	val gluedTo =
		before.glues.flatMap { glue ->
			glue.pairs.flatMap { pair ->
				listOfNotNull((glue.meshB to pair.indexA).takeIf { glue.meshA == paste.drawableId }, (glue.meshA to pair.indexB).takeIf { glue.meshB == paste.drawableId })
			}
		}
	val nameById = before.drawables.associate { drawable -> drawable.id to drawable.name }

	return gluedTo
		.filter { (_, vertexIndex) -> vertexIndex in paste.gluedOffFaces }
		.groupBy({ (otherId, _) -> otherId }, { (_, vertexIndex) -> vertexIndex })
		.map { (otherId, vertices) -> "${vertices.distinct().size} vertices of '${nameById[paste.drawableId]}' that are glued to '${nameById[otherId]}' (${otherId.raw}) are on no face now, so that glue does not hold the pasted faces" }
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