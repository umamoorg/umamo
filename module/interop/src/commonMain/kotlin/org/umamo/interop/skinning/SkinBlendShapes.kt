package org.umamo.interop.skinning

import org.umamo.runtime.eval.colorAt
import org.umamo.runtime.eval.meshGridDefaultDeltas
import org.umamo.runtime.eval.scalarAt
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.math.abs
import kotlin.math.max

/*
 * A skinned drawable's blend shapes on the meshes a file holds it as (CMO3 §3 Skinning Chains).  A shape does two
 * things.  It moves what the drawable's parent places, which the parent's segment carries with the drawable's own
 * base and keyforms.  And it changes how the whole drawable is seen, its draw order, opacity, and colors, which
 * every mesh that draws a piece of the drawable has to carry, or that piece stays as it was while the rest fades.
 */

/**
 * How many float steps a shape's position may stand from where its mesh's keys rest a vertex and still move nothing.
 * A file holds a form's positions whole, so a delta read back from one can differ in its last bits from the delta
 * that was written.
 */
private const val UNMOVED_ULPS = 4f

/**
 * Each parameter's default value, the pose a blend shape's deltas are measured at.
 *
 * @param PuppetModel puppet The puppet.
 * @return Function The default by parameter id; 0 for a parameter the puppet does not hold.
 */
internal fun defaultValuesOf(puppet: PuppetModel): (ParameterId) -> Float {
	val defaultById = puppet.parameters.associate { parameter -> parameter.id to parameter.default }

	return { parameterId -> defaultById[parameterId] ?: 0f }
}

/**
 * Where a mesh's own keys have its vertices at the default pose, as deltas from its base: the positions a blend shape
 * on the mesh holds when it moves nothing.
 *
 * @param KeyformGrid<MeshDeltaForm>? grid            The mesh's keyform grid.
 * @param Int                         coordinateCount Two per vertex of the mesh.
 * @param Function                    defaultValue    Default value per parameter id.
 * @return FloatArray The deltas, all zero for a mesh with no keys or one the default pose is outside of.
 */
internal fun restingDeltasOf(grid: KeyformGrid<MeshDeltaForm>?, coordinateCount: Int, defaultValue: (ParameterId) -> Float): FloatArray =
	meshGridDefaultDeltas(grid, defaultValue)?.takeIf { deltas -> deltas.size == coordinateCount } ?: FloatArray(coordinateCount)

/**
 * What of a skinned drawable's blend shapes a segment under one of its deformers carries: each shape that changes how
 * the drawable is seen, with its draw order, opacity, and colors as the drawable's own shape has them, over positions
 * that leave the segment's vertices where its keys rest them.  A shape that only moves vertices is not carried: it
 * moves what the parent places, and a deformer's segment holds where the deformer puts its vertices.
 *
 * A shape is seen when a form of it differs from what the drawable shows at the default pose, which is what an
 * evaluation measures a form from.
 *
 * @param Drawable   drawable      The skinned drawable.
 * @param FloatArray restingDeltas Where the segment's keys rest its vertices ([restingDeltasOf]).
 * @param Function   defaultValue  Default value per parameter id.
 * @return List<BlendShapeBinding<MeshForm>> The shapes, in the drawable's order.
 */
internal fun seenBlendShapesOf(drawable: Drawable, restingDeltas: FloatArray, defaultValue: (ParameterId) -> Float): List<BlendShapeBinding<MeshForm>> {
	if (drawable.blendShapes.isEmpty()) {
		return emptyList()
	}

	val drawOrder = drawable.channelGrids.scalarAt(FormChannel.DRAW_ORDER, drawable.drawOrder, defaultValue)
	val opacity = drawable.channelGrids.scalarAt(FormChannel.OPACITY, drawable.opacity, defaultValue)
	val multiplyColor = drawable.channelGrids.colorAt(FormChannel.MULTIPLY_COLOR, drawable.multiplyColor, defaultValue)
	val screenColor = drawable.channelGrids.colorAt(FormChannel.SCREEN_COLOR, drawable.screenColor, defaultValue)

	/**
	 * Whether a form shows the drawable otherwise than the default pose does.
	 *
	 * @param MeshForm form The form.
	 * @return Boolean True when it does.
	 */
	fun isSeen(form: MeshForm): Boolean = form.drawOrder != drawOrder || form.opacity != opacity || form.multiplyColor != multiplyColor || form.screenColor != screenColor

	return drawable.blendShapes
		.filter { binding -> binding.forms.any { form -> form != null && isSeen(form) } }
		.map { binding -> binding.copy(forms = binding.forms.map { form -> form?.let { held -> MeshForm(restingDeltas.copyOf(), held.drawOrder, held.opacity, held.multiplyColor, held.screenColor) } }) }
}

/**
 * Whether a segment's blend shapes are what [seenBlendShapesOf] gives it for a drawable: the same shapes on the same
 * keys, showing the same, and moving none of the segment's vertices.
 *
 * @param Drawable segment      The segment.
 * @param Drawable drawable     The drawable the segment is a piece of, as it is seen.
 * @param Function defaultValue Default value per parameter id.
 * @return Boolean True when they are.
 */
internal fun carriesTheSeenShapesOf(segment: Drawable, drawable: Drawable, defaultValue: (ParameterId) -> Float): Boolean {
	val base = segment.mesh?.localPositions ?: return segment.blendShapes.isEmpty()
	val expected = seenBlendShapesOf(drawable, restingDeltasOf(segment.geometryGrid, base.size, defaultValue), defaultValue)

	return expected.size == segment.blendShapes.size && expected.indices.all { shapeIndex -> isTheSameSeenShape(expected[shapeIndex], segment.blendShapes[shapeIndex], base) }
}

/**
 * Whether a shape a segment holds is the one expected of it.
 *
 * @param BlendShapeBinding<MeshForm> expected The shape expected.
 * @param BlendShapeBinding<MeshForm> held     The shape the segment holds.
 * @param FloatArray                  base     The segment's base positions.
 * @return Boolean True when the two are keyed alike, show the same, and rest the segment's vertices at one place.
 */
private fun isTheSameSeenShape(expected: BlendShapeBinding<MeshForm>, held: BlendShapeBinding<MeshForm>, base: FloatArray): Boolean {
	if (expected.parameterId != held.parameterId || !expected.keys.contentEquals(held.keys) || expected.neutralIndex != held.neutralIndex || expected.limits != held.limits || expected.forms.size != held.forms.size) {
		return false
	}

	return expected.forms.indices.all { formIndex ->
		val expectedForm = expected.forms[formIndex]
		val heldForm = held.forms[formIndex]

		if (expectedForm == null || heldForm == null) {
			expectedForm == null && heldForm == null
		} else {
			expectedForm.drawOrder == heldForm.drawOrder &&
				expectedForm.opacity == heldForm.opacity &&
				expectedForm.multiplyColor == heldForm.multiplyColor &&
				expectedForm.screenColor == heldForm.screenColor &&
				restAtOnePlace(base, expectedForm.positionDeltas, heldForm.positionDeltas)
		}
	}
}

/**
 * Whether two sets of deltas put a mesh's vertices at one place, to within [UNMOVED_ULPS].
 *
 * @param FloatArray base   The mesh's base positions.
 * @param FloatArray first  One set of deltas.
 * @param FloatArray second The other.
 * @return Boolean True when every coordinate agrees.
 */
private fun restAtOnePlace(base: FloatArray, first: FloatArray, second: FloatArray): Boolean {
	if (first.size != base.size || second.size != base.size) {
		return false
	}

	return base.indices.all { componentIndex ->
		val firstPlace = base[componentIndex] + first[componentIndex]
		val secondPlace = base[componentIndex] + second[componentIndex]

		abs(firstPlace - secondPlace) <= UNMOVED_ULPS * floatStepAt(max(abs(firstPlace), abs(secondPlace)))
	}
}

/**
 * The step from a float to the next one above it: the unit a position read back from a file can be off by.
 *
 * @param Float magnitude The float, zero or more.
 * @return Float The step.
 */
private fun floatStepAt(magnitude: Float): Float = Float.fromBits(magnitude.toRawBits() + 1) - magnitude

/**
 * These blend shapes with every form's positions at the mesh's base, so each moves nothing on a mesh with no keys.
 *
 * @return List<BlendShapeBinding<MeshForm>> The shapes, showing as they did.
 */
internal fun List<BlendShapeBinding<MeshForm>>.movingNothing(): List<BlendShapeBinding<MeshForm>> =
	map { binding -> binding.copy(forms = binding.forms.map { form -> form?.let { held -> MeshForm(FloatArray(held.positionDeltas.size), held.drawOrder, held.opacity, held.multiplyColor, held.screenColor) } }) }