package org.umamo.edit.clipboard

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.choiceValue

/*
 * A paste of vertices into a mesh they were not copied from, on the operation settings strip.
 */

/** The parameter keys the rows of a paste of vertices carry. */
object VertexPasteParameterKeys {
	/** The Existing Mesh row: what happens to the mesh that is pasted into. */
	const val EXISTING_MESH = "pasteVertices.existingMesh"

	/** The label-key prefix of the row's choices; the choice's [ExistingMesh.choiceKey] follows it. */
	const val EXISTING_MESH_CHOICE_PREFIX = "pasteVertices.existingMesh."
}

/**
 * The strip's row for a paste of vertices: Existing Mesh.
 *
 * @param ExistingMesh existingMesh What happens to the mesh that is pasted into.
 * @return List<OperatorParameter> The row.
 */
fun vertexPasteParameters(existingMesh: ExistingMesh): List<OperatorParameter> =
	listOf(
		OperatorParameter.ChoiceParameter(
			VertexPasteParameterKeys.EXISTING_MESH,
			VertexPasteParameterKeys.EXISTING_MESH,
			existingMesh.choiceKey,
			ExistingMesh.entries.map { choice -> ParameterChoice(choice.choiceKey, VertexPasteParameterKeys.EXISTING_MESH_CHOICE_PREFIX + choice.choiceKey) },
		),
	)

/**
 * The choice these rows hold, and to keep the mesh when they have none.
 *
 * @return ExistingMesh The choice.
 */
fun List<OperatorParameter>.existingMesh(): ExistingMesh {
	val choiceKey = choiceValue(VertexPasteParameterKeys.EXISTING_MESH, ExistingMesh.Keep.choiceKey)

	return ExistingMesh.entries.firstOrNull { choice -> choice.choiceKey == choiceKey } ?: ExistingMesh.Keep
}