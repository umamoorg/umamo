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

/** Notice emitted when a drawable is not drawn at the default pose. */
private const val NOT_DRAWN_NOTICE = "notice.clipboard.verticesNotDrawn"

/** Distance threshold in pixels above which a misplaced pasted vertex is logged. */
private const val LANDING_TOLERANCE = 0.1f

/**
 * Copies the active mesh's selected vertices, faces, and edges at the default pose.
 *
 * @return VertexCopy? The copy, or null when nothing is selected or the drawable is not drawn at the default pose.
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
 * Pastes copied vertices into the active mesh at their copied world positions and registers an adjustable operation
 * when the paste can replace the existing mesh.
 *
 * @param VertexCopy copy                The copied vertices.
 * @param Boolean    fromAnotherDocument Whether the vertices came from another document.
 * @param String?    areaId              Area hosting the adjustable operation strip, or null.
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
	 * Computes the vertex paste against the initial model snapshot.
	 *
	 * @param ExistingMesh existingMesh How to handle existing mesh geometry.
	 * @return VertexPaste? The paste plan, or null when no target face is large enough.
	 */
	fun pasteWith(existingMesh: ExistingMesh): VertexPaste? = current.vertexPasteInto(drawableId, copy, fromAnotherDocument, geometry.world, joinRestsOf, existingMesh)

	/**
	 * Returns a transform that moves pasted vertices into their target world positions.
	 *
	 * @param VertexPaste paste The paste plan.
	 * @return Function Transform receiving the edited model and first pasted vertex index.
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
 * Emits a paste summary notice and logs glue links left off faces.
 *
 * @param PuppetModel before The model before pasting.
 * @param VertexPaste paste  The committed paste result.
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
 * Formats log lines for glued vertices left off faces, grouped by the opposite drawable.
 *
 * @param PuppetModel before The model before pasting.
 * @param VertexPaste paste  The committed paste result.
 * @return List<String> Formatted log lines.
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
 * Logs pasted vertices whose evaluated world positions diverge from their targets by more than [LANDING_TOLERANCE].
 *
 * @param VertexPaste paste The paste plan whose vertices are already present in this model.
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
 * Moves a contiguous slice of mesh vertices to target world positions at the default pose while preserving keys.
 *
 * @param DrawableId drawableId  Target drawable id.
 * @param Int        firstVertex Index of the first vertex to place.
 * @param FloatArray places      Interleaved target world coordinates (x right, z up).
 * @return PuppetModel Updated model, or this instance when unchanged or undrawn.
 */
internal fun PuppetModel.withVerticesDrawnAt(drawableId: DrawableId, firstVertex: Int, places: FloatArray): PuppetModel {
	val geometry = captureDrawableWorld(this, emptyMap(), drawableId) ?: return this
	val target = geometry.world.copyOf()
	places.copyInto(target, destinationOffset = firstVertex * 2)

	val moved =
		(firstVertex until firstVertex + places.size / 2).filterTo(HashSet()) { vertexIndex ->
			target[vertexIndex * 2] != geometry.world[vertexIndex * 2] || target[vertexIndex * 2 + 1] != geometry.world[vertexIndex * 2 + 1]
		}

	return if (moved.isEmpty()) this else withMeshPositions(drawableId, geometry.newVerticesToRest(target, moved))
}