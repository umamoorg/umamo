package org.umamo.render.puppet

import org.umamo.render.device.GpuMesh
import org.umamo.render.device.GpuTexture
import org.umamo.render.eval.DeformerWorld
import org.umamo.render.eval.MeshBlendState
import org.umamo.render.eval.SkinDeformInputs
import org.umamo.runtime.eval.WeightedCell
import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.MeshDeltaForm

/**
 * A drawable resident on the GPU.  Static residency (mesh, delta texture, optional warp control-point
 * texture, atlas) plus the per-pose state setPose stamps onto it.  A mesh with a [storeFill] has its
 * positions written into the position store each pose (even an index-less anchor's, which are weld
 * partners) and is drawn from there, welding as it goes.
 */
internal class GpuDrawable(
	val id: DrawableId,
	val mesh: GpuMesh,
	val deltaTexture: GpuTexture,
	val vertexCount: Int,
	val indexCount: Int,
	val cpTexture: GpuTexture?,
	// The atlas page this drawable samples.  A var because a repack swaps the page set mid-session
	// and setAtlasPages re-stamps every resident - the index map moves with the pages, not just the
	// handles.
	var atlasTexture: GpuTexture?,
	// The drawable's SOURCE ARTWORK alternative to the atlas, and the affine carrying its stored
	// coordinates into that image's frame.  Both var: a drawable acquires them when the document
	// switches to source-artwork display, which is a state change, not a re-upload.  Null means the
	// mode is not engaged, or this drawable has no recoverable art and keeps rendering from the atlas.
	var layerTexture: GpuTexture? = null,
	var layerUvAffine: FloatArray? = null,
	val color: FloatArray,
	// Static composite state: var because a composite-only edit is a ModelDiff Keep (no buffer work),
	// which re-stamps these on the reused resident in updateModel - or the viewport would keep drawing
	// with the blend/mask/culling captured at upload until an unrelated topology change forced a reupload.
	var blendMode: BlendMode,
	/** The drawable's 5.3 alpha blend; non-Over routes the draw through the composite path. */
	var alphaBlendMode: AlphaBlendMode,
	/** The Cubism Culling toggle: true culls back faces, false (default) is double-sided. */
	var culling: Boolean,
	var maskIds: List<DrawableId>,
	var invertMask: Boolean,
	/** What writes the drawable's region of the position store, or null when it deforms in its own draw. */
	val storeFill: StoreFill?,
	/** The drawable's first vertex index in the position store; 0 without a [storeFill]. */
	val storeBaseOffset: Int,
	/** The static blend-shape column assignment in [deltaTexture] (empty when binding-free). */
	val blendLayout: BlendColumnLayout,
	/**
	 * Rest positions for the exact composite-scissor bounds (see PosedAabb).  A var because an
	 * in-place base-mesh move (updateModel's Keep-with-positions tier) re-uploads new positions to
	 * the GPU mesh and must re-point this at them, or the bounds walk would size the scissor to the
	 * pre-edit geometry and clip the moved vertices.
	 */
	var boundsBase: FloatArray,
	/** Grid cells by linear index for the bounds walk; a keyform edit re-uploads whole (Reupload). */
	val boundsCells: Map<Int, KeyformCell<MeshDeltaForm>>,
	/** What the GPU blends a skinned drawable from; null for a drawable with no skin, and for one the CPU blends. */
	val skinBlend: GpuSkinBlend? = null,
) {
	/**
	 * The texture this drawable actually samples: its source artwork when the document displays from
	 * artwork AND this drawable has recoverable art, else the atlas page it was packed onto.
	 *
	 * @return GpuTexture? The texture to bind, or null when the drawable has neither.
	 */
	fun activeTexture(): GpuTexture? = layerTexture ?: atlasTexture

	/** Whether the drawable is drawn from the position store, not deformed in its own draw. */
	val drawsFromStore: Boolean
		get() = storeFill != null

	var corners: List<WeightedCell>? = null
	var parentWorld: DeformerWorld? = null
	var opacity: Float = 1f
	var multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity
	var screenColor: ColorRgb = ColorRgb.ScreenIdentity
	var visible: Boolean = false

	/** The pose's resolved blend-shape state; null for binding-free drawables. */
	var blend: MeshBlendState? = null

	/** The pose's inputs for the drawable's skin; null for a drawable with none. */
	var skin: SkinDeformInputs? = null

	/**
	 * The world positions the CPU last blended from the drawable's skin and put in the position store
	 * (interleaved x,y), which the mesh overlay's store takes too; null until a pose has filled them, and
	 * always for a drawable the GPU blends ([skinBlend]).  They are the shown pose's only while the drawable
	 * is [visible].
	 */
	var skinnedPositions: FloatArray? = null

	/**
	 * Whether this drawable's blend is a 5.3 extended blend (not fixed-function-expressible), so it
	 * routes through the destination-sampling composite path rather than a plain draw.
	 */
	val isExtendedBlend: Boolean
		get() = !blendMode.isLegacy || alphaBlendMode != AlphaBlendMode.Over
}

/**
 * One influence of a skinned drawable as the GPU deforms it: its members' rest positions as a mesh, its offset
 * grid as a delta texture, and a control-point texture when its deformer is a warp.
 *
 * @property GpuMesh mesh The members' rest positions in the deformer's space, in member order.
 * @property GpuTexture deltaTexture The offset grid's deltas per member; one zero column for an unkeyed influence.
 * @property GpuTexture? cpTexture The deformer's control points, which a pose re-specifies; null for a rotation.
 * @property Int memberCount The members the mesh holds.
 */
internal class GpuInfluence(
	val mesh: GpuMesh,
	val deltaTexture: GpuTexture,
	val cpTexture: GpuTexture?,
	val memberCount: Int,
)

/**
 * A skinned drawable's residency for the GPU's blend: what each influence is deformed from, and where the
 * drawable's positions under each of its deformers sit in the influence store.
 *
 * @property SkinBlendPlan plan The drawable's block of the influence store and what each vertex sums.
 * @property List<GpuInfluence?> influences One entry per influence, in the binding's order; null for an
 *   influence with no members.
 */
internal class GpuSkinBlend(
	val plan: SkinBlendPlan,
	val influences: List<GpuInfluence?>,
) {
	/** The first index of the drawable's block in the influence store, set when the residency lays the store out. */
	var sourceBase: Int = 0
}