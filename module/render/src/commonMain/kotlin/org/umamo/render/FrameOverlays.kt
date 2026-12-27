package org.umamo.render

import org.umamo.runtime.model.DeformerId

/**
 * What one frame draws over and around the scene beyond its [FrameBackdrop]: the grid lines, the
 * world-origin axes, and the mesh overlay and the deformers - warp lattices and bones - the renderer holds.
 * A value per frame rather than renderer state, because the editor's areas differ in what they show while
 * sharing one renderer: two viewports of one document can hide different overlays, and a frame must draw
 * what ITS area asks for.
 *
 * The data behind each stays shared and renderer-wide.  Grid lines off keeps the grid pass (the opaque
 * fill that clears the frame) and paints its lines in the background color, so a UV scene's surround and
 * page frame stay; the mesh overlay's device buffers are brought to the held overlay whether or not a
 * frame draws it, so an area that hides it costs the next area that shows it no upload.
 *
 * @property Boolean     gridLines         Whether the grid's major and minor lines draw; false paints the flat
 *   background in their place.
 * @property Boolean     axes              Whether the world-origin axis lines draw after the grid.  Off by default,
 *   so a headless render stays line-free; the editor's areas ask for them.
 * @property Boolean     meshOverlay       Whether the mesh overlay the renderer holds is drawn this frame.
 * @property Boolean     wireframe         Whether the wireframe draws this frame: an Object-mode wireframe overlay
 *   whole, its deform capture pass included, and the meshes outside the edit that an Edit overlay carries
 *   as plain wireframes.  The Edit cage itself draws under [meshOverlay] alone.  True by default, as
 *   [meshOverlay] is: a headless render draws what the renderer holds, and the editor's areas say otherwise.
 * @property Boolean     selectionTint     Whether the selected and active drawables draw tinted this frame.  Off,
 *   the frame draws the art as a capture does, with no selection at all, while the renderer's selection
 *   stays what it is for the next area that tints.
 * @property Float       wireframeOpacity  The alpha scale, 0 to 1, of the mesh overlay drawn outside an edit: an
 *   Object-mode wireframe whole, an Edit overlay's plain wireframe meshes, and a UV scene's islands, each
 *   drawn at its palette alpha times this.  The Edit cage keeps the palette.  At 0 none of it draws.
 * @property Boolean     wireframeCulling  Whether the wireframe's edges are left out under art drawn in front of
 *   their own drawable, so a posed model shows which mesh parts are covered: a frame that draws a
 *   wireframe with this on first writes the draw order into a side target, which the edges read.  The
 *   Edit cage is never culled.  True by default, as [wireframe] is.
 * @property Boolean     allLattices       Whether the idle warp lattices draw this frame: every warp the renderer's
 *   deformer overlay lists beyond the selected and active ones, which draw whenever [meshOverlay] does.  The
 *   2D viewport's warp deformers toggle.  True by default, as [meshOverlay] is: a headless render draws what the
 *   renderer holds, and the editor's areas say otherwise.
 * @property DeformerId? hoveredDeformer   The deformer whose lattice or bone the pointer is over in this frame's area,
 *   which draws in the palette's hover color whatever its role, over the others of its role, so the area shows
 *   what a click there takes.  Null for none, as in every headless render.  Transient view state: the area's
 *   pointer sets it, and nothing saves it.
 * @property Float       deformerOpacity   The alpha scale, 0 to 1, of the lattices and bones drawn over the art, each at its
 *   role's palette alpha times this: the 2D viewport's deformer Opacity.  The hovered deformer keeps its hover color
 *   whole, and the Edit cage keeps the palette.  At 0 no deformer draws, and so none picks
 *   ([org.umamo.render.puppet.latticeRolesDrawnIn], [org.umamo.render.puppet.boneRolesDrawnIn]).
 * @property Boolean     dimBackFacing     Whether the Edit cage's back-facing primitives (a lattice folded round behind itself)
 *   draw at [backFacingOpacity]; off, they draw as the rest do.  The cage is one for every area, so it always marks
 *   them and each frame decides.  True by default, as the editor's areas default it.
 * @property Float       backFacingOpacity The alpha scale, 0 to 1, of the Edit cage's back-facing primitives in a frame that
 *   dims them: the 2D viewport's back-facing Opacity.  At 0 they draw nothing.
 * @property Boolean     allBones          Whether the idle bones draw this frame: every bone the renderer's deformer overlay lists
 *   beyond the selected and active ones, which draw whenever [meshOverlay] does.  The 2D viewport's bones toggle,
 *   and true by default for the reason [allLattices] is.
 * @property Boolean     boneEnvelopes     Whether the envelopes the renderer's deformer overlay lists draw this frame, those of
 *   bones over the art faded by [deformerOpacity].  One whose sizes are being changed draws either way.
 * @property Boolean     weights           Whether the Edit cage fills each mesh's vertex weight ramp under the cage.
 *   A mesh with no weights draws none; true by default for headless renders.
 * @property Float       weightOpacity     The alpha of the weight fill, 0 to 1.
 * @property ZeroWeights zeroWeights       Which weight-0 vertices use the palette's zero color instead of the ramp's lowest.
 * @property Boolean     weightWarnings    Whether the Edit cage's warnings draw, in the palette's warning color: a ring around
 *   each marked vertex, and a fill over each marked triangle.  A mesh with none marked draws none; true by default for
 *   headless renders.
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