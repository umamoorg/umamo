package org.umamo.render

import org.umamo.runtime.model.DeformerId

/**
 * Per-frame overlay visibility and styling options for a viewport sharing a renderer with other areas.
 * Underlying GPU buffers stay shared and renderer-wide; hiding an overlay skips drawing it without
 * releasing or deferring buffer updates.
 *
 * @property Boolean     gridLines         Whether the grid's major and minor lines draw.
 * @property Boolean     axes              Whether the world-origin axis lines draw after the grid.
 * @property Boolean     meshOverlay       Whether the mesh overlay draws this frame.
 * @property Boolean     wireframe         Whether non-Edit wireframes (Object overlay, plain Edit meshes) draw.
 * @property Boolean     selectionTint     Whether selected and active drawables draw tinted.
 * @property Float       wireframeOpacity  Alpha scale (0..1) for non-Edit wireframes and UV islands.
 * @property Boolean     wireframeCulling  Whether wireframe edges are occluded by front drawables (Edit cage is never culled).
 * @property Boolean     allLattices       Whether idle warp lattices draw alongside selected and active ones.
 * @property DeformerId? hoveredDeformer   Transient hovered deformer drawn in the hover color.
 * @property Float       deformerOpacity   Alpha scale (0..1) for deformer lattices and bones.
 * @property Boolean     dimBackFacing     Whether back-facing Edit cage primitives draw at [backFacingOpacity].
 * @property Float       backFacingOpacity Alpha scale (0..1) for back-facing Edit cage primitives.
 * @property Boolean     allBones          Whether idle bones draw alongside selected and active ones.
 * @property Boolean     boneEnvelopes     Whether bone envelopes draw.
 * @property Boolean     weights           Whether the Edit cage renders vertex weight ramps.
 * @property Float       weightOpacity     Alpha of the weight fill (0..1).
 * @property ZeroWeights zeroWeights       Which weight-0 vertices use the palette's zero color.
 * @property Boolean     weightWarnings    Whether Edit cage warning rings and face fills draw.
 */
data class FrameOverlays(
	val gridLines: Boolean = true,
	val axes: Boolean = false,
	val meshOverlay: Boolean = true,
	val wireframe: Boolean = true,
	val selectionTint: Boolean = true,
	val wireframeOpacity: Float = 1f,
	val wireframeCulling: Boolean = true,
	val allLattices: Boolean = true,
	val hoveredDeformer: DeformerId? = null,
	val deformerOpacity: Float = 1f,
	val dimBackFacing: Boolean = true,
	val backFacingOpacity: Float = DEFAULT_BACK_FACING_OPACITY,
	val allBones: Boolean = true,
	val boneEnvelopes: Boolean = true,
	val weights: Boolean = true,
	val weightOpacity: Float = DEFAULT_WEIGHT_OPACITY,
	val zeroWeights: ZeroWeights = ZeroWeights.Active,
	val weightWarnings: Boolean = true,
) {
	/** Whether any wireframe draws: it is shown, and not faded out whole. */
	val drawsWireframe: Boolean
		get() = wireframe && wireframeOpacity > 0f

	/** The alpha the weight fill draws at, 0 to 1; 0 where the frame draws none. */
	val weightFillAlpha: Float
		get() = if (weights) weightOpacity.coerceIn(0f, 1f) else 0f

	/** What a back-facing primitive's alpha is multiplied by, 0 to 1; 1 where the frame does not dim them. */
	val backFacingAlpha: Float
		get() = if (dimBackFacing) backFacingOpacity.coerceIn(0f, 1f) else 1f

	companion object {
		/** The back-facing opacity an area starts at, and a headless render draws at. */
		const val DEFAULT_BACK_FACING_OPACITY: Float = 0.3f

		/** The weight fill's opacity an area starts at, and a headless render draws at: the art shows through it. */
		const val DEFAULT_WEIGHT_OPACITY: Float = 0.75f
	}
}

/**
 * Which vertices of weight 0 the weight fill draws in the palette's zero color.  The ramp's lowest color is close to
 * that of a very small weight, so a vertex a group does not move is told apart by a color outside the ramp.
 */
enum class ZeroWeights {
	/** None of them: a weight of 0 draws in the ramp's lowest color. */
	None,

	/** Every vertex the shown group gives no weight, whatever the mesh's other groups give it. */
	Active,

	/** Only the vertices no group of the mesh holds any weight on. */
	All,
}