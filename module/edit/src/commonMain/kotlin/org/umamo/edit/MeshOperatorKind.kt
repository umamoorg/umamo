package org.umamo.edit

/**
 * The active modal mesh operator: Blender-style Grab (translate), Scale, or Rotate, a Vertex Slide, or
 * the scale of a bone's envelope.  The session latches one of these while a gesture is in flight (the
 * desktop overlay drives the pointer tracking and the corresponding [MeshTransforms] function); null
 * means no operator is running.
 */
enum class MeshOperatorKind {
	Grab,
	Scale,
	Rotate,

	/**
	 * Slides the active vertex along one of its incident edges (Blender's Shift+V), clamped between the
	 * endpoints.  Edit mode only, driven by the Edit overlay's own slide branch (the pointer projects
	 * onto the edge rather than through the shared operator math).
	 */
	VertexSlide,

	/**
	 * Scales the radius of a bone's envelope at each of its selected points.  Edit mode over bones only, and it moves
	 * no point.
	 */
	EnvelopeRadius,

	/** Scales the falloff of the envelope of each bone with a selected point, where [EnvelopeRadius] scales the radii. */
	EnvelopeFalloff,
	;

	/** Whether the operator scales the sizes of bones' envelopes instead of moving points. */
	val scalesEnvelope: Boolean get() = this == EnvelopeRadius || this == EnvelopeFalloff
}