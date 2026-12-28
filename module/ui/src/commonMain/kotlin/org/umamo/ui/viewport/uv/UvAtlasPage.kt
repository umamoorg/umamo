package org.umamo.ui.viewport.uv

import org.umamo.render.PuppetTextures
import org.umamo.runtime.model.Drawable

/*
 * The UV editor's surface, in display (texel) space: island picking, the atlas-placement gesture and its
 * operation-strip rows, the Edit and Object overlays, and the UV editor's own cursor, HUD, camera, and snap handler.
 * The frame an edit happens in, the display mapping under it, and the texture-coordinate transform's drive and strip
 * registration need neither a viewport nor the deformation eval, so they are in :edit (UvEditFrame.kt,
 * UvDisplayMapping.kt, UvEditDrive.kt, UvTransformAdjust.kt).  The space that hosts all of it is
 * org.umamo.ui.workspace.spaces.uv.
 */

/**
 * The atlas page the UV editor shows a drawable over: the one the viewport draws it from
 * ([PuppetTextures.atlasIndexOf]).
 *
 * @param Drawable       drawable The drawable whose page to resolve.
 * @param PuppetTextures textures The document's decoded atlas pages.
 * @return Int? The page index into [PuppetTextures.atlases], or null when the drawable is untextured.
 */
internal fun atlasPageIndexFor(drawable: Drawable, textures: PuppetTextures): Int? = textures.atlasIndexOf(drawable)