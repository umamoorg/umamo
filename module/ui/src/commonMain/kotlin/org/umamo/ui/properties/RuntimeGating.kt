package org.umamo.ui.properties

import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.RuntimeFeature
import org.umamo.runtime.model.RuntimeTarget

/*
 * Pure option filters and row predicates for runtime-target gating.  Option lists keep supported
 * values plus the current stored value so unsupported data stays visible; whole-feature blocks hide
 * at their section site.
 */

/**
 * Blend-mode dropdown options for [target]: full display order when 5.3 blend modes are supported,
 * else legacy modes plus [current].
 *
 * @param RuntimeTarget target  The document's runtime target.
 * @param BlendMode     current The control's current value, kept selectable even when unsupported.
 * @return List The options the dropdown should present.
 */
fun blendModeOptionsFor(target: RuntimeTarget, current: BlendMode): List<BlendMode> {
	if (target.supports(RuntimeFeature.ExtendedBlendModes)) {
		return blendModeDisplayOrder()
	}

	return blendModeDisplayOrder().filter { mode -> mode.isLegacy || mode == current }
}

/**
 * The group-mode dropdown options under [target]: all three kinds when offscreen drawing is
 * supported, else Isolated only while it is [current].
 *
 * @param RuntimeTarget     target  The document's runtime target.
 * @param PartGroupModeKind current The control's current value, kept selectable even when unsupported.
 * @return List The options the dropdown should present.
 */
fun partGroupModeOptionsFor(target: RuntimeTarget, current: PartGroupModeKind): List<PartGroupModeKind> {
	if (target.supports(RuntimeFeature.PartComposite)) {
		return PartGroupModeKind.entries
	}

	return PartGroupModeKind.entries.filter { kind -> kind != PartGroupModeKind.Isolated || kind == current }
}

/**
 * Returns whether to show the alpha-composition row, hidden when [blendMode] ignores alpha and otherwise shown
 * when [target] supports 5.3 blend modes or [currentAlpha] is non-default.
 *
 * @param RuntimeTarget  target       The document's runtime target.
 * @param BlendMode      blendMode    The owning control's current blend mode.
 * @param AlphaBlendMode currentAlpha The control's current alpha mode.
 * @return Boolean True when the alpha row should render.
 */
fun showsAlphaBlendRow(target: RuntimeTarget, blendMode: BlendMode, currentAlpha: AlphaBlendMode): Boolean =
	!blendMode.ignoresAlphaBlend &&
		(target.supports(RuntimeFeature.ExtendedBlendModes) || currentAlpha != AlphaBlendMode.Over)

/**
 * Alpha-composition dropdown options for [target]: all entries when 5.3 blend modes are supported,
 * else Over plus [current].
 *
 * @param RuntimeTarget  target  The document's runtime target.
 * @param AlphaBlendMode current The control's current value, kept selectable even when unsupported.
 * @return List The options the dropdown should present.
 */
fun alphaBlendModeOptionsFor(target: RuntimeTarget, current: AlphaBlendMode): List<AlphaBlendMode> {
	if (target.supports(RuntimeFeature.ExtendedBlendModes)) {
		return AlphaBlendMode.entries
	}

	return AlphaBlendMode.entries.filter { mode -> mode == AlphaBlendMode.Over || mode == current }
}