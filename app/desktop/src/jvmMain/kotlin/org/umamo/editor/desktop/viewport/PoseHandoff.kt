package org.umamo.editor.desktop.viewport

import org.umamo.render.puppet.ModelUpdateKind

/**
 * Whether the render loop must call `setPose` this tick.  Positions-only model updates keep the
 * existing pose valid.
 *
 * @param Boolean          poseInputsChanged True when the parameters, the overrides, or the shown set changed.
 * @param ModelUpdateKind? modelUpdate       How the renderer classified this tick's model push, or null when
 *                                           the model did not change.
 * @return Boolean True when setPose must run this tick.
 */
internal fun poseFollowsHandoff(poseInputsChanged: Boolean, modelUpdate: ModelUpdateKind?): Boolean =
	poseInputsChanged || modelUpdate == ModelUpdateKind.Structural