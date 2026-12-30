package org.umamo.render

import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.render.eval.DeformedGeometry
import org.umamo.render.eval.DrawableSpaceResolver
import org.umamo.render.eval.canvasToWorld
import org.umamo.render.eval.worldToCanvas
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.math.max
import kotlin.math.min

/** Center of the normalized [0, 1] lattice, used as the warp inverse seed. */
private const val LATTICE_CENTRE: Float = 0.5f

/**
 * Derives each drawable's canvas-space editable mesh (`DrawableMesh.positions`) from its default-pose
 * geometry, leaving `localPositions` and keyform deltas unchanged.  Finishes MOC3 imports, which store
 * only parent-space keyforms.
 *
 * @param PuppetModel model Imported model whose canvas meshes may still equal their bases.
 * @return PuppetModel Model with canvas-space editable meshes (hidden drawables keep their bases).
 */
fun restMeshesToCanvasSpace(model: PuppetModel): PuppetModel {
	// Glue is excluded: the weld is a render-time effect, not rest geometry.
	val preGlueModel = model.copy(glues = emptyList())
	val evaluator = CpuDeformationEvaluator()
	val defaultPose = evaluator.evaluate(preGlueModel, emptyMap())

	// Retry drawables missing from the raw default pose with parameters clamped to their key ranges.
	val fallback = defaultPoseFallbackFor(model, defaultPose)
	val clampedPose = fallback?.let { rescue -> evaluator.evaluate(preGlueModel, rescue.clampedDefaults) }

	val drawables =
		model.drawables.map { drawable ->
			val mesh = drawable.mesh ?: return@map drawable
			val worldPositions =
				defaultPose.worldPositions[drawable.id]
					?: clampedPose?.worldPositions?.get(drawable.id)
					?: return@map drawable

			if (worldPositions.size != mesh.positions.size) {
				return@map drawable
			}

			val canvas = worldToCanvas(worldPositions)

			// Keep the shared array when the drawable's rest shape already matches its base.
			if (canvas.contentEquals(mesh.positions)) {
				return@map drawable
			}

			drawable.copy(mesh = mesh.withPositions(canvas, mesh.localPositions, mesh.defaultPositions))
		}

	return model.copy(drawables = drawables)
}

/**
 * Drawables absent from the raw default pose, paired with the clamped fallback pose used to evaluate them.
 *
 * @property Set<DrawableId>         hiddenIds       Meshed drawables hidden at the raw default pose.
 * @property Map<ParameterId, Float> clampedDefaults Clamped parameter values for evaluating those drawables.
 */
private class DefaultPoseFallback(
	val hiddenIds: Set<DrawableId>,
	val clampedDefaults: Map<ParameterId, Float>,
)

/**
 * Finds drawables hidden at the raw default pose and computes their clamped fallback pose.
 * Both [restMeshesToCanvasSpace] and [canvasToParentSpaceFor] share this so forward and inverse passes agree.
 *
 * @param PuppetModel      model       Model being converted.
 * @param DeformedGeometry defaultPose Evaluation at the raw default parameters.
 * @return DefaultPoseFallback? Hidden drawables and their fallback pose, or null if none are hidden.
 */
private fun defaultPoseFallbackFor(model: PuppetModel, defaultPose: DeformedGeometry): DefaultPoseFallback? {
	val hiddenAtDefault =
		model.drawables.filter { drawable ->
			drawable.mesh != null && defaultPose.worldPositions[drawable.id] == null
		}.map { drawable -> drawable.id }

	if (hiddenAtDefault.isEmpty()) {
		return null
	}

	return DefaultPoseFallback(hiddenAtDefault.toSet(), clampedDefaultsFor(model, hiddenAtDefault))
}

/**
 * Returns a function inverting canvas-space positions back to parent-deformer space using the same pose
 * [restMeshesToCanvasSpace] used for the forward pass.
 *
 * @param PuppetModel puppet The rig.
 * @return Function2 Drawable id and interleaved canvas positions to parent-space positions, or null if uninvertible.
 */
fun canvasToParentSpaceFor(puppet: PuppetModel): (DrawableId, FloatArray) -> FloatArray? =
	canvasToParentSpaceFor(puppet, DrawableSpaceResolver(puppet, emptyMap()), anyHiddenAtDefault = true)

/**
 * Variant of [canvasToParentSpaceFor] reusing an existing neutral-pose [DrawableSpaceResolver].
 * Setting [anyHiddenAtDefault] to false skips the whole-model fallback evaluation.
 *
 * @param PuppetModel           puppet             The rig.
 * @param DrawableSpaceResolver neutralSpaces      Deformer chains at the neutral pose.
 * @param Boolean               anyHiddenAtDefault True if any queried drawable may be hidden at the neutral pose.
 * @return Function2 Drawable id and interleaved canvas positions to parent-space positions, or null if uninvertible.
 */
fun canvasToParentSpaceFor(puppet: PuppetModel, neutralSpaces: DrawableSpaceResolver, anyHiddenAtDefault: Boolean): (DrawableId, FloatArray) -> FloatArray? {
	// Resolve the fallback pose once per seam rather than per drawable.
	val fallback =
		if (anyHiddenAtDefault) {
			val preGlueModel = puppet.copy(glues = emptyList())
			defaultPoseFallbackFor(puppet, CpuDeformationEvaluator().evaluate(preGlueModel, emptyMap()))
		} else {
			null
		}
	// Share one clamped resolver across all hidden drawables.
	val clampedSpaces = fallback?.let { DrawableSpaceResolver(puppet, it.clampedDefaults) }

	return { drawableId, positions ->
		val spaces =
			if (fallback != null && clampedSpaces != null && drawableId in fallback.hiddenIds) {
				clampedSpaces
			} else {
				neutralSpaces
			}
		spaces.mapping(drawableId)?.let { mapping ->
			val world = canvasToWorld(positions)
			// Seed the warp inverse at the lattice center so Newton starts within [0, 1] UV space.
			val seed = FloatArray(positions.size) { LATTICE_CENTRE }
			mapping.worldToLocal(world, seed, positions.indices.step(2).map { index -> index / 2 }.toSet())
		}
	}
}

/**
 * Computes a clamped pose for [hiddenIds] by intersecting the key ranges of every parameter driving their
 * grids or ancestor deformer grids.  On an empty intersection, the lower bound wins.
 *
 * @param PuppetModel      model     Imported model.
 * @param List<DrawableId> hiddenIds Drawables absent from the raw default pose.
 * @return Map<ParameterId, Float> Clamped values for the involved parameters.
 */
private fun clampedDefaultsFor(model: PuppetModel, hiddenIds: List<DrawableId>): Map<ParameterId, Float> {
	val drawableById = model.drawables.associateBy { it.id }
	val deformerById = model.deformers.associateBy { it.id }
	val lowerByParameter = HashMap<ParameterId, Float>()
	val upperByParameter = HashMap<ParameterId, Float>()

	/**
	 * Narrows each parameter's shared key range to what a grid's axes cover.
	 *
	 * @param KeyformGrid<*>? grid The grid whose axes to take in, or null.
	 */
	fun addAxes(grid: KeyformGrid<*>?) {
		for (axis in grid?.axes.orEmpty()) {
			if (axis.keys.isEmpty()) {
				continue
			}

			val firstKey = axis.keys.first()
			val lastKey = axis.keys.last()
			lowerByParameter[axis.parameterId] = max(lowerByParameter[axis.parameterId] ?: firstKey, firstKey)
			upperByParameter[axis.parameterId] = min(upperByParameter[axis.parameterId] ?: lastKey, lastKey)
		}
	}

	for (drawableId in hiddenIds) {
		val drawable = drawableById[drawableId] ?: continue
		addAxes(drawable.geometryGrid)
		var parentId = drawable.parentDeformerId
		var chainSteps = 0

		while (parentId != null && chainSteps <= model.deformers.size) {
			val deformer = deformerById[parentId] ?: break

			// Include both geometry and channel tracks because channel-only deformers still constrain range.
			when (deformer) {
				is Deformer.Warp -> addAxes(deformer.geometryGrid)
				is Deformer.Rotation -> addAxes(deformer.geometryGrid)
			}

			deformer.channelGrids.gridsByChannel.values.forEach { track: KeyformGrid<*> -> addAxes(track) }
			parentId = deformer.parent
			chainSteps++
		}
	}

	val defaultByParameter = model.parameters.associate { parameter -> parameter.id to parameter.default }

	return buildMap {
		for ((parameterId, lowerBound) in lowerByParameter) {
			val upperBound = upperByParameter[parameterId] ?: lowerBound
			val defaultValue = defaultByParameter[parameterId] ?: 0f
			val clampedValue = if (lowerBound <= upperBound) defaultValue.coerceIn(lowerBound, upperBound) else lowerBound
			put(parameterId, clampedValue)
		}
	}
}