package org.umamo.runtime.keyform

import org.umamo.runtime.eval.EPS_KEY
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderGroup

/*
 * Post-import compaction pass: reduces each channel track to the axes and keys it needs and lifts
 * constant tracks into their owner's static fields.
 *
 * Two invariants:
 *   - Geometry is never compacted: a toggle-part drawable may have identical geometry across an axis
 *     whose keys intentionally exclude the parameter default, and dropping it would change visibility.
 *   - Exact equality only: a key is dropped only when bit-equal to the blend of its neighbors
 *     (see KeyformGridCompaction).
 *
 * Deferred: three importer special cases (Cmo3Import's `takeIf { it.axes.isNotEmpty() }` on part tracks,
 * its PartComposite seed from the first form, and Moc3Import's zero-axis single-cell grid) remain in
 * place until verified individually against the corpus parity and C-core oracles.
 */

/**
 * One owner's channel tracks after compaction: the tracks that still vary, and the constants lifted out.
 *
 * @property ChannelGrids channelGrids The surviving tracks.
 * @property Map          constants    The channels that collapsed, and the value each holds everywhere.
 */
private class CompactedChannels(
	val channelGrids: ChannelGrids,
	val constants: Map<FormChannel, ChannelValue>,
)

/**
 * Compacts every track, separating the ones that collapsed to a constant from the ones that still vary.
 *
 * @param Function axisSpansRange Whether an axis's keys bracket its parameter's whole range - the
 *                                out-of-span gate compaction must preserve (see KeyformGridCompaction's file note).
 * @return CompactedChannels The surviving tracks plus the lifted constants.
 */
private fun ChannelGrids.compactedTracks(axisSpansRange: (KeyformAxis) -> Boolean): CompactedChannels {
	if (isEmpty) {
		return CompactedChannels(this, emptyMap())
	}

	val surviving = LinkedHashMap<FormChannel, KeyformGrid<ChannelValue>>(gridsByChannel.size)
	val constants = LinkedHashMap<FormChannel, ChannelValue>()

	for ((channel, grid) in gridsByChannel) {
		when (val result = grid.compacted(ChannelValueInterpolator, channel.valueKind, axisSpansRange)) {
			is CompactionResult.Constant -> constants[channel] = result.form
			is CompactionResult.Reduced -> surviving[channel] = result.grid
		}
	}

	val newGrids = if (surviving.isEmpty()) ChannelGrids.Empty else ChannelGrids(surviving)

	return CompactedChannels(newGrids, constants)
}

/**
 * A lifted DRAW_ORDER constant resolved against an Int draw-order slot: the integral static to write (or
 * null to keep the owner's), and the channel grids to keep.
 *
 * @property Int?         staticDrawOrder The exactly-integral lifted draw order, or null.
 * @property ChannelGrids channelGrids    The grids to keep - the compacted set, or the compacted set with
 *                                        [originalGrids]' DRAW_ORDER track restored when the constant was fractional.
 */
private class LiftedDrawOrder(
	val staticDrawOrder: Int?,
	val channelGrids: ChannelGrids,
)

/**
 * Resolves a lifted DRAW_ORDER constant against an Int slot.  Fractional constants stay in
 * [channelGrids] (restored from [originalGrids]) so rounding cannot reorder siblings.
 *
 * @param Map          constants      The lifted constants.
 * @param ChannelGrids compactedGrids The surviving tracks after compaction.
 * @param ChannelGrids originalGrids  The owner's pre-compaction tracks (the fractional track's source).
 * @return LiftedDrawOrder The static to write (or null) and the grids to keep.
 */
private fun liftedDrawOrder(
	constants: Map<FormChannel, ChannelValue>,
	compactedGrids: ChannelGrids,
	originalGrids: ChannelGrids,
): LiftedDrawOrder {
	if (constants.hasFractionalDrawOrder()) {
		val restored = compactedGrids.gridsByChannel + (FormChannel.DRAW_ORDER to (originalGrids[FormChannel.DRAW_ORDER]!!))

		return LiftedDrawOrder(staticDrawOrder = null, channelGrids = ChannelGrids(restored))
	}

	return LiftedDrawOrder(constants.integralDrawOrderOrNull(), compactedGrids)
}

/**
 * This model with every channel track compacted and every collapsed track lifted into its owner's static,
 * geometry grids untouched (see the file note).
 *
 * @return PuppetModel The compacted model.
 */
fun PuppetModel.withChannelsCompacted(): PuppetModel {
	val rangeByParameterId =
		parameters.associate { parameter ->
			parameter.id to (minOf(parameter.min, parameter.max) to maxOf(parameter.min, parameter.max))
		}
	// EPS_KEY matches the evaluator's snap tolerance; dangling parameter ids stay conservative.
	val axisSpansRange: (KeyformAxis) -> Boolean = { axis ->
		val range = rangeByParameterId[axis.parameterId]
		range != null &&
			axis.keys.isNotEmpty() &&
			axis.keys.first() <= range.first + EPS_KEY &&
			axis.keys.last() >= range.second - EPS_KEY
	}

	return copy(
		drawables =
			drawables.map { drawable ->
				val compacted = drawable.channelGrids.compactedTracks(axisSpansRange)

				if (compacted.constants.isEmpty() && compacted.channelGrids === drawable.channelGrids) {
					drawable
				} else {
					drawable.copy(
						channelGrids = compacted.channelGrids,
						drawOrder = compacted.constants.scalarOr(FormChannel.DRAW_ORDER, drawable.drawOrder),
						opacity = compacted.constants.scalarOr(FormChannel.OPACITY, drawable.opacity),
						multiplyColor = compacted.constants.colorOr(FormChannel.MULTIPLY_COLOR, drawable.multiplyColor),
						screenColor = compacted.constants.colorOr(FormChannel.SCREEN_COLOR, drawable.screenColor),
					)
				}
			},
		deformers = deformers.map { deformer -> deformer.withChannelsCompacted(axisSpansRange) },
		parts = parts.map { part -> part.withChannelsCompacted(axisSpansRange) },
		glues =
			glues.map { glue ->
				val compacted = glue.channelGrids.compactedTracks(axisSpansRange)

				if (compacted.constants.isEmpty() && compacted.channelGrids === glue.channelGrids) {
					glue
				} else {
					glue.copy(
						channelGrids = compacted.channelGrids,
						intensity = compacted.constants.scalarOr(FormChannel.GLUE_INTENSITY, glue.intensity),
					)
				}
			},
		renderRoot = renderRoot.withChannelsCompacted(axisSpansRange),
	)
}

/**
 * This deformer with its channel tracks compacted and any constants lifted into its statics.
 *
 * @param Function axisSpansRange Whether an axis's keys bracket its parameter's whole range.
 * @return Deformer The compacted deformer, or this one when nothing changed.
 */
private fun Deformer.withChannelsCompacted(axisSpansRange: (KeyformAxis) -> Boolean): Deformer {
	val compacted = channelGrids.compactedTracks(axisSpansRange)

	if (compacted.constants.isEmpty() && compacted.channelGrids === channelGrids) {
		return this
	}

	return when (this) {
		is Deformer.Warp -> {
			copy(
				channelGrids = compacted.channelGrids,
				opacity = compacted.constants.scalarOr(FormChannel.OPACITY, opacity),
				multiplyColor = compacted.constants.colorOr(FormChannel.MULTIPLY_COLOR, multiplyColor),
				screenColor = compacted.constants.colorOr(FormChannel.SCREEN_COLOR, screenColor),
			)
		}

		is Deformer.Rotation -> {
			copy(
				channelGrids = compacted.channelGrids,
				opacity = compacted.constants.scalarOr(FormChannel.OPACITY, opacity),
				multiplyColor = compacted.constants.colorOr(FormChannel.MULTIPLY_COLOR, multiplyColor),
				screenColor = compacted.constants.colorOr(FormChannel.SCREEN_COLOR, screenColor),
				flipX = compacted.constants.flagOr(FormChannel.FLIP_X, flipX),
				flipY = compacted.constants.flagOr(FormChannel.FLIP_Y, flipY),
			)
		}
	}
}

/**
 * This part with its channel tracks compacted, constants lifted into [Part.drawOrder] and the composite
 * (a fractional draw order stays a track; see [liftedDrawOrder]).
 *
 * @param Function axisSpansRange Whether an axis's keys bracket its parameter's whole range.
 * @return Part The compacted part, or this one when nothing changed.
 */
private fun Part.withChannelsCompacted(axisSpansRange: (KeyformAxis) -> Boolean): Part {
	val compacted = channelGrids.compactedTracks(axisSpansRange)

	if (compacted.constants.isEmpty() && compacted.channelGrids === channelGrids) {
		return this
	}

	val lifted = liftedDrawOrder(compacted.constants, compacted.channelGrids, channelGrids)

	return copy(
		channelGrids = lifted.channelGrids,
		drawOrder = lifted.staticDrawOrder ?: drawOrder,
		composite =
			composite.copy(
				opacity = compacted.constants.scalarOr(FormChannel.OPACITY, composite.opacity),
				multiplyColor = compacted.constants.colorOr(FormChannel.MULTIPLY_COLOR, composite.multiplyColor),
				screenColor = compacted.constants.colorOr(FormChannel.SCREEN_COLOR, composite.screenColor),
			),
	)
}

/**
 * This render group and its subtree with channel tracks compacted in place.  The render tree holds
 * baked order for MOC3 imports, so it is compacted in place rather than re-derived from parts.
 *
 * @param Function axisSpansRange Whether an axis's keys bracket its parameter's whole range.
 * @return RenderGroup The compacted group.
 */
private fun RenderGroup.withChannelsCompacted(axisSpansRange: (KeyformAxis) -> Boolean): RenderGroup {
	val compacted = channelGrids.compactedTracks(axisSpansRange)
	val lifted = liftedDrawOrder(compacted.constants, compacted.channelGrids, channelGrids)

	return copy(
		drawOrder = lifted.staticDrawOrder ?: drawOrder,
		children = children.map { child -> if (child is RenderGroup) child.withChannelsCompacted(axisSpansRange) else child },
		channelGrids = lifted.channelGrids,
		composite =
			composite?.copy(
				opacity = compacted.constants.scalarOr(FormChannel.OPACITY, composite.opacity),
				multiplyColor = compacted.constants.colorOr(FormChannel.MULTIPLY_COLOR, composite.multiplyColor),
				screenColor = compacted.constants.colorOr(FormChannel.SCREEN_COLOR, composite.screenColor),
			),
	)
}