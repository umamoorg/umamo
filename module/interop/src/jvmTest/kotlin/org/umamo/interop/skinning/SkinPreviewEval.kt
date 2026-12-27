package org.umamo.interop.skinning

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import kotlin.random.Random

/*
 * The poses the skinning probes compare at: every key that moves a chain, and a few seeded random poses between.
 */

/**
 * The parameters that move a set of drawables: every axis of their own grids and blend shapes, and of
 * every deformer above them.
 *
 * @param PuppetModel            puppet      The puppet.
 * @param Collection<DrawableId> drawableIds The drawables.
 * @return Map<ParameterId, Set<Float>> Each driving parameter's keys across those grids.
 */
fun drivingKeys(puppet: PuppetModel, drawableIds: Collection<DrawableId>): Map<ParameterId, Set<Float>> {
	val keys = HashMap<ParameterId, MutableSet<Float>>()

	/**
	 * Adds a grid's axes.
	 *
	 * @param KeyformGrid? grid The grid.
	 */
	fun addGrid(grid: KeyformGrid<*>?) {
		for (axis in grid?.axes.orEmpty()) {
			keys.getOrPut(axis.parameterId) { mutableSetOf() }.addAll(axis.keys.asList())
		}
	}

	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }

	for (drawableId in drawableIds) {
		val drawable = drawableById[drawableId] ?: continue
		addGrid(drawable.geometryGrid)
		drawable.channelGrids.gridsByChannel.values.forEach(::addGrid)

		for (binding in drawable.blendShapes) {
			keys.getOrPut(binding.parameterId) { mutableSetOf() }.addAll(binding.keys.asList())
		}

		for (deformer in drawable.parentDeformerId?.let(puppet::deformerChain).orEmpty()) {
			deformer.channelGrids.gridsByChannel.values.forEach(::addGrid)

			when (deformer) {
				is Deformer.Warp -> {
					addGrid(deformer.geometryGrid)
					deformer.blendShapes.forEach { binding -> keys.getOrPut(binding.parameterId) { mutableSetOf() }.addAll(binding.keys.asList()) }
				}

				is Deformer.Rotation -> {
					addGrid(deformer.geometryGrid)
					deformer.blendShapes.forEach { binding -> keys.getOrPut(binding.parameterId) { mutableSetOf() }.addAll(binding.keys.asList()) }
				}
			}
		}
	}

	return keys
}

/**
 * The poses a parity check samples: the defaults; each driving parameter alone at each of its keys and at
 * each midpoint between them; and seeded random poses over every driving parameter.  Values are clamped
 * into each parameter's range, so the evaluator reads them as given.
 *
 * @param PuppetModel puppet          The puppet.
 * @param Map         drivingKeys     Each driving parameter's keys.
 * @param Int         randomPoseCount The random poses to add.
 * @param Int         seed            The random seed.
 * @return List<Map<ParameterId, Float>> The poses, the defaults first.
 */
fun probePoses(puppet: PuppetModel, drivingKeys: Map<ParameterId, Set<Float>>, randomPoseCount: Int, seed: Int): List<Map<ParameterId, Float>> {
	val parameterById = puppet.parameters.associateBy { parameter -> parameter.id }
	val poses = LinkedHashSet<Map<ParameterId, Float>>()
	poses.add(emptyMap())

	for ((parameterId, keys) in drivingKeys.entries.sortedBy { (parameterId, _) -> parameterId.raw }) {
		val parameter = parameterById[parameterId] ?: continue
		val sorted = keys.map { key -> key.coerceIn(parameter.min, parameter.max) }.distinct().sorted()
		val midpoints = sorted.zipWithNext { lower, upper -> (lower + upper) / 2f }

		for (value in sorted + midpoints) {
			poses.add(mapOf(parameterId to value))
		}
	}

	val random = Random(seed)
	val driving = drivingKeys.keys.mapNotNull(parameterById::get).sortedBy { parameter -> parameter.id.raw }

	repeat(randomPoseCount) {
		poses.add(driving.associate { parameter -> parameter.id to parameter.min + random.nextFloat() * (parameter.max - parameter.min) })
	}

	return poses.toList()
}