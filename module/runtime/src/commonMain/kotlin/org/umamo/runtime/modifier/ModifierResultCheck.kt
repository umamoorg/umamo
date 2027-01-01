package org.umamo.runtime.modifier

import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.skinProblems
import org.umamo.runtime.model.withGeometry

/**
 * Validates a modifier kind's result so faulty kinds leave the mesh unchanged instead of breaking evaluation, rendering,
 * or export.
 *
 * @param DrawableGeometry        given    The input geometry passed to the kind.
 * @param ModifierResult.Modified result   The modifier result.
 * @param Drawable                drawable The owning drawable.
 * @return String? Description of the first validation failure for logging, or null when valid.
 */
internal fun mistakeInResult(given: DrawableGeometry, result: ModifierResult.Modified, drawable: Drawable): String? {
	val returned = result.geometry

	return mistakeInVertices(given.mesh, returned.mesh)
		?: mistakeInMidpoints(given.mesh.vertexCount, returned.mesh.vertexCount, result.midpointEnds)
		?: mistakeInMesh(returned.mesh)
		?: mistakeInForms(returned)
		?: mistakeInWeights(given, returned, drawable)
}

/**
 * Checks that all input vertices remain first and in their original order.  Glue bindings and authored cages reference
 * vertices by index; UVs are used to verify identity because modifiers may move positions.
 *
 * @param DrawableMesh given    The input mesh.
 * @param DrawableMesh returned The returned mesh.
 * @return String? Description of the violation, or null when valid.
 */
private fun mistakeInVertices(given: DrawableMesh, returned: DrawableMesh): String? =
	when {
		returned.vertexCount < given.vertexCount -> "${returned.vertexCount} vertices returned for ${given.vertexCount}"
		returned.uvs.size != returned.positions.size -> "${returned.uvs.size} texture coordinates for ${returned.positions.size} positions"
		given.uvs.indices.any { componentIndex -> returned.uvs[componentIndex] != given.uvs[componentIndex] } -> "the vertices given do not come first, in their order"
		else -> null
	}

/**
 * Checks that [midpointEnds] contains two preceding vertex indices (or [NOT_A_MIDPOINT] pairs) per added vertex.
 *
 * @param Int      givenCount    Input vertex count.
 * @param Int      returnedCount Output vertex count.
 * @param IntArray midpointEnds  Endpoint pairs, as in [ModifierResult.Modified.midpointEnds].
 * @return String? Description of the violation, or null when valid.
 */
private fun mistakeInMidpoints(givenCount: Int, returnedCount: Int, midpointEnds: IntArray): String? {
	val addedCount = returnedCount - givenCount

	if (midpointEnds.isEmpty()) {
		return null
	}

	if (midpointEnds.size != addedCount * 2) {
		return "${midpointEnds.size} midpoint ends for $addedCount added vertices"
	}

	val isValid =
		(0 until addedCount).all { added ->
			val first = midpointEnds[added * 2]
			val second = midpointEnds[added * 2 + 1]
			val earlier = 0 until givenCount + added

			(first in earlier && second in earlier) || (first == NOT_A_MIDPOINT && second == NOT_A_MIDPOINT)
		}

	return if (isValid) null else "a midpoint's ends do not come before it"
}

/**
 * Checks structural validity of the mesh arrays (triangle indices, loose edges, and finite coordinates).
 *
 * @param DrawableMesh mesh The returned mesh.
 * @return String? Description of the violation, or null when valid.
 */
private fun mistakeInMesh(mesh: DrawableMesh): String? {
	val vertices = 0 until mesh.vertexCount

	return when {
		mesh.indices.size % 3 != 0 -> "${mesh.indices.size} triangle corners do not make whole triangles"
		!mesh.indices.all { vertexIndex -> vertexIndex in vertices } -> "a triangle names a vertex that is not there"
		!mesh.looseEdges.all { vertexIndex -> vertexIndex in vertices } -> "a loose edge names a vertex that is not there"
		!mesh.positions.allFinite() || !mesh.localPositions.allFinite() || !mesh.defaultPositions.allFinite() -> "a position is not a finite number"
		!mesh.uvs.allFinite() -> "a texture coordinate is not a finite number"
		else -> null
	}
}

/**
 * Checks that every keyform and blend shape provides one finite offset per vertex.
 *
 * @param DrawableGeometry geometry The returned geometry.
 * @return String? Description of the violation, or null when valid.
 */
private fun mistakeInForms(geometry: DrawableGeometry): String? {
	val componentCount = geometry.mesh.positions.size
	val keyformDeltas = geometry.geometryGrid?.cells.orEmpty().map { cell -> cell.form.positionDeltas }
	val blendShapeDeltas = geometry.blendShapes.flatMap { binding -> binding.forms.mapNotNull { form -> form?.positionDeltas } }

	return when {
		geometry.blendShapes.any { binding -> binding.forms.size != binding.keys.size } -> "a blend shape's forms do not match its keys"
		keyformDeltas.any { deltas -> deltas.size != componentCount } -> "a keyform does not have one offset per vertex"
		blendShapeDeltas.any { deltas -> deltas.size != componentCount } -> "a blend shape does not have one offset per vertex"
		!keyformDeltas.all { deltas -> deltas.allFinite() } -> "a keyform's offset is not a finite number"
		!blendShapeDeltas.all { deltas -> deltas.allFinite() } -> "a blend shape's offset is not a finite number"
		else -> null
	}
}

/**
 * Checks that skin weights are valid.  Pre-existing problems present in [given] are ignored.
 *
 * @param DrawableGeometry given    The input geometry.
 * @param DrawableGeometry returned The returned geometry.
 * @param Drawable         drawable The owning drawable.
 * @return String? Description of the violation, or null when valid.
 */
private fun mistakeInWeights(given: DrawableGeometry, returned: DrawableGeometry, drawable: Drawable): String? {
	val problem = drawable.withGeometry(returned).skinProblems().firstOrNull() ?: return null

	return if (drawable.withGeometry(given).skinProblems().isEmpty()) "the weights are not valid: $problem" else null
}

/**
 * Returns whether every element is finite.
 *
 * @return Boolean True when all elements are finite.
 */
private fun FloatArray.allFinite(): Boolean = all { value -> value.isFinite() }