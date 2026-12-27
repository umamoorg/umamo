package org.umamo.runtime.model

/** A default envelope's radius at the bone's head, as a share of the bone's length.  UMA §4.5 fixes this and the next two. */
private const val DEFAULT_HEAD_RADIUS_SHARE = 0.1f

/** A default envelope's radius at the bone's tail, as a share of the bone's length. */
private const val DEFAULT_TAIL_RADIUS_SHARE = 0.05f

/** How far past its radius a default envelope reaches, as a share of the bone's length. */
private const val DEFAULT_FALLOFF_SHARE = 0.25f

/**
 * The region around a bone that a bind by envelope gives weight to: all of it inside the radius, fading to none over the
 * falloff.  The sizes are in the bone's own space, as its length is, so they scale with the bone as it is drawn.
 *
 * @property Float headRadius The radius at the bone's head.  It runs evenly from this to the tail's.
 * @property Float tailRadius The radius at the bone's tail.
 * @property Float falloff    How far past the radius the weight reaches none.
 */
data class BoneEnvelope(val headRadius: Float, val tailRadius: Float, val falloff: Float)

/** The bone's envelope: its own, or the default for a bone of its length when it has none. */
val Deformer.Rotation.envelopeOrDefault: BoneEnvelope
	get() = envelope ?: BoneEnvelope(length * DEFAULT_HEAD_RADIUS_SHARE, length * DEFAULT_TAIL_RADIUS_SHARE, length * DEFAULT_FALLOFF_SHARE)