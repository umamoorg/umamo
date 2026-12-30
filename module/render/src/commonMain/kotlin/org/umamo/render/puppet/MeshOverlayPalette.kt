package org.umamo.render.puppet

/** What a bone's fill takes of its color's alpha, so the art shows through the kite its lines outline. */
const val BONE_FILL_ALPHA_SHARE: Float = 0.25f

/** What the area an envelope gives full weight takes of its color's alpha, so the art and the bone read over it. */
const val ENVELOPE_FILL_ALPHA_SHARE: Float = 0.2f

/**
 * Overlay color as straight (non-premultiplied) sRGB floats in 0..1.  The overlay fragment shader
 * premultiplies on output to match the premultiplied frame.
 *
 * @property Float red   The red component.
 * @property Float green The green component.
 * @property Float blue  The blue component.
 * @property Float alpha The alpha.
 */
data class OverlayColor(
	val red: Float,
	val green: Float,
	val blue: Float,
	val alpha: Float,
) {
	companion object {
		/**
		 * The color behind a packed AARRGGBB value, the settings' hex form.
		 *
		 * @param Long argb The packed value.
		 * @return OverlayColor The color.
		 */
		fun fromArgb(argb: Long): OverlayColor =
			OverlayColor(
				red = ((argb shr 16) and 0xFF).toFloat() / 255f,
				green = ((argb shr 8) and 0xFF).toFloat() / 255f,
				blue = (argb and 0xFF).toFloat() / 255f,
				alpha = ((argb shr 24) and 0xFF).toFloat() / 255f,
			)
	}
}

/**
 * Palette used by mesh overlays.  [faceActive] colors only the active face dot; active face fills use
 * [faceSelected].
 *
 * @property OverlayColor vertexIdle      Unselected vertex dot.
 * @property OverlayColor vertexSelected  Selected vertex dot.
 * @property OverlayColor vertexActive    Active vertex dot.
 * @property OverlayColor edgeIdle        Unselected edge.
 * @property OverlayColor edgeSelected    Selected edge.
 * @property OverlayColor edgeActive      Active edge.
 * @property OverlayColor faceIdle        Unselected face fill, and dot with alpha forced to 1.
 * @property OverlayColor faceSelected    Selected face fill, and dot with alpha forced to 1.
 * @property OverlayColor faceActive      Active face dot, with alpha forced to 1.
 * @property OverlayColor warning         Colliding island outline and Edit cage warning marks (vertex rings,
 *                                        triangle fills at warning fill share).
 * @property OverlayColor pinnedPlacement Pinned island outline.
 * @property OverlayColor latticeIdle     Unselected warp lattice outline and corner dots.
 * @property OverlayColor latticeSelected Selected warp lattice.
 * @property OverlayColor latticeActive   Active warp lattice.
 * @property OverlayColor latticePending  Unkeyed Pose-mode warp lattice lines and dots.
 * @property OverlayColor latticeHover    Hovered warp lattice, ignoring deformer opacity.
 * @property OverlayColor boneIdle        Unselected bone kite lines, dots, and fill at [BONE_FILL_ALPHA_SHARE].
 * @property OverlayColor boneSelected    Selected bone.
 * @property OverlayColor boneActive      Active bone.
 * @property OverlayColor bonePending     Unkeyed Pose-mode bone.
 * @property OverlayColor boneHover       Hovered bone, ignoring deformer opacity.
 * @property OverlayColor boneEnvelope    Bone envelope outline and full-weight fill at [ENVELOPE_FILL_ALPHA_SHARE].
 * @property OverlayColor weightZero      Weight fill for zero-weight vertices when
 *                                        [org.umamo.render.FrameOverlays.zeroWeights] is enabled.
 */
data class MeshOverlayPalette(
	val vertexIdle: OverlayColor,
	val vertexSelected: OverlayColor,
	val vertexActive: OverlayColor,
	val edgeIdle: OverlayColor,
	val edgeSelected: OverlayColor,
	val edgeActive: OverlayColor,
	val faceIdle: OverlayColor,
	val faceSelected: OverlayColor,
	val faceActive: OverlayColor,
	val warning: OverlayColor,
	val pinnedPlacement: OverlayColor,
	val latticeIdle: OverlayColor,
	val latticeSelected: OverlayColor,
	val latticeActive: OverlayColor,
	val latticePending: OverlayColor,
	val latticeHover: OverlayColor,
	val boneIdle: OverlayColor,
	val boneSelected: OverlayColor,
	val boneActive: OverlayColor,
	val bonePending: OverlayColor,
	val boneHover: OverlayColor,
	val boneEnvelope: OverlayColor,
	val weightZero: OverlayColor,
) {
	companion object {
		/** The settings defaults, so a renderer draws something sensible before the UI pushes a palette. */
		val Classic: MeshOverlayPalette =
			MeshOverlayPalette(
				vertexIdle = OverlayColor.fromArgb(0xFFFF00ECL),
				vertexSelected = OverlayColor.fromArgb(0xFFFF7A00L),
				vertexActive = OverlayColor.fromArgb(0xFF7DE400L),
				edgeIdle = OverlayColor.fromArgb(0x99000000L),
				edgeSelected = OverlayColor.fromArgb(0xFFFF7A00L),
				edgeActive = OverlayColor.fromArgb(0xFF7DE400L),
				faceIdle = OverlayColor.fromArgb(0x22000000L),
				faceSelected = OverlayColor.fromArgb(0x66FF7A00L),
				faceActive = OverlayColor.fromArgb(0xFF7DE400L),
				warning = OverlayColor.fromArgb(0xFFFF5A5AL),
				pinnedPlacement = OverlayColor.fromArgb(0xFFB266FFL),
				latticeIdle = OverlayColor.fromArgb(0x80FFFFFFL),
				latticeSelected = OverlayColor.fromArgb(0xFF338CFFL),
				latticeActive = OverlayColor.fromArgb(0xFF7DE400L),
				latticePending = OverlayColor.fromArgb(0xFFDF8431L),
				latticeHover = OverlayColor.fromArgb(0xFFFF00ECL),
				boneIdle = OverlayColor.fromArgb(0x99808080L),
				boneSelected = OverlayColor.fromArgb(0xFF338CFFL),
				boneActive = OverlayColor.fromArgb(0xFF7DE400L),
				bonePending = OverlayColor.fromArgb(0xFFDF8431L),
				boneHover = OverlayColor.fromArgb(0xFFFF00ECL),
				boneEnvelope = OverlayColor.fromArgb(0xFF2DD4BFL),
				weightZero = OverlayColor.fromArgb(0xFF000000L),
			)
	}
}