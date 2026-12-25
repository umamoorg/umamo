package org.umamo.render.eval

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain

/*
 * What the oracle tests over skinned drawables share: the poses a skin is compared at, and how one segment of a
 * bake is set beside our positions for it.
 */

/** Where between a parameter's first and last key the in-between pose sits; off every corpus key. */
private const val BETWEEN_FRACTION = 0.37f

/**
 * Whether our positions for a segment are the runtime's: hidden on both sides, or drawn on both with a matching
 * position hash.
 *
 * @param FloatArray? world Our positions for the segment, or null when our eval hides it.
 * @param OracleEntry entry The runtime's dump of the segment.
 * @param OracleDump  dump  The dump, for the canvas transform.
 * @return Boolean True when the two agree.
 */
internal fun segmentAgreesWithOracle(world: FloatArray?, entry: OracleEntry, dump: OracleDump): Boolean {
	if (world == null) {
		return oracleNeverEvaluated(entry)
	}

	return !oracleNeverEvaluated(entry) && oracleCloseEnough(oracleTransformedHash(world, dump.originX, -dump.originY, dump.pixelsPerUnit), entry.vposH)
}

/**
 * The poses a puppet's skinned drawables are compared at: the default, then every parameter that drives a skin at
 * its first key, its last, and between the two.
 *
 * A skin is driven by what keys its influences' deformers, each with the deformers above it, and by what keys its
 * influences' own offsets.
 *
 * @param PuppetModel            puppet          The puppet with its skins.
 * @param Collection<DrawableId> skinnedIds      Its skinned drawables.
 * @param Set<ParameterId>       bakedParameters The parameters the posed bake holds, which are the ones a pose may name.
 * @return List<Map<ParameterId, Float>> The poses, the default first.
 */
internal fun skinOraclePoses(puppet: PuppetModel, skinnedIds: Collection<DrawableId>, bakedParameters: Set<ParameterId>): List<Map<ParameterId, Float>> {
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }
	val keysByParameter = LinkedHashMap<ParameterId, Pair<Float, Float>>()

	/**
	 * Widens each of the axes' parameters to cover the axis's keys.
	 *
	 * @param List<KeyformAxis> axes The axes.
	 */
	fun cover(axes: List<KeyformAxis>) {
		for (axis in axes) {
			if (axis.keys.isEmpty() || axis.parameterId !in bakedParameters) {
				continue
			}

			val known = keysByParameter[axis.parameterId]
			val first = minOf(known?.first ?: axis.keys.first(), axis.keys.first())
			val last = maxOf(known?.second ?: axis.keys.last(), axis.keys.last())
			keysByParameter[axis.parameterId] = first to last
		}
	}

	for (skinnedId in skinnedIds) {
		for (influence in drawableById[skinnedId]?.skin?.influences.orEmpty()) {
			cover(influence.offsetGrid?.axes.orEmpty())

			for (deformer in puppet.deformerChain(influence.deformerId)) {
				when (deformer) {
					is Deformer.Rotation -> cover(deformer.geometryGrid?.axes.orEmpty())
					is Deformer.Warp -> cover(deformer.geometryGrid?.axes.orEmpty())
				}
			}
		}
	}

	return listOf(
		emptyMap(),
		keysByParameter.mapValues { (_, keys) -> keys.first },
		keysByParameter.mapValues { (_, keys) -> keys.second },
		keysByParameter.mapValues { (_, keys) -> keys.first + (keys.second - keys.first) * BETWEEN_FRACTION },
	)
}