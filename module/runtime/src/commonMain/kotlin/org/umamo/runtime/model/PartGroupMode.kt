package org.umamo.runtime.model

/**
 * How a part groups its subtree for rendering.  Folds Cubism's two coupled checkboxes ("Group by
 * Draw Order" and "offscreen drawing", where the latter requires the former) into a single sealed
 * type so the invalid combination cannot be represented.
 */
sealed interface PartGroupMode {
	/**
	 * Transparent to draw order - the subtree's drawables stack individually with the enclosing
	 * group's.  (Cubism: both checkboxes off.)
	 */
	data object PassThrough : PartGroupMode

	/**
	 * The whole subtree takes one slot in the parent's stacking and orders internally among
	 * itself.  (Cubism "Group by Draw Order"; CMO3 CPartSource.enableDrawOrderGroup.)
	 */
	data object Grouped : PartGroupMode

	/**
	 * Grouped, and additionally rendered to its own layer and composited back into the scene as one
	 * unit per the part's [Part.composite] settings.  Payload-free: the compositing settings live on the
	 * part (latent), not on the mode, so they survive the part leaving and re-entering Isolated.  (Cubism
	 * 5.3 "offscreen drawing"; CMO3 CPartSource.useOffscreen; MOC3 §5.6 sections 152-163.)
	 */
	data object Isolated : PartGroupMode
}

/**
 * A part's latent compositing settings, used when [Part.groupMode] is [PartGroupMode.Isolated].
 * Stored on [Part.composite] independently so settings survive toggling Isolated off and back on.
 * Keyformed composite channels live in [Part.channelGrids]; the static values here are fallbacks.
 * (Cubism 5.3 "offscreen drawing": CMO3 `CPartSource.useOffscreen`; MOC3 §5.6 sections 152-163.)
 */
data class PartComposite(
	/** The composite's color blend mode.  (CMO3 colorComposition; MOC3 s157 colorMode.) */
	val blendMode: BlendMode = BlendMode.Normal,
	/** The composite's alpha blend mode.  (CMO3 alphaComposition; MOC3 s157 alphaMode.) */
	val alphaBlendMode: AlphaBlendMode = AlphaBlendMode.Over,
	/**
	 * Drawables whose alpha clips the whole composite (Cubism clipping masks at the part level).
	 * Always drawables - a part chosen as Clipping ID in the editor is expanded to its constituent
	 * drawables at authoring time.  (CMO3 clipGuidList; MOC3 offscreen mask prefix.)
	 */
	val maskedBy: List<DrawableId> = emptyList(),
	/**
	 * Parts whose descendant drawables also clip the composite (an Umamo extension; Cubism stores
	 * only drawable ids).  [PuppetModel.deriveRenderRoot] expands these into [maskedBy] for the
	 * [RenderGroup] so the renderer stays drawable-only.  Flattened on CMO3 export; preserved in UMA.
	 */
	val maskedByParts: List<PartId> = emptyList(),
	/** When true, the clip is inverted - the composite shows outside the [maskedBy] coverage.  (CMO3 invertClippingMask; MOC3 offscreen flags bit 3.) */
	val invertMask: Boolean = false,
	/** Static composite opacity (0..1) when the part has no keyform grid.  (CMO3 CPartForm.opacity; MOC3 s161.) */
	val opacity: Float = 1f,
	/** Static multiply color when the part has no keyform grid.  (CMO3 CPartForm.multiplyColor.) */
	val multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity,
	/** Static screen color when the part has no keyform grid.  (CMO3 CPartForm.screenColor.) */
	val screenColor: ColorRgb = ColorRgb.ScreenIdentity,
)