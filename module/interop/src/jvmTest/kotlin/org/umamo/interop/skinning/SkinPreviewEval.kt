package org.umamo.interop.skinning

import org.umamo.render.eval.parentSpaceAt
import org.umamo.runtime.eval.gridCorners
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import kotlin.random.Random

/*
 * A skinned mesh's eval, run over a lifted skin alone: each slot's rest position plus its keyed offset,
 * mapped through its influence's whole deformer chain, then blended by weight,
 * `world(v) = Σ wᵢ · Dᵢ(restᵢ(v) + offsetᵢ(v))`.  It reads no segment and no glue, so agreeing with the
 * evaluator's result over the segments and glue is evidence the lift kept everything the preview needs.
 */

/**
 * Evaluates a skin at a pose.
 *
 * @param LiftedSkin skin The skin.
 * @param PuppetModel puppet The puppet its influences live in.
 * @param Map pose Parameter values; the rest take their defaults.
 * @return FloatArray World positions per merged vertex, interleaved, Y negated as the renderer's are; NaN
 *   where an influence the vertex needs is hidden at the pose.
 */
fun evaluateSkin(skin: LiftedSkin, puppet: PuppetModel, pose: Map<ParameterId, Float>): FloatArray {
	val defaults = puppet.parameters.associate { parameter -> parameter.id to parameter.default }
	val paramValue = { parameterId: ParameterId -> pose[parameterId] ?: defaults[parameterId] ?: 0f }
	val worldByInfluence =
		skin.influences.indices.map { influence ->
			val mapping = parentSpaceAt(puppet, skin.influences[influence], pose) ?: return@map null
			val local = skin.restByInfluence[influence].copyOf()
			val grid = skin.offsetsByInfluence[influence]

			if (grid != null) {
				val corners = gridCorners(grid, paramValue) ?: return@map null

				// The order the evaluator blends in, so a slot's local position is the segment's own, bit for bit.
				for (corner in corners) {
					val deltas = grid.cellsByLinearIndex[corner.linearIndex]?.form?.positionDeltas ?: continue

					for (coordIndex in local.indices) {
						local[coordIndex] += corner.weight * deltas[coordIndex]
					}
				}
			}

			mapping.localToWorld(local)
		}
	val world = FloatArray(skin.vertexCount * 2) { Float.NaN }

	for (vertexIndex in 0 until skin.vertexCount) {
		val firstWorld = worldByInfluence[skin.slotInfluence[vertexIndex * 2]] ?: continue
		val firstWeight = skin.slotWeight[vertexIndex * 2]
		val second = skin.slotInfluence[vertexIndex * 2 + 1]

		if (second < 0) {
			world[vertexIndex * 2] = firstWeight * firstWorld[vertexIndex * 2]
			world[vertexIndex * 2 + 1] = firstWeight * firstWorld[vertexIndex * 2 + 1]

			continue
		}

		val secondWorld = worldByInfluence[second] ?: continue
		val secondWeight = skin.slotWeight[vertexIndex * 2 + 1]
		world[vertexIndex * 2] = firstWeight * firstWorld[vertexIndex * 2] + secondWeight * secondWorld[vertexIndex * 2]
		world[vertexIndex * 2 + 1] = firstWeight * firstWorld[vertexIndex * 2 + 1] + secondWeight * secondWorld[vertexIndex * 2 + 1]
	}

	return world
}

/**
 * The parameters that move a set of drawables: every axis of their own grids and blend shapes, and of
 * every deformer above them.
 *
 * @param PuppetModel puppet The puppet.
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
 * @param PuppetModel puppet The puppet.
 * @param Map drivingKeys Each driving parameter's keys.
 * @param Int randomPoseCount The random poses to add.
 * @param Int seed The random seed.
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