package org.umamo.ui.viewport.gizmo

import org.umamo.edit.VertexGroupRef
import org.umamo.edit.weight.groupWeights
import org.umamo.render.puppet.OVERLAY_WEIGHT_UNHELD
import org.umamo.runtime.model.SkinBinding

/**
 * Returns each vertex's weight in [group] for the mesh overlay.  Vertices with no weight in any group yield
 * [OVERLAY_WEIGHT_UNHELD] so the renderer can distinguish them from explicit zero weights; a drawable with no groups
 * is entirely unheld.
 *
 * @param SkinBinding?   skin        The drawable's skin, or null if none.
 * @param VertexGroupRef group       The group to evaluate.
 * @param Int            vertexCount The mesh's vertex count.
 * @return FloatArray One weight per vertex in 0..1, or [OVERLAY_WEIGHT_UNHELD].
 */
internal fun shownVertexWeights(skin: SkinBinding?, group: VertexGroupRef, vertexCount: Int): FloatArray {
	if (skin == null || skin.influences.isEmpty()) {
		return FloatArray(vertexCount) { OVERLAY_WEIGHT_UNHELD }
	}

	return when (group) {
		VertexGroupRef.ParentShare -> {
			FloatArray(vertexCount) { vertexIndex -> skin.parentWeightAt(vertexIndex) }
		}

		is VertexGroupRef.OfDeformer -> {
			val inGroup = skin.groupWeights(group.deformerId, vertexCount)
			val held = verticesWithWeight(skin, vertexCount)

			FloatArray(vertexCount) { vertexIndex ->
				val weight = inGroup?.get(vertexIndex)?.takeUnless { value -> value.isNaN() } ?: 0f

				if (held[vertexIndex]) weight else OVERLAY_WEIGHT_UNHELD
			}
		}
	}
}

/**
 * Which vertices some group of [skin] gives a weight above 0.
 *
 * @param SkinBinding skin        The skin.
 * @param Int         vertexCount The mesh's vertex count.
 * @return BooleanArray One flag per vertex.
 */
private fun verticesWithWeight(skin: SkinBinding, vertexCount: Int): BooleanArray {
	val held = BooleanArray(vertexCount)

	for (influence in skin.influences) {
		for (memberIndex in 0 until minOf(influence.vertices.size, influence.weights.size)) {
			val vertexIndex = influence.vertices[memberIndex]

			if (vertexIndex in 0 until vertexCount && influence.weights[memberIndex] > 0f) {
				held[vertexIndex] = true
			}
		}
	}

	return held
}