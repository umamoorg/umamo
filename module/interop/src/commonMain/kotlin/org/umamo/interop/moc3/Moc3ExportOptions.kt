package org.umamo.interop.moc3

/**
 * Per-export options for a MOC3 export, covering both lowering flags and sidecar toggles.
 *
 * Defaults here are the API's compatibility contract (hidden objects kept with flag clear, guide
 * subtrees dropped, sidecars emitted, canvas scale resolved automatically).  The export dialog
 * initializes its own defaults in the UI layer to match Cubism Editor's bake (hidden objects
 * dropped).
 *
 * @property Boolean exportHiddenParts     Write hidden part subtrees, flag clear, instead of
 *                                         dropping them the way the official bake does.
 * @property Boolean exportHiddenDrawables Write drawables whose own flag is hidden, flag clear,
 *                                         instead of dropping them.
 * @property Boolean exportGuideImageParts Write guide-image (sketch) subtrees instead of dropping
 *                                         them.
 * @property Boolean includePhysics        Carry a retained physics3.json through the bundle.
 * @property Boolean includeUserData       Carry a retained userdata3.json through the bundle.
 * @property Boolean includeDisplayInfo    Synthesize the cdi3.json display-info sidecar.
 * @property Float?  pixelsPerUnitOverride The bake scale to write, or null to resolve it from the
 *                                         model (the recorded scale, else the canvas width).
 */
data class Moc3ExportOptions(
	val exportHiddenParts: Boolean = true,
	val exportHiddenDrawables: Boolean = true,
	val exportGuideImageParts: Boolean = false,
	val includePhysics: Boolean = true,
	val includeUserData: Boolean = true,
	val includeDisplayInfo: Boolean = true,
	val pixelsPerUnitOverride: Float? = null,
) {
	companion object {
		/** The API's compatibility defaults when no options are supplied. */
		val Default: Moc3ExportOptions = Moc3ExportOptions()
	}
}