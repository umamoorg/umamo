package org.umamo.edit.brush

import org.umamo.edit.ProportionalFalloff
import kotlin.math.sqrt

/*
 * A brush stroke as it was recorded, and the dabs it puts down along its path.
 * Coordinates are in the caller's space (world x/z in the 2D viewport, display texels in the UV editor).
 */

/** How far apart two dabs are, as a share of the brush's radius: a tenth of its diameter. */
private const val DAB_SPACING_PER_RADIUS = 0.2

/**
 * One recorded pointer position of a stroke.  Position and radius are turned from pixels with the camera its own event
 * saw, so a stroke reads the same however the view changes afterward.
 *
 * @property Float   x        The pointer's x.
 * @property Float   y        The pointer's y.
 * @property Float   radius   The brush's radius there, above zero.
 * @property Float   pressure How hard the pointer presses, from 0 to 1.  A device without pressure presses fully.
 * @property Boolean isHeld   Whether the pointer was held still here for a brush that keeps working while it is.  A sample that
 *                            repeats a position for another reason, such as a new size, is not held.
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
		// Dabs are spaced by the radius, so without one the path would never end.
		require(radius.isFinite() && radius > 0f) { "a sample needs a radius above zero, got $radius" }
	}
}

/**
 * One place a stroke applies its brush.
 *
 * @property Float x        The dab's x.
 * @property Float y        The dab's y.
 * @property Float radius   The brush's radius.
 * @property Float pressure How hard the pointer pressed, from 0 to 1.
 * @property Float fromX    The x of the dab before it, or its own for a stroke's first.
 * @property Float fromY    The y of the dab before it, or its own for a stroke's first.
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
 * A stroke, with the settings its brush had at the press.  It is all a brush reads, so the same stroke over the same
 * model gives the same result, live or run again.
 *
 * @property List<BrushSample>   samples       The pointer positions in order, the press first.
 * @property Float               strength      The brush's strength, from 0 to 1.
 * @property ProportionalFalloff falloff       How strength fades from the middle of the brush to its edge.
 * @property Boolean             connectedOnly Whether only points joined by edges to the one nearest the pointer are reached.
 */
data class BrushStroke(
	val samples: List<BrushSample>,
	val strength: Float,
	val falloff: ProportionalFalloff,
	val connectedOnly: Boolean = false,
) {
	init {
		require(samples.isNotEmpty()) { "a stroke starts with a press" }
	}

	/**
	 * The dabs along the path: one at the press, then one each time the path has gone the spacing of the dab before, and
	 * one for each held sample.  How often the pointer reported makes no difference to them.
	 *
	 * The dabs of a stroke's first samples are always the first dabs of the whole stroke, so a caller following a
	 * stroke only has to remember how many it has applied.
	 *
	 * @return List<BrushDab> The dabs in order, at least one.
	 */
	fun dabs(): List<BrushDab> {
		val press = samples.first()
		val dabs = arrayListOf(BrushDab(press.x, press.y, press.radius, press.pressure, press.x, press.y))
		// Kept as what is left of the spacing, which stays above zero, so a sample that does not move never puts one down.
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
	 * How far the path goes from a dab to the next one.
	 *
	 * @param BrushDab dab The dab.
	 * @return Double The distance along the path.
	 */
	private fun spacingAfter(dab: BrushDab): Double = dab.radius * DAB_SPACING_PER_RADIUS

	/**
	 * A value partway between two samples'.
	 *
	 * @param Float  from  The earlier sample's value.
	 * @param Float  to    The later sample's value.
	 * @param Double share How far from the earlier to the later, from 0 to 1.
	 * @return Float The value.
	 */
	private fun blend(from: Float, to: Float, share: Double): Float = (from + (to.toDouble() - from) * share).toFloat()
}