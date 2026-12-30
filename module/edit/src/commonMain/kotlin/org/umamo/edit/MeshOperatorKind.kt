package org.umamo.edit

/**
 * The active modal mesh operator latched while a viewport gesture is in flight; null means none.
 */
enum class MeshOperatorKind {
	Grab,
	Scale,
	Rotate,

	/** Slides the active vertex along an incident edge (Edit mode only). */
	VertexSlide,

	/** Scales the radius of a bone's envelope at selected points (Edit mode over bones only). */
	EnvelopeRadius,

	/** Scales the envelope falloff of each bone with a selected point. */
	EnvelopeFalloff,
	;

	/** Whether the operator scales the sizes of bones' envelopes instead of moving points. */
	val scalesEnvelope: Boolean get() = this == EnvelopeRadius || this == EnvelopeFalloff
}