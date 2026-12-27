package org.umamo.ui.workspace.spaces.parameters

import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.eval.allAxes
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel

/*
 * The object -> parameters relation behind the "show only the selected object's parameters" filter.  A
 * parameter affects an object when it is an axis of a keyform grid that deforms it.  Because a drawable is
 * usually deformed by its parent deformer chain rather than keyed directly, the EFFECTIVE set unions the
 * object's own axes with every ancestor deformer's axes (and, for a part, its member drawables' effective
 * sets; for a skinned drawable, also the deformers its skin weights it to).  Compose-free so it can be
 * unit-tested; every axis references one parameter by KeyformAxis.parameterId.
 */

/**
 * The set of parameter ids that effectively drive [selection] in [puppet]: for each selected target, its own
 * keyform axes unioned with its ancestor deformers', and for a part, the effective set of every drawable it
 * contains as well.
 *
 * @param PuppetModel puppet    The loaded rig.
 * @param Selection   selection The current selection (drawables / deformers / parts).
 * @return Set<ParameterId> Every parameter that affects any selected object.
 */
internal fun effectiveParameterIds(puppet: PuppetModel, selection: Selection): Set<ParameterId> {
	if (selection.isEmpty) {
		return emptySet()
	}

	val deformerById = puppet.deformers.associateBy { deformer -> deformer.id }
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }
	val partById = puppet.parts.associateBy { part -> part.id }
	val gluesByMesh = puppet.gluesByMesh()
	val result = HashSet<ParameterId>()

	/**
	 * Walks the deformer nesting from [startDeformerId] up through parents, adding each deformer's axes
	 * and blend-shape drivers.  A visited guard defends against a malformed cyclic parent chain.
	 *
	 * @param DeformerId? startDeformerId The deformer to start from, or null.
	 */
	fun addDeformerChainAxes(startDeformerId: DeformerId?) {
		val visited = HashSet<DeformerId>()
		var current = startDeformerId

		while (current != null && visited.add(current)) {
			val deformer = deformerById[current] ?: break
			deformer.keyformAxes().forEach { axis -> result.add(axis.parameterId) }
			deformer.blendShapeDrivers().forEach { parameterId -> result.add(parameterId) }
			current = deformer.parent
		}
	}

	/**
	 * A drawable's effective set: its own mesh keyform axes and blend-shape drivers, its whole parent
	 * deformer chain's axes, the chain and the keyed offsets of every deformer its skin weights it to, and
	 * the intensity tracks of every glue welding it - a weld visibly moves the drawable's vertices, so its
	 * driving parameter affects the drawable.
	 *
	 * @param Drawable drawable The drawable.
	 */
	fun addDrawableEffective(drawable: Drawable) {
		// Geometry AND channel tracks, so an opacity-only track still reports the parameter driving it.
		drawable.geometryGrid?.axes?.forEach { axis -> result.add(axis.parameterId) }
		drawable.channelGrids.allAxes().forEach { axis -> result.add(axis.parameterId) }
		drawable.blendShapes.forEach { binding -> result.add(binding.parameterId) }
		gluesByMesh[drawable.id]?.forEach { glue ->
			glue.channelGrids.allAxes().forEach { axis -> result.add(axis.parameterId) }
		}
		addDeformerChainAxes(drawable.parentDeformerId)
		drawable.skin?.influences?.forEach { influence ->
			influence.offsetGrid?.axes?.forEach { axis -> result.add(axis.parameterId) }
			addDeformerChainAxes(influence.deformerId)
		}
	}

	for (target in selection.targets) {
		when (target) {
			is SelectionTarget.Drawable -> {
				drawableById[target.id]?.let { drawable -> addDrawableEffective(drawable) }
			}

			// Start at the deformer itself so its own axes join its ancestors'.
			is SelectionTarget.Deformer -> {
				addDeformerChainAxes(target.id)
			}

			is SelectionTarget.Part -> {
				partById[target.id]?.let { part ->
					part.channelGrids.allAxes().forEach { axis -> result.add(axis.parameterId) }
					collectPartDrawables(part, partById).forEach { drawableId ->
						drawableById[drawableId]?.let { drawable -> addDrawableEffective(drawable) }
					}
				}
			}
		}
	}

	return result
}

/**
 * Every glue keyed by the meshes it welds, so a drawable's welds resolve without a per-drawable scan.
 *
 * @return Map<DrawableId, List<Glue>> The glues welding each drawable.
 */
private fun PuppetModel.gluesByMesh(): Map<DrawableId, List<Glue>> {
	val byMesh = HashMap<DrawableId, MutableList<Glue>>()

	for (glue in glues) {
		byMesh.getOrPut(glue.meshA) { ArrayList() }.add(glue)
		byMesh.getOrPut(glue.meshB) { ArrayList() }.add(glue)
	}

	return byMesh
}

/**
 * A parameter's key marks: the parameter values it is keyed at, split by source.  Grid keys come from
 * keyform-grid axes (rendered as circle points); blend keys come from blend-shape bindings (square
 * points).  Each list is sorted ascending and deduplicated.  A parameter with neither has no map entry.
 *
 * @property List gridKeys  The keyform-grid axis key values (circle points), sorted ascending.
 * @property List blendKeys The blend-shape binding key values (square points), sorted ascending.
 */
internal data class ParameterKeyMarks(
	val gridKeys: List<Float>,
	val blendKeys: List<Float>,
)

/**
 * The per-parameter key marks for this rig: for each parameter id keyed by any object, the sorted,
 * deduplicated parameter values it is keyed at, split into keyform-grid keys and blend-shape keys.  A
 * parameter absent from the result has no keys yet.
 *
 * @return Map<ParameterId, ParameterKeyMarks> Each keyed parameter's grid + blend key marks.
 */
internal fun PuppetModel.parameterKeyMarks(): Map<ParameterId, ParameterKeyMarks> {
	val gridKeysByParameter = HashMap<ParameterId, MutableSet<Float>>()
	val blendKeysByParameter = HashMap<ParameterId, MutableSet<Float>>()

	/**
	 * Adds a keyform axis's keys to the parameter's grid marks.
	 *
	 * @param ParameterId parameterId The parameter the keys sit on.
	 * @param FloatArray  keys        The key values.
	 */
	fun addGridKeys(parameterId: ParameterId, keys: FloatArray) {
		val values = gridKeysByParameter.getOrPut(parameterId) { sortedSetOf() }
		keys.forEach { keyValue -> values.add(keyValue) }
	}

	/**
	 * Adds a blend shape's keys to the parameter's blend marks.
	 *
	 * @param ParameterId parameterId The parameter the keys sit on.
	 * @param FloatArray  keys        The key values.
	 */
	fun addBlendKeys(parameterId: ParameterId, keys: FloatArray) {
		val values = blendKeysByParameter.getOrPut(parameterId) { sortedSetOf() }
		keys.forEach { keyValue -> values.add(keyValue) }
	}

	for (drawable in drawables) {
		drawable.geometryGrid?.axes?.forEach { axis -> addGridKeys(axis.parameterId, axis.keys) }
		drawable.channelGrids.allAxes().forEach { axis -> addGridKeys(axis.parameterId, axis.keys) }
		drawable.blendShapes.forEach { binding -> addBlendKeys(binding.parameterId, binding.keys) }
		drawable.skin?.influences?.forEach { influence -> influence.offsetGrid?.axes?.forEach { axis -> addGridKeys(axis.parameterId, axis.keys) } }
	}

	for (deformer in deformers) {
		deformer.keyformAxes().forEach { axis -> addGridKeys(axis.parameterId, axis.keys) }
		deformer.blendShapeBindingKeys().forEach { (parameterId, keys) -> addBlendKeys(parameterId, keys) }
	}

	for (part in parts) {
		part.channelGrids.allAxes().forEach { axis -> addGridKeys(axis.parameterId, axis.keys) }
	}

	// Glue intensity tracks key parameters like every other channel; without this walk a glue-only-keyed
	// parameter would show marks in the keyform sheet but none on its Parameters-panel slider.
	for (glue in glues) {
		glue.channelGrids.allAxes().forEach { axis -> addGridKeys(axis.parameterId, axis.keys) }
	}

	val keyedParameters = gridKeysByParameter.keys + blendKeysByParameter.keys

	return keyedParameters.associateWith { parameterId ->
		ParameterKeyMarks(
			gridKeys = gridKeysByParameter[parameterId]?.toList() ?: emptyList(),
			blendKeys = blendKeysByParameter[parameterId]?.toList() ?: emptyList(),
		)
	}
}

/**
 * This deformer's keyform axes (empty when it is unkeyed), regardless of kind.
 *
 * Unions the geometry grid's axes with every channel track's, so a deformer keyed only on opacity still
 * reports the parameter that drives it - otherwise an opacity-only track would be invisible to the
 * parameter panel and the keyform sheet.
 *
 * @return List<KeyformAxis> The geometry and channel axes.
 */
private fun Deformer.keyformAxes(): List<KeyformAxis> {
	val geometryAxes =
		when (this) {
			is Deformer.Warp -> geometryGrid?.axes ?: emptyList()
			is Deformer.Rotation -> geometryGrid?.axes ?: emptyList()
		}

	return geometryAxes + channelGrids.allAxes()
}

/**
 * This deformer's blend-shape bindings as (driving parameter, key values) pairs (empty when none).
 *
 * @return List<Pair<ParameterId, FloatArray>> Each binding's parameter and key values.
 */
private fun Deformer.blendShapeBindingKeys(): List<Pair<ParameterId, FloatArray>> =
	when (this) {
		is Deformer.Warp -> blendShapes.map { binding -> binding.parameterId to binding.keys }
		is Deformer.Rotation -> blendShapes.map { binding -> binding.parameterId to binding.keys }
	}

/**
 * The parameters driving this deformer's blend-shape bindings (empty when it has none).  Limit-curve
 * constraint parameters deliberately do NOT count as edges - a limit gates a binding's weight but
 * does not key the object itself.
 *
 * @return List<ParameterId> The driving parameters.
 */
private fun Deformer.blendShapeDrivers(): List<ParameterId> =
	when (this) {
		is Deformer.Warp -> blendShapes.map { binding -> binding.parameterId }
		is Deformer.Rotation -> blendShapes.map { binding -> binding.parameterId }
	}

/**
 * Every drawable id under [part]'s organizational subtree, descending into sub-parts.
 *
 * @param Part              part     The part whose subtree to walk.
 * @param Map<PartId, Part> partById Every part by id, to resolve sub-parts.
 * @return List<DrawableId> The drawables, in org-tree order.
 */
private fun collectPartDrawables(part: Part, partById: Map<PartId, Part>): List<DrawableId> {
	val result = ArrayList<DrawableId>()

	/**
	 * Adds the drawables in a child list and under its parts.
	 *
	 * @param List<OrgChild> children The child list to walk.
	 */
	fun walk(children: List<OrgChild>) {
		for (child in children) {
			when (child) {
				is OrgChild.Drawable -> result.add(child.id)
				is OrgChild.Part -> partById[child.id]?.let { subPart -> walk(subPart.children) }
			}
		}
	}
	walk(part.children)

	return result
}