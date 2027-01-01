package org.umamo.edit

/**
 * History label category for operations that reshape points (modal operators, sculpting brushes, To Shape, and resets).
 */
enum class ElementEditKind {
	Grab,
	Scale,
	Rotate,
	VertexSlide,
	ToShape,
	ResetToDefault,
	ResetToUvShape,
	GrabBrush,
	PushBrush,
	SmoothBrush,
	PinchBrush,
}

/**
 * The [ElementEditKind] a finished modal operator records under.  Envelope-scaling operators map to [ElementEditKind.Scale].
 */
val MeshOperatorKind.editKind: ElementEditKind
	get() =
		when (this) {
			MeshOperatorKind.Grab -> ElementEditKind.Grab
			MeshOperatorKind.Scale, MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff -> ElementEditKind.Scale
			MeshOperatorKind.Rotate -> ElementEditKind.Rotate
			MeshOperatorKind.VertexSlide -> ElementEditKind.VertexSlide
		}

/**
 * The [ElementEditKind] a brush's strokes record under.
 */
val BrushKind.editKind: ElementEditKind
	get() =
		when (this) {
			BrushKind.Grab -> ElementEditKind.GrabBrush
			BrushKind.Push -> ElementEditKind.PushBrush
			BrushKind.Smooth -> ElementEditKind.SmoothBrush
			BrushKind.Pinch -> ElementEditKind.PinchBrush
		}