package org.umamo.edit

/** The influence radius proportional editing starts with, in world units (canvas px). */
const val DEFAULT_PROPORTIONAL_RADIUS_WORLD: Float = 200f

/** The smallest allowed influence radius, in world units. */
const val MIN_PROPORTIONAL_RADIUS_WORLD: Float = 1f

/** The largest allowed influence radius, in world units. */
const val MAX_PROPORTIONAL_RADIUS_WORLD: Float = 100_000f

/**
 * Multiplicative step factor applied per scroll notch to resize the proportional radius during a
 * modal transform.
 */
const val PROPORTIONAL_RADIUS_STEP_FACTOR: Float = 1.1f

/** The proportional configuration a session starts with: the smooth falloff at the default radius. */
val DEFAULT_PROPORTIONAL_EDIT_STATE: ProportionalEditState = ProportionalEditState(ProportionalFalloff.Smooth, DEFAULT_PROPORTIONAL_RADIUS_WORLD)

/**
 * Clamps [radiusWorld] into `[MIN_PROPORTIONAL_RADIUS_WORLD, MAX_PROPORTIONAL_RADIUS_WORLD]`.
 *
 * @param Float radiusWorld Requested radius in world units (canvas px).
 * @return Float Clamped radius.
 */
fun clampProportionalRadius(radiusWorld: Float): Float = radiusWorld.coerceIn(MIN_PROPORTIONAL_RADIUS_WORLD, MAX_PROPORTIONAL_RADIUS_WORLD)

/**
 * Falloff curve shaping proportional influence from 1 at the selection to 0 at the radius edge.
 * Consumers key curves by name rather than ordinal.
 */
enum class ProportionalFalloff {
	Smooth,
	Sphere,
	Root,
	InverseSquare,
	Sharp,
	Linear,
	Constant,
	Random,
}

/**
 * Transient proportional-editing configuration, remembered across off/on toggles and excluded from
 * [EditorSnapshot].
 *
 * @property ProportionalFalloff falloff       The falloff curve.
 * @property Float               radiusWorld   Influence radius in world units (canvas px).
 * @property Boolean             connectedOnly True to measure geodesic distance along mesh edges.
 */
data class ProportionalEditState(
	val falloff: ProportionalFalloff,
	val radiusWorld: Float,
	val connectedOnly: Boolean = false,
)