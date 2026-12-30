package org.umamo.interop.cmo3.export

import org.umamo.format.cmo3.model.gen.CImageIcon
import org.umamo.format.cmo3.model.gen.GTexture2D
import org.umamo.format.cmo3.model.identity.Guid
import org.umamo.format.cmo3.model.type.CAffine

/**
 * The texture web a synthesized drawable binds to when it has no existing source to clone
 * (docs/format/CMO3.md §4).  Packed drawables share one page [GTexture2D] and guid so the writer
 * hoists them like the official editor does; unpacked drawables bind only their model image's
 * raster texture.  Icons are per-drawable with PNG entries owned by the caller.
 */
public class Cmo3DrawableTextureBinding(
	/** The texture the drawable samples: its page's shared texture, or an unpacked drawable's raster texture. */
	val texture: GTexture2D,
	/** The page's CTextureAtlas guid - the atlas-region input's target - or null for an unpacked drawable. */
	val textureAtlasGuid: Guid?,
	/** The drawable's own CModelImage guid (its patch web), or null when it has no patch. */
	val modelImageGuid: Guid?,
	/** The drawable's fitted atlas-page-to-canvas placement (the region input's transform), or null for an unpacked drawable. */
	val inputImageLocalToCanvasTransform: CAffine?,
	/** The drawable's 32px thumbnail of its texture patch, or null when it has no art to show. */
	val icon32: CImageIcon? = null,
	/** The drawable's 16px thumbnail, or null likewise. */
	val icon16: CImageIcon? = null,
) {
	init {
		require((textureAtlasGuid == null) == (inputImageLocalToCanvasTransform == null)) { "an atlas region needs both its atlas and its transform" }
		require(textureAtlasGuid != null || modelImageGuid != null) { "a binding samples an atlas region, a model image, or both" }
	}

	/** Whether the drawable was never packed: it samples its model image's raster and has no atlas region. */
	val isUnpacked: Boolean
		get() = textureAtlasGuid == null
}