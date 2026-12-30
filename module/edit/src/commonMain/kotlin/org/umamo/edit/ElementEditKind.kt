package org.umamo.edit

/**
 * History label category for operations that reshape points (modal operators, To Shape, and the resets).
 */
enum class ElementEditKind {
	Grab,
	Scale,
	Rotate,
	VertexSlide,
	ToShape,
	ResetToDefault,
	ResetToUvShape,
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