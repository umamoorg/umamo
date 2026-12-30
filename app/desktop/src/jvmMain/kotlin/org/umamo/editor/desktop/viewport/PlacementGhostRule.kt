package org.umamo.editor.desktop.viewport

import org.umamo.render.puppet.PlacementPreview
import org.umamo.runtime.model.PuppetAtlas

/**
 * Returns [placement] with its ghost removed once [appliedAtlas] matches `ghostAtlas` (by identity
 * or equality), preventing committed art from rendering twice or disappearing during recomposition.
 *
 * @param PlacementPreview? placement    The area's published preview, or null for none.
 * @param PuppetAtlas       appliedAtlas The atlas the engine's applied pages belong to.
 * @return PlacementPreview? The preview to draw: the same instance while its ghost still stands, a copy
 *                           without the ghost once it has landed, or null for none.
 */
internal fun placementToDraw(placement: PlacementPreview?, appliedAtlas: PuppetAtlas): PlacementPreview? {
	val ghostAtlas = placement?.ghostAtlas ?: return placement

	return if (ghostAtlas === appliedAtlas || ghostAtlas == appliedAtlas) {
		placement.withoutGhost()
	} else {
		placement
	}
}