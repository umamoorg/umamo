package org.umamo.edit.clipboard

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.choiceValue

/*
 * Operation settings strip definitions for pasting vertices onto another mesh.
 */

/** Parameter keys for vertex-paste settings rows. */
object VertexPasteParameterKeys {
	/** Key for the Existing Mesh row, controlling whether pasted vertices append to or replace the target mesh. */
	const val EXISTING_MESH = "pasteVertices.existingMesh"

	/** Label-key prefix for Existing Mesh choices; followed by [ExistingMesh.choiceKey]. */
	const val EXISTING_MESH_CHOICE_PREFIX = "pasteVertices.existingMesh."
}

/**
 * Builds the Existing Mesh row for the vertex-paste settings strip.
 *
 * @param ExistingMesh existingMesh Initial existing-mesh mode.
 * @return List<OperatorParameter> The settings row.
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
 * Reads the [ExistingMesh] choice from these rows, defaulting to [ExistingMesh.Keep].
 *
 * @return ExistingMesh Selected existing-mesh mode.
 */
fun List<OperatorParameter>.existingMesh(): ExistingMesh {
	val choiceKey = choiceValue(VertexPasteParameterKeys.EXISTING_MESH, ExistingMesh.Keep.choiceKey)

	return ExistingMesh.entries.firstOrNull { choice -> choice.choiceKey == choiceKey } ?: ExistingMesh.Keep
}