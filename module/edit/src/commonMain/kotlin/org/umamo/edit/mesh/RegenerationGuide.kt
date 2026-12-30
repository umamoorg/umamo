package org.umamo.edit.mesh

import org.umamo.geometry.triangulation.refine.PiecewiseLinearGuide
import org.umamo.geometry.triangulation.refine.areaScaleOf
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel

/*
 * Builds the PiecewiseLinearGuide that preserves a drawable's rig during mesh regeneration:
 * rest-pose world positions, keyform-space base, and deformed keyform/blend-shape forms, each scaled
 * back into art pixels.  Deformed forms reuse the base's scale so squashed keyforms do not amplify
 * error.
 */

/**
 * Builds the deformation guide that preserves a drawable's rig during regeneration, or null if the
 * drawable has no matching mesh or no field with positive area.
 *
 * @param RegenerationInput.Ready input              The input the mesh is generated for, read off this model.
 * @param FloatArray?             restWorldPositions The drawable's world positions in the rest pose, one pair per old vertex, or null when it has none.
 * @return PiecewiseLinearGuide? The guide.
 */
fun PuppetModel.deformationGuideFor(input: RegenerationInput.Ready, restWorldPositions: FloatArray?): PiecewiseLinearGuide? {
	val drawable = drawables.firstOrNull { candidate -> candidate.id == input.drawableId } ?: return null
	val mesh = drawable.mesh ?: return null

	// A mesh of another size is another model's: the input no longer describes it.
	if (mesh.positions.size != input.oldVertexPoints.size) {
		return null
	}

	val points = input.oldVertexPoints
	val triangles = mesh.indices
	val fields = ArrayList<FloatArray>()
	val scales = ArrayList<Double>()

	if (restWorldPositions != null && restWorldPositions.size == mesh.positions.size) {
		addField(fields, scales, restWorldPositions, areaScaleOf(points, triangles, restWorldPositions))
	}

	val baseScale = areaScaleOf(points, triangles, mesh.localPositions)

	if (baseScale > 0.0) {
		addField(fields, scales, mesh.localPositions, baseScale)

		for (cell in drawable.geometryGrid?.cells.orEmpty()) {
			addDeformedBase(fields, scales, mesh, cell.form.positionDeltas, baseScale)
		}

		for (binding in drawable.blendShapes) {
			for ((keyIndex, form) in binding.forms.withIndex()) {
				if (keyIndex != binding.neutralIndex && form != null) {
					addDeformedBase(fields, scales, mesh, form.positionDeltas, baseScale)
				}
			}
		}
	}

	if (fields.isEmpty()) {
		return null
	}

	val pinned = input.pinnedOldVertices.toHashSet()
	val candidates = input.referencedOldVertices.filter { vertex -> vertex !in pinned }.toIntArray()

	return PiecewiseLinearGuide(points, triangles, fields, scales.toDoubleArray(), candidates)
}

/**
 * Adds one field when its scale says it has area.
 *
 * @param MutableList<FloatArray> fields The fields so far.
 * @param MutableList<Double>     scales Their scales.
 * @param FloatArray              field  The field.
 * @param Double                  scale  Its units per art pixel.
 */
private fun addField(fields: MutableList<FloatArray>, scales: MutableList<Double>, field: FloatArray, scale: Double) {
	if (scale > 0.0 && scale.isFinite()) {
		fields.add(field)
		scales.add(scale)
	}
}

/**
 * Adds the keyform-space base moved by one form's deltas, at the base's scale; a form that moves nothing
 * is the base itself and adds nothing.
 *
 * @param MutableList<FloatArray> fields    The fields so far.
 * @param MutableList<Double>     scales    Their scales.
 * @param DrawableMesh            mesh      The old mesh.
 * @param FloatArray              deltas    The form's position deltas, one pair per old vertex.
 * @param Double                  baseScale The base's units per art pixel.
 */
private fun addDeformedBase(fields: MutableList<FloatArray>, scales: MutableList<Double>, mesh: DrawableMesh, deltas: FloatArray, baseScale: Double) {
	if (deltas.size != mesh.localPositions.size || deltas.all { delta -> delta == 0f }) {
		return
	}

	addField(fields, scales, FloatArray(deltas.size) { component -> mesh.localPositions[component] + deltas[component] }, baseScale)
}