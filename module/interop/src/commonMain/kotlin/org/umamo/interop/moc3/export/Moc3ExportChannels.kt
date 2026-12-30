package org.umamo.interop.moc3.export

import org.umamo.runtime.keyform.FormInterpolator
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.FormChannel

/*
 * Helpers for selecting and restricting the render channels bundled on an object's grid.
 */

/**
 * Returns the render channels to bundle for an object's grid.
 *
 * @param Boolean colorsEnabled Whether the target version supports color tables.
 * @return Array<FormChannel> The channels to bundle.
 */
internal fun renderChannels(colorsEnabled: Boolean): Array<FormChannel> =
	if (colorsEnabled) {
		arrayOf(FormChannel.OPACITY, FormChannel.MULTIPLY_COLOR, FormChannel.SCREEN_COLOR)
	} else {
		arrayOf(FormChannel.OPACITY)
	}

/**
 * Returns the static fallback values for [renderChannels].
 *
 * Colors are omitted below moc 4 because those versions have no color tables.
 *
 * @param Float    opacity       The owner's static opacity.
 * @param ColorRgb multiplyColor The owner's static multiply color.
 * @param ColorRgb screenColor   The owner's static screen color.
 * @param Boolean  colorsEnabled Whether the target version supports color tables.
 * @return Map<FormChannel, ChannelValue> The static value per channel.
 */
internal fun renderStatics(
	opacity: Float,
	multiplyColor: ColorRgb,
	screenColor: ColorRgb,
	colorsEnabled: Boolean,
): Map<FormChannel, ChannelValue> =
	if (colorsEnabled) {
		mapOf(
			FormChannel.OPACITY to ChannelValue.Scalar(opacity),
			FormChannel.MULTIPLY_COLOR to ChannelValue.Color(multiplyColor),
			FormChannel.SCREEN_COLOR to ChannelValue.Color(screenColor),
		)
	} else {
		mapOf(FormChannel.OPACITY to ChannelValue.Scalar(opacity))
	}

/** A no-op interpolator for owners without geometry (parts and glues). */
internal object UnitInterpolator : FormInterpolator<Unit> {
	override fun interpolate(lower: Unit, upper: Unit, fraction: Float) = Unit

	override fun isExactlyEqual(left: Unit, right: Unit): Boolean = true
}

/**
 * Returns a copy of this channel set containing only [channels].
 *
 * Drops tracks that the target moc version cannot store so they do not widen the grid.
 *
 * @param FormChannel channels The channels to keep.
 * @return ChannelGrids The restricted channel set.
 */
internal fun ChannelGrids.onlyChannels(
	vararg channels: FormChannel,
): ChannelGrids {
	val keep = channels.toSet()

	return ChannelGrids(
		gridsByChannel.filterKeys { channel -> channel in keep },
	)
}