package org.umamo.ui.viewport.gizmo

import org.umamo.edit.VertexGroupRef
import org.umamo.render.puppet.OVERLAY_WEIGHT_UNHELD
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.groupWeights

/**
 * Each vertex's weight in [group], for the mesh overlay to color the mesh by.  A vertex the group gives no weight is
 * told apart from one that no group of the mesh gives any ([OVERLAY_WEIGHT_UNHELD]), since a frame can mark the two
 * separately.  The parent's share has a value on every vertex of a drawable that has groups; a drawable with no group
 * has no weights to show, so all of it is unheld.
 *
 * @param SkinBinding?   skin        The drawable's skin, or null for none.
 * @param VertexGroupRef group       The group to show.
 * @param Int            vertexCount The mesh's vertex count.
 * @return FloatArray One value per vertex, 0 to 1 or [OVERLAY_WEIGHT_UNHELD].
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