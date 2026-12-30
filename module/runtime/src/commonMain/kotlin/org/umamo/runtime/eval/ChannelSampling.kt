package org.umamo.runtime.eval

import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.ParameterId

/*
 * Pose sampling for per-channel keyform tracks over multilinear corner selection.
 *
 * Each channel resolves corners from its own grid because post-import compaction drops unused axes,
 * so cell linear indices no longer align with geometry's.  Untracked channels and out-of-range poses
 * fall back to the owner's static value; hiding is decided solely by the geometry grid.  An optional
 * override wins over both track and static so pending unkeyed edits appear in the viewport.
 */

/**
 * Blended value of a scalar channel at the given pose, or [staticValue] when untracked or out of range.
 * Missing cells in a sparse track contribute 0.
 *
 * @param FormChannel   channel     The scalar channel to sample.
 * @param Float         staticValue The owner's static value for this channel.
 * @param Function      paramValue  Current value for a given parameter id.
 * @param ChannelValue? override    A pending unkeyed edit that wins over the track and the static.
 * @return Float The blended value, or [staticValue].
 */
fun ChannelGrids.scalarAt(
	channel: FormChannel,
	staticValue: Float,
	paramValue: (ParameterId) -> Float,
	override: ChannelValue? = null,
): Float =
	// Delegates to scalarOrNull so renderer opacity and sparse draw-order reads share one blend path.
	scalarOrNull(channel, paramValue, override) ?: staticValue

/**
 * Blended value of a color channel at the given pose, or [staticValue] when untracked or out of range.
 *
 * @param FormChannel   channel     The color channel to sample.
 * @param ColorRgb      staticValue The owner's static color for this channel.
 * @param Function      paramValue  Current value for a given parameter id.
 * @param ChannelValue? override    A pending unkeyed edit that wins over the track and the static.
 * @return ColorRgb The blended color, or [staticValue].
 */
fun ChannelGrids.colorAt(
	channel: FormChannel,
	staticValue: ColorRgb,
	paramValue: (ParameterId) -> Float,
	override: ChannelValue? = null,
): ColorRgb {
	(override as? ChannelValue.Color)?.let { pending -> return pending.color }
	val grid = this[channel] ?: return staticValue
	val corners = gridCorners(grid, paramValue) ?: return staticValue
	val cells = cellsByLinearIndex(grid)
	var red = 0f
	var green = 0f
	var blue = 0f

	for (corner in corners) {
		val color = (cells[corner.linearIndex]?.form as? ChannelValue.Color)?.color ?: continue
		red += corner.weight * color.red
		green += corner.weight * color.green
		blue += corner.weight * color.blue
	}

	return ColorRgb(red, green, blue)
}

/**
 * Value of a flag channel at the given pose, or [staticValue] when untracked or out of range.
 * Flags snap to the floor cell (corner 0 from [gridCorners]).
 *
 * @param FormChannel   channel     The flag channel to sample.
 * @param Boolean       staticValue The owner's static flag for this channel.
 * @param Function      paramValue  Current value for a given parameter id.
 * @param ChannelValue? override    A pending unkeyed edit that wins over the track and the static.
 * @return Boolean The floor cell's flag, or [staticValue].
 */
fun ChannelGrids.flagAt(
	channel: FormChannel,
	staticValue: Boolean,
	paramValue: (ParameterId) -> Float,
	override: ChannelValue? = null,
): Boolean {
	(override as? ChannelValue.Flag)?.let { pending -> return pending.flag }
	val grid = this[channel] ?: return staticValue
	val corners = gridCorners(grid, paramValue) ?: return staticValue
	val floorCorner = corners.firstOrNull() ?: return staticValue
	val cells = cellsByLinearIndex(grid)

	return (cells[floorCorner.linearIndex]?.form as? ChannelValue.Flag)?.flag ?: staticValue
}

/**
 * Blended value of a scalar channel, or null when untracked or out of range.
 * Callers that distinguish absent tracks from static values (e.g., sparse part draw-order maps) use this.
 *
 * @param FormChannel   channel    The scalar channel to sample.
 * @param Function      paramValue Current value for a given parameter id.
 * @param ChannelValue? override   A pending unkeyed edit that wins over the track and the static.
 * @return Float? The blended value, or null when untracked or out of range.
 */
fun ChannelGrids.scalarOrNull(
	channel: FormChannel,
	paramValue: (ParameterId) -> Float,
	override: ChannelValue? = null,
): Float? {
	(override as? ChannelValue.Scalar)?.let { pending -> return pending.value }
	val grid = this[channel] ?: return null
	val corners = gridCorners(grid, paramValue) ?: return null
	val cells = cellsByLinearIndex(grid)
	var total = 0f

	for (corner in corners) {
		val value = (cells[corner.linearIndex]?.form as? ChannelValue.Scalar)?.value ?: continue
		total += corner.weight * value
	}

	return total
}

/**
 * Every axis of every channel track, in channel order.
 *
 * @return List<KeyformAxis> The axes of every track.
 */
fun ChannelGrids.allAxes(): List<KeyformAxis> = gridsByChannel.values.flatMap { grid -> grid.axes }