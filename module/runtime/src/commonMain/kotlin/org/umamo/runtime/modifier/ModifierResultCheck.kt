package org.umamo.runtime.modifier

import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.skinProblems
import org.umamo.runtime.model.withGeometry

/**
 * What is wrong with the geometry a modifier kind returned, so that a faulty kind leaves a mesh alone and never breaks
 * the evaluation, the renderer, or an export.
 *
 * @param DrawableGeometry given    The geometry the kind was given.
 * @param DrawableGeometry returned The geometry it returned.
 * @param Drawable         drawable The drawable the geometry belongs to.
 * @return String? The first mistake found, for the log, or null when there is none.
 */
internal fun mistakeInResult(given: DrawableGeometry, returned: DrawableGeometry, drawable: Drawable): String? =
	mistakeInVertices(given.mesh, returned.mesh)
		?: mistakeInMesh(returned.mesh)
		?: mistakeInForms(returned)
		?: mistakeInWeights(given, returned, drawable)

/**
 * Whether the vertices of the given mesh are still there, first and in the same order.  Glue, and the cage the rigger
 * edits, name vertices by index.  Texture coordinates tell them apart, since a modifier may move a vertex.
 *
 * @param DrawableMesh given    The mesh the kind was given.
 * @param DrawableMesh returned The mesh it returned.
 * @return String? The mistake, or null.
 */
private fun mistakeInVertices(given: DrawableMesh, returned: DrawableMesh): String? =
	when {
		returned.vertexCount < given.vertexCount -> "${returned.vertexCount} vertices returned for ${given.vertexCount}"
		returned.uvs.size != returned.positions.size -> "${returned.uvs.size} texture coordinates for ${returned.positions.size} positions"
		given.uvs.indices.any { componentIndex -> returned.uvs[componentIndex] != given.uvs[componentIndex] } -> "the vertices given do not come first, in their order"
		else -> null
	}

/**
 * Whether the mesh's own arrays make sense.
 *
 * @param DrawableMesh mesh The returned mesh.
 * @return String? The mistake, or null.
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
 * Whether every keyform and blend shape has one finite offset per vertex.
 *
 * @param DrawableGeometry geometry The returned geometry.
 * @return String? The mistake, or null.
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
 * Whether the weights are valid.  Weights that were not valid when the kind was given them are not its mistake.
 *
 * @param DrawableGeometry given    The geometry the kind was given.
 * @param DrawableGeometry returned The geometry it returned.
 * @param Drawable         drawable The drawable the geometry belongs to.
 * @return String? The mistake, or null.
 */
private fun mistakeInWeights(given: DrawableGeometry, returned: DrawableGeometry, drawable: Drawable): String? {
	val problem = drawable.withGeometry(returned).skinProblems().firstOrNull() ?: return null

	return if (drawable.withGeometry(given).skinProblems().isEmpty()) "the weights are not valid: $problem" else null
}

/**
 * Whether every value is a finite number.
 *
 * @return Boolean True when each is.
 */
private fun FloatArray.allFinite(): Boolean = all { value -> value.isFinite() }