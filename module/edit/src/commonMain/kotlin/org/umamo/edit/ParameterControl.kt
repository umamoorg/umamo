package org.umamo.edit

/**
 * Per-parameter control override for the Parameters panel (docs/format/UMA.md § 7.4, `parameterControls`).
 * Linked pairs use the horizontal member's choice (Slider maps to pad, Dial maps to dual dials).
 */
enum class ParameterControl {
	/** The slider, or a pair's pad. */
	Slider,

	/** The dial, or a pair's two dials. */
	Dial,
}