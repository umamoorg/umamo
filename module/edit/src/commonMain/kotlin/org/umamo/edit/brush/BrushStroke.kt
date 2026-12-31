package org.umamo.edit.brush

import org.umamo.edit.ProportionalFalloff
import kotlin.math.sqrt

/*
 * Recorded brush stroke samples and the dabs resampled along the stroke path.
 * Coordinates are in the caller's space (world X/Z in the 2D viewport, display texels in the UV editor).
 */

/** Spacing between consecutive dabs as a fraction of brush radius (one tenth of the diameter). */
private const val DAB_SPACING_PER_RADIUS = 0.2

/**
 * A recorded pointer sample along a stroke.  Position and radius are converted from screen pixels using the camera
 * active at event time, so the stroke is invariant to later view changes.
 *
 * @property Float   x        Sample x coordinate.
 * @property Float   y        Sample y coordinate.
 * @property Float   radius   Brush radius in stroke space (positive and finite).
 * @property Float   pressure Pointer pressure in [0, 1].  Devices without pressure report 1.
 * @property Boolean isHeld   Whether the pointer was held stationary to trigger a repeating brush tick.  Samples
 *                            repeating a position for other reasons (such as a radius change) set this to false.
 */
data class BrushSample(
	val x: Float,
	val y: Float,
	val radius: Float,
	val pressure: Float = 1f,
	val isHeld: Boolean = false,
) {
	init {
		require(x.isFinite() && y.isFinite()) { "a sample needs a place, got ($x, $y)" }
		// Dabs are spaced by radius, so a non-positive or non-finite radius would never terminate.
		require(radius.isFinite() && radius > 0f) { "a sample needs a radius above zero, got $radius" }
	}
}

/**
 * A single brush application point along a stroke path.
 *
 * @property Float x        Dab x coordinate.
 * @property Float y        Dab y coordinate.
 * @property Float radius   Brush radius.
 * @property Float pressure Pointer pressure in [0, 1].
 * @property Float fromX    Previous dab's x coordinate, or [x] for the first dab.
 * @property Float fromY    Previous dab's y coordinate, or [y] for the first dab.
 */
data class BrushDab(
	val x: Float,
	val y: Float,
	val radius: Float,
	val pressure: Float,
	val fromX: Float,
	val fromY: Float,
)

/**
 * Immutable brush stroke carrying the settings captured at pointer press, allowing deterministic replay.
 *
 * @property List<BrushSample>   samples       Pointer samples in chronological order, starting with the press.
 * @property Float               strength      Brush strength in [0, 1].
 * @property ProportionalFalloff falloff       Falloff curve from center to edge.
 * @property Boolean             connectedOnly Whether to restrict reach to vertices connected by edges to the nearest vertex.
 * @property Boolean             lockBorders   Whether vertices on the outline hold still.  Only a brush that can lock
 *                                             borders reads it.
 * @property Boolean             isInverted    Whether the brush does the opposite of what it does otherwise.  Only Pinch
 *                                             reads it.
 * @property RelaxMethod         relaxMethod   How Relax chooses where a point goes.  No other brush reads it.
 */
data class BrushStroke(
	val samples: List<BrushSample>,
	val strength: Float,
	val falloff: ProportionalFalloff,
	val connectedOnly: Boolean = false,
	val lockBorders: Boolean = false,
	val isInverted: Boolean = false,
	val relaxMethod: RelaxMethod = RelaxMethod.Laplacian,
) {
	init {
		require(samples.isNotEmpty()) { "a stroke starts with a press" }
	}

	/**
	 * Resamples the stroke path into evenly spaced dabs: one at press, one each time accumulated travel reaches the
	 * previous dab's spacing, and one per held sample.  Output is independent of pointer polling rate.
	 *
	 * The dabs for any prefix of [samples] are always a prefix of the full stroke's dabs, so incremental callers only
	 * need to track how many dabs have been applied.
	 *
	 * @return List<BrushDab> Resampled dabs in order (at least one).
	 */
	fun dabs(): List<BrushDab> {
		val press = samples.first()
		val dabs = arrayListOf(BrushDab(press.x, press.y, press.radius, press.pressure, press.x, press.y))
		// Remaining spacing stays strictly positive, so duplicate stationary samples never emit a dab.
		var untilNextDab = spacingAfter(dabs.last())

		for (sampleIndex in 1 until samples.size) {
			val from = samples[sampleIndex - 1]
			val to = samples[sampleIndex]
			val deltaX = to.x.toDouble() - from.x
			val deltaY = to.y.toDouble() - from.y
			val length = sqrt(deltaX * deltaX + deltaY * deltaY)
			var nextDabAt = untilNextDab

			while (nextDabAt <= length) {
				val share = nextDabAt / length
				val before = dabs.last()
				dabs.add(
					BrushDab(
						x = (from.x + deltaX * share).toFloat(),
						y = (from.y + deltaY * share).toFloat(),
						radius = blend(from.radius, to.radius, share),
						pressure = blend(from.pressure, to.pressure, share),
						fromX = before.x,
						fromY = before.y,
					),
				)
				nextDabAt += spacingAfter(dabs.last())
			}

			untilNextDab = nextDabAt - length

			if (to.isHeld) {
				val before = dabs.last()
				dabs.add(BrushDab(to.x, to.y, to.radius, to.pressure, before.x, before.y))
				untilNextDab = spacingAfter(dabs.last())
			}
		}

		return dabs
	}

	/**
	 * Travel distance from [dab] to the next dab.
	 *
	 * @param BrushDab dab The preceding dab.
	 * @return Double The spacing distance.
	 */
	private fun spacingAfter(dab: BrushDab): Double = dab.radius * DAB_SPACING_PER_RADIUS

	/**
	 * Linearly interpolates between two sample values.
	 *
	 * @param Float  from  Earlier sample value.
	 * @param Float  to    Later sample value.
	 * @param Double share Interpolation factor in [0, 1].
	 * @return Float The interpolated value.
	 */
	private fun blend(from: Float, to: Float, share: Double): Float = (from + (to.toDouble() - from) * share).toFloat()
}