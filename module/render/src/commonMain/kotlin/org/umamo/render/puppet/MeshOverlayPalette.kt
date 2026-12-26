package org.umamo.render.puppet

/** What a bone's fill takes of its color's alpha, so the art shows through the kite its lines outline. */
const val BONE_FILL_ALPHA_SHARE: Float = 0.25f

/** What the area an envelope gives full weight takes of its color's alpha, so the art and the bone read over it. */
const val ENVELOPE_FILL_ALPHA_SHARE: Float = 0.2f

/**
 * One overlay color as STRAIGHT (non-premultiplied) sRGB components in 0..1.  Plain floats so this
 * module stays UI-free, the GridColors reason; the overlay fragment shader premultiplies, since the
 * frame is premultiplied.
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
 * The colors the mesh overlay draws with: each domain's idle, selected, and active color, the two
 * placement colors a UV area's islands outline in, the three a warp's lattice draws in by its role, the
 * one a pending lattice draws in whatever its role, and the same for a bone, each kind with its hover color.
 * The active face color colors the active face's DOT only; a fill never uses it, the active face fills as
 * selected.
 *
 * @property OverlayColor vertexIdle      An unselected vertex dot.
 * @property OverlayColor vertexSelected  A selected vertex dot.
 * @property OverlayColor vertexActive    The active vertex dot.
 * @property OverlayColor edgeIdle        An unselected edge.
 * @property OverlayColor edgeSelected    A selected edge.
 * @property OverlayColor edgeActive      The active edge.
 * @property OverlayColor faceIdle        An unselected face fill, and an unselected face dot with alpha forced to 1.
 * @property OverlayColor faceSelected    A selected face fill, and a selected face dot with alpha forced to 1.
 * @property OverlayColor faceActive      The active face dot, with alpha forced to 1.
 * @property OverlayColor warning         The outline of an island whose tile is in a placement collision, and what an Edit cage
 *   marks with a warning: a ring around each vertex, and a triangle's fill at [WARNING_FILL_ALPHA_SHARE] of this alpha.
 * @property OverlayColor pinnedPlacement The outline of an island whose tile is pinned.
 * @property OverlayColor latticeIdle     A warp lattice shown only because its area shows every deformer: its outer edges
 *   and its corner dots, translucent by default so a rig full of them stays readable.
 * @property OverlayColor latticeSelected A selected warp's lattice.
 * @property OverlayColor latticeActive   The active warp's lattice.
 * @property OverlayColor latticePending  A warp lattice shaped in Pose mode and not yet keyed, whatever its role: its
 *   grid lines and dots in the deformer layer, and its unselected grid lines in the Edit cage.
 * @property OverlayColor latticeHover    The lattice the pointer is over, whatever its role or mark, drawn at this
 *   color's own alpha whatever the area's deformer opacity: what a click there takes.
 * @property OverlayColor boneIdle        A bone shown only because its area shows every bone: its kite's lines and dots,
 *   and its fill at [BONE_FILL_ALPHA_SHARE] of this alpha.
 * @property OverlayColor boneSelected    A selected bone.
 * @property OverlayColor boneActive      The active bone.
 * @property OverlayColor bonePending     A bone posed in Pose mode and not yet keyed, whatever its role.
 * @property OverlayColor boneHover       The bone the pointer is over, whatever its role or mark, drawn at this color's own
 *   alpha whatever the area's deformer opacity.
 * @property OverlayColor boneEnvelope    A bone's envelope: the outline of its falloff, and the area of full weight at
 *   [ENVELOPE_FILL_ALPHA_SHARE] of this alpha.
 * @property OverlayColor weightZero      The weight fill of a vertex of weight 0 the frame marks
 *   ([org.umamo.render.FrameOverlays.zeroWeights]), outside the ramp's own colors.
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