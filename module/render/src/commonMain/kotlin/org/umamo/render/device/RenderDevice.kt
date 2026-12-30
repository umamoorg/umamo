package org.umamo.render.device

import org.umamo.format.raster.RasterImage

/**
 * The GPU backend seam, with one implementation per graphics API, used from the render thread only.
 *
 * Frame drawing is recorded via [beginFrame] / [FrameEncoder].  Resource management, [resolve],
 * read-back, and queries are self-contained operations called outside any frame.
 */
public interface RenderDevice {
	// --- Resources.  Everything the device hands out, the device frees. ---

	/**
	 * Uploads an image as a sampleable texture.
	 *
	 * @param Int           width  Width in pixels.
	 * @param Int           height Height in pixels.
	 * @param TextureFormat format The pixel format.
	 * @param TextureFilter filter How texels are filtered between sample points.
	 * @param ByteArray?    pixels RGBA8888, top row first; null allocates without uploading.
	 * @param TextureWrap   wrap   What a coordinate outside [0, 1] yields.
	 * @return GpuTexture The texture.
	 */
	fun createTexture(
		width: Int,
		height: Int,
		format: TextureFormat,
		filter: TextureFilter,
		pixels: ByteArray?,
		wrap: TextureWrap = TextureWrap.ClampToEdge,
	): GpuTexture

	/**
	 * Uploads float texels (RG pairs, row-major from the top) as a sampleable texture.
	 *
	 * @param Int           width  Width in texels.
	 * @param Int           height Height in texels.
	 * @param TextureFilter filter How texels are filtered.
	 * @param FloatArray    texels The texels.
	 * @return GpuTexture The texture.
	 */
	fun createFloatTexture(width: Int, height: Int, filter: TextureFilter, texels: FloatArray): GpuTexture

	/**
	 * Updates an existing float texture's contents in place, preserving its handle.
	 *
	 * Called once per pose change.  Backends must not recreate the resource: re-specifying warp
	 * control-point textures every frame triggers progressive corruption on d3d12/Mesa drivers.
	 *
	 * @param GpuTexture texture The texture to overwrite.
	 * @param Int        width   Width in texels.
	 * @param Int        height  Height in texels.
	 * @param FloatArray texels  The new texels.
	 */
	fun updateFloatTexture(texture: GpuTexture, width: Int, height: Int, texels: FloatArray)

	/**
	 * Uploads a mesh's static residency.
	 *
	 * @param MeshSpec spec The mesh's rest geometry and, for a mesh drawn from the position store, its weld
	 *                      attributes.
	 * @return GpuMesh The resident mesh.
	 */
	fun createMesh(spec: MeshSpec): GpuMesh

	/**
	 * Re-uploads a resident mesh's rest positions in place; the topology is unchanged.
	 *
	 * @param GpuMesh    mesh          The resident mesh.
	 * @param FloatArray restPositions The new positions, same length as at upload.
	 */
	fun updateMeshPositions(mesh: GpuMesh, restPositions: FloatArray)

	/**
	 * Re-uploads a resident mesh's UVs in place; the topology is unchanged.
	 *
	 * @param GpuMesh    mesh The resident mesh.
	 * @param FloatArray uvs  The new UVs, same length as at upload.
	 */
	fun updateMeshUvs(mesh: GpuMesh, uvs: FloatArray)

	/**
	 * Allocates a render target.
	 *
	 * @param RenderTargetSpec spec What to allocate.
	 * @return RenderTarget The target.
	 */
	fun createRenderTarget(spec: RenderTargetSpec): RenderTarget

	/**
	 * Allocates a deformed-position store of [vertexCapacity] vertices: the puppet's or the 2D mesh overlay's,
	 * where pass 1 captures the meshes that deform on their own and [updateDeformedPositions] writes the regions
	 * the CPU supplies, or a UV scene's, which [updateDeformedPositions] fills whole.  Sized by its caller and
	 * freed by [destroyDeformedPositionStore].
	 *
	 * @param Int vertexCapacity The total vertex count the store must hold.
	 * @return DeformedPositionStore The store.
	 */
	fun createDeformedPositionStore(vertexCapacity: Int): DeformedPositionStore

	/**
	 * Returns the draw pipeline for [spec], creating it on first ask.  Pipelines are immutable and reused.
	 *
	 * @param RenderPipelineSpec spec Which draw, and how it blends.
	 * @return RenderPipeline The pipeline.
	 */
	fun createRenderPipeline(spec: RenderPipelineSpec): RenderPipeline

	/**
	 * Returns the pipeline that evaluates the deform per vertex and writes positions without drawing.
	 *
	 * @return DeformCapturePipeline The pipeline.
	 */
	fun createDeformCapturePipeline(): DeformCapturePipeline

	/**
	 * Frees [texture].
	 *
	 * @param GpuTexture texture The texture to free.
	 */
	fun destroyTexture(texture: GpuTexture)

	/**
	 * Frees [mesh] and every buffer it owns.
	 *
	 * @param GpuMesh mesh The mesh to free.
	 */
	fun destroyMesh(mesh: GpuMesh)

	/**
	 * Frees [target].
	 *
	 * @param RenderTarget target The render target to free.
	 */
	fun destroyRenderTarget(target: RenderTarget)

	/**
	 * Writes [positions] (x then y per vertex) into [store] from vertex [vertexOffset] on: the direct fill
	 * for positions the CPU already has.  A UV scene's overlay uses it, where nothing deforms and every vertex
	 * sits where it is shown, and so does a skinned mesh, whose positions are a sum over its deformers.  A
	 * resource operation between frames, like [updateMeshPositions]; a draw in a later frame reads it.
	 *
	 * @param DeformedPositionStore store        The store to write.
	 * @param Int                   vertexOffset The first vertex written.
	 * @param FloatArray            positions    The positions, two floats per vertex.
	 */
	fun updateDeformedPositions(store: DeformedPositionStore, vertexOffset: Int, positions: FloatArray)

	/**
	 * Frees [store].  A caller that outgrows a store frees it and allocates a larger one.
	 *
	 * @param DeformedPositionStore store The store to free.
	 */
	fun destroyDeformedPositionStore(store: DeformedPositionStore)

	/**
	 * Uploads one mesh's overlay instance data: per-instance buffers of edge endpoints, triangle corners,
	 * and the three flag arrays, in the mesh's own vertex indices.  On the GL family these are instanced
	 * vertex attributes (divisor 1), core in GL 3.3 and GLES 3.0; a Metal backend binds them as
	 * per-instance buffers and reads the corner from the vertex id and the primitive from the instance id.
	 *
	 * @param OverlayMeshSpec spec The data to upload.
	 * @return OverlayMeshBuffers The resident buffers.
	 */
	fun createOverlayMeshBuffers(spec: OverlayMeshSpec): OverlayMeshBuffers

	/**
	 * Replaces the three flag arrays of [buffers] in place, at the sizes they were created with: the
	 * selection-change path, which uploads flags and nothing else.
	 *
	 * @param OverlayMeshBuffers buffers     The resident buffers.
	 * @param ByteArray          vertexFlags One flag per vertex.
	 * @param ByteArray          edgeFlags   One flag per edge.
	 * @param ByteArray          faceFlags   One flag per triangle.
	 */
	fun updateOverlayMeshFlags(buffers: OverlayMeshBuffers, vertexFlags: ByteArray, edgeFlags: ByteArray, faceFlags: ByteArray)

	/**
	 * Gives [buffers] the weights its weight fill draws, or replaces the ones it has.  They are a buffer of their own,
	 * allocated by the first call, so a mesh that never shows weights carries none.
	 *
	 * @param OverlayMeshBuffers buffers       The resident buffers.
	 * @param FloatArray         cornerWeights Three per triangle, one for each of its corners, in triangle order.
	 */
	fun updateOverlayMeshWeights(buffers: OverlayMeshBuffers, cornerWeights: FloatArray)

	/**
	 * Frees [buffers].
	 *
	 * @param OverlayMeshBuffers buffers The resident buffers to free.
	 */
	fun destroyOverlayMeshBuffers(buffers: OverlayMeshBuffers)

	// --- Frame recording ---

	/**
	 * Begins recording a frame's work.  End it with [FrameEncoder.endFrame].
	 *
	 * @return FrameEncoder The encoder.
	 */
	fun beginFrame(): FrameEncoder

	/**
	 * Copies [source] into [destination] with filtering (supersample resolve or same-size snapshot).
	 *
	 * Backends implement this with their native copy or a textured quad draw.  The composite path
	 * calls it between passes to snapshot the destination before blending; command-buffer backends
	 * must order it against surrounding passes.
	 *
	 * @param RenderTarget source      Surface to read (any size).
	 * @param RenderTarget destination Surface to fill, at its own size.
	 * @param ScissorRect? region      Sub-rectangle to copy (requires equal source/destination sizes),
	 *                                 or null for the whole surface.
	 */
	fun resolve(source: RenderTarget, destination: RenderTarget, region: ScissorRect? = null)

	/**
	 * [resolve] restricted to each target's USED region - the (width x height) extent the last pass
	 * actually rendered, anchored at the render origin (the GL device's bottom-left rows; a
	 * top-left-origin backend's top-left rows).  This is the primitive a grow-only surface needs:
	 * its targets are allocated at a high-water capacity and only the used region holds pixels, so a
	 * full-allocation copy would read garbage and a full-allocation scale would misplace the content.
	 *
	 * @param RenderTarget source                The surface to read.
	 * @param Int          sourceUsedWidth       The rendered extent of [source] along x, in pixels.
	 * @param Int          sourceUsedHeight      The rendered extent of [source] along y, in pixels.
	 * @param RenderTarget destination           The surface to fill.
	 * @param Int          destinationUsedWidth  The rendered extent of [destination] along x, in pixels.
	 * @param Int          destinationUsedHeight The rendered extent of [destination] along y, in pixels.
	 * @param ScissorRect? region                The sub-rectangle to copy (same top-left-origin coordinates in both
	 *                                           used regions, flipped against the USED height on a bottom-up backend), or null to scale the
	 *                                           whole source used region onto the destination used region (filtered - the supersample
	 *                                           resolve).  Only valid when the used sizes are equal, exactly like [resolve]'s same-size rule.
	 */
	fun resolveUsed(
		source: RenderTarget,
		sourceUsedWidth: Int,
		sourceUsedHeight: Int,
		destination: RenderTarget,
		destinationUsedWidth: Int,
		destinationUsedHeight: Int,
		region: ScissorRect? = null,
	)

	// --- Read-back ---

	/**
	 * Begins an asynchronous read-back of [target], returning immediately.
	 *
	 * Results are polled via [pollReadback] on subsequent ticks so delivery always occurs on the
	 * render thread.
	 *
	 * @param RenderTarget target The target to read.
	 * @return ReadbackTicket The claim ticket to poll.
	 */
	fun beginReadback(target: RenderTarget): ReadbackTicket

	/**
	 * [beginReadback] restricted to the target's USED region (see [resolveUsed] for the anchoring
	 * contract).  The delivered image is usedWidth x usedHeight, top row first as always.
	 *
	 * @param RenderTarget target     The target to read.
	 * @param Int          usedWidth  The rendered extent along x, in pixels.
	 * @param Int          usedHeight The rendered extent along y, in pixels.
	 * @return ReadbackTicket The claim ticket to poll.
	 */
	fun beginReadback(target: RenderTarget, usedWidth: Int, usedHeight: Int): ReadbackTicket

	/**
	 * Returns the pixels of an in-flight read-back once ready, or null while still copying.
	 *
	 * Non-blocking and one-shot: the first non-null return spends the ticket and returns top-row-first
	 * RGBA8888 (a zero-filled image on backend read error).  Polling a spent ticket is a caller error.
	 *
	 * @param ReadbackTicket ticket The claim ticket from [beginReadback].
	 * @return RasterImage? The pixels once ready, or null while still in flight.
	 */
	fun pollReadback(ticket: ReadbackTicket): RasterImage?

	/**
	 * Abandons an in-flight read-back, freeing its staging without waiting for the pixels.  For
	 * teardown; a spent ticket is a no-op.
	 *
	 * @param ReadbackTicket ticket The claim ticket to abandon.
	 */
	fun cancelReadback(ticket: ReadbackTicket)

	/**
	 * Synchronously reads [target] back as top-row-first RGBA8888, flipping bottom-up backends.
	 * Stalls the pipeline; prefer [beginReadback] for per-frame reads.
	 *
	 * @param RenderTarget target The target to read.
	 * @return RasterImage The pixels, top row first.
	 */
	fun readPixels(target: RenderTarget): RasterImage

	/**
	 * [readPixels] restricted to the target's USED region (see [resolveUsed] for the anchoring
	 * contract).  The returned image is usedWidth x usedHeight, top row first.
	 *
	 * @param RenderTarget target     The target to read.
	 * @param Int          usedWidth  The rendered extent along x, in pixels.
	 * @param Int          usedHeight The rendered extent along y, in pixels.
	 * @return RasterImage The pixels, top row first.
	 */
	fun readPixels(target: RenderTarget, usedWidth: Int, usedHeight: Int): RasterImage

	/**
	 * The largest render target edge this device can allocate AND draw to, in pixels.
	 *
	 * The smallest of the limits a render target meets on its way through a frame: the texture size, the
	 * renderbuffer size, and the viewport size.  A caller rendering something larger than this splits it
	 * into tiles rather than asking the device for a target it cannot make.
	 *
	 * @return Int The edge, in pixels.
	 */
	fun maxRenderTargetSize(): Int

	/**
	 * The largest texture edge this device can sample, in texels.  An image past it does not upload at all,
	 * so art uploads scale down to it (see createArtTexture).
	 *
	 * @return Int The edge, in texels.
	 */
	fun maxTextureSize(): Int

	/**
	 * The backend's device / driver / version as one line - a startup diagnostic confirming which backend
	 * actually drives the viewport (a hardware driver vs a software rasterizer, say).
	 *
	 * @return String The description.
	 */
	fun describeBackend(): String
}

/**
 * An in-flight asynchronous read-back - an opaque claim ticket for [RenderDevice.pollReadback].
 *
 * One-shot: a ticket yields its pixels exactly once, after which it is spent and the backend has
 * recycled its staging.
 */
public interface ReadbackTicket

/**
 * One frame's recorded work.  Passes run in the order they are begun.
 *
 * A pass that reads what an earlier pass wrote must be separated from it by [barrier].
 */
public interface FrameEncoder {
	/**
	 * Begins a render pass.  End it before beginning another - passes do not nest.
	 *
	 * @param RenderPassSpec spec The target, what to do with its existing contents, and the viewport.
	 * @return RenderPassEncoder The pass encoder.
	 */
	fun beginRenderPass(spec: RenderPassSpec): RenderPassEncoder

	/**
	 * Begins the deform-capture pass (pass 1).
	 *
	 * @param DeformCapturePipeline pipeline The capture pipeline.
	 * @param DeformedPositionStore store    Where the deformed positions land.
	 * @return DeformCapturePassEncoder The pass encoder.
	 */
	fun beginDeformCapturePass(pipeline: DeformCapturePipeline, store: DeformedPositionStore): DeformCapturePassEncoder

	/**
	 * Orders prior writes to [store] before subsequent reads.
	 *
	 * Called only on pose-change frames.  GL issues `glFinish` because WSL d3d12/Mesa does not
	 * reliably order transform-feedback writes before texture reads (and `glMemoryBarrier` does not
	 * cover transform feedback).  Command-buffer backends that track dependencies can treat this as a
	 * no-op.
	 *
	 * @param DeformedPositionStore store The store written before and read after.
	 */
	fun barrier(store: DeformedPositionStore)

	/** Submits the frame. */
	fun endFrame()
}

/**
 * What a render pass does with its target's existing contents on entry.
 *
 * GL needs none of this and ignores it; it is stated because a tile-based GPU cannot infer it, and
 * because it is genuinely free information the renderer already has.  The grid is an opaque full-screen
 * fill that both clears and paints, so its pass is [DontCare] - and on a tile-based GPU that means the
 * tile is never fetched at all.
 */
public enum class LoadAction {
	/** Discard and fill with the clear color. */
	Clear,

	/** Preserve: the pass reads what was already there. */
	Load,

	/** The pass overwrites every pixel, so the previous contents need not be fetched. */
	DontCare,
}

/** Whether a pass's results are kept.  [DontCare] lets a tile-based GPU skip the write-back. */
public enum class StoreAction {
	/** Keep the results. */
	Store,

	/** Discard them. */
	DontCare,
}

/**
 * An axis-aligned pixel rectangle restricting where a pass (or a region resolve) writes.
 *
 * Coordinates follow the read-back convention: (0, 0) is the TOP-LEFT pixel, whatever the backend's
 * framebuffer origin (the GL device converts to its bottom-left origin internally).  Fixing the
 * convention here is what stops every caller having to ask which way up a backend is.
 *
 * @property Int x      Left edge in pixels.
 * @property Int y      Top edge in pixels.
 * @property Int width  Width in pixels (> 0).
 * @property Int height Height in pixels (> 0).
 */
public data class ScissorRect(
	val x: Int,
	val y: Int,
	val width: Int,
	val height: Int,
)

/**
 * One render pass.
 *
 * Every field is explicit because a pass that discovered its own target could not exist on a backend with
 * no bound-framebuffer concept - and because, even on GL, discovering it from ambient state would hide a
 * coupling between the renderer and whoever bound the framebuffer first.
 *
 * @property RenderTarget  colorTarget     The surface this pass writes.
 * @property LoadAction    loadAction      What to do with its existing contents on entry.
 * @property StoreAction   storeAction     Whether to keep the results.
 * @property Float         clearRed        Clear red;   read only when [loadAction] is [LoadAction.Clear].
 * @property Float         clearGreen      Clear green; read only when [loadAction] is [LoadAction.Clear].
 * @property Float         clearBlue       Clear blue;  read only when [loadAction] is [LoadAction.Clear].
 * @property Float         clearAlpha      Clear alpha; read only when [loadAction] is [LoadAction.Clear].
 * @property Int           viewportWidth   The viewport width in pixels.
 * @property Int           viewportHeight  The viewport height in pixels.
 * @property ScissorRect?  scissor         Restricts every write of the pass - the clear included - to the
 *                                         rectangle, for the whole pass (per-pass fixed state, like the target).  Null writes everywhere.
 *                                         The composite path uses this to confine a layer's clear + composite to the subtree's bounds.
 * @property RenderTarget? drawOrderTarget The draw-order target the pass's art draws write as a second
 *                                         draw buffer, each covering fragment its drawable's back-to-front index, or null for a pass that writes
 *                                         none; only the art pipelines write it, every other draw in the pass writes the color target alone.
 * @property Boolean       clearDrawOrder  Whether the pass clears the draw-order target to nothing first
 *                                         (the frame's first art pass); a resumed pass keeps what was written.
 */
public data class RenderPassSpec(
	val colorTarget: RenderTarget,
	val loadAction: LoadAction,
	val viewportWidth: Int,
	val viewportHeight: Int,
	val storeAction: StoreAction = StoreAction.Store,
	val clearRed: Float = 0f,
	val clearGreen: Float = 0f,
	val clearBlue: Float = 0f,
	val clearAlpha: Float = 0f,
	val scissor: ScissorRect? = null,
	val drawOrderTarget: RenderTarget? = null,
	val clearDrawOrder: Boolean = false,
)

/** Records draws into one render pass. */
public interface RenderPassEncoder {
	/**
	 * Binds the pipeline subsequent draws use.  Blend and shader stages are fixed by it.
	 *
	 * @param RenderPipeline pipeline The pipeline.
	 */
	fun setPipeline(pipeline: RenderPipeline)

	/**
	 * Sets the pass-wide world→NDC affine and the screen-space texture divisor.
	 *
	 * The divisor is the ALLOCATED size of the screen-space side textures (mask coverage, composite
	 * layer, destination snapshot) a draw may sample by `gl_FragCoord / screenTexSize` - never the
	 * pass viewport, which lives in [RenderPassSpec].  The two agree only when the side targets are
	 * exactly viewport-sized; with grow-only side targets the divisor is the high-water capacity.
	 *
	 * @param WorldToNdc worldToNdc      The camera affine.
	 * @param Int        screenTexWidth  The sampled side textures' allocated width, in pixels.
	 * @param Int        screenTexHeight The sampled side textures' allocated height, in pixels.
	 */
	fun setCamera(worldToNdc: WorldToNdc, screenTexWidth: Int, screenTexHeight: Int)

	/**
	 * Draws one deforming art mesh.
	 *
	 * @param GpuMesh          mesh     The mesh.
	 * @param DeformUniforms   deform   Its per-pose deform inputs (marshal, do not retain).
	 * @param FragmentUniforms fragment Its appearance (marshal, do not retain).
	 * @param DrawTextures     textures The textures it samples.
	 */
	fun drawPuppetMesh(mesh: GpuMesh, deform: DeformUniforms, fragment: FragmentUniforms, textures: DrawTextures)

	/**
	 * Draws one art mesh from the position store, welding it against its glue partners' positions there.
	 *
	 * @param GpuMesh               mesh             The mesh.
	 * @param DeformedPositionStore store            The puppet's position store, already written for the pose.
	 * @param Int                   baseVertexOffset This mesh's first vertex index in the store.
	 * @param FloatArray            glueIntensities  Per-glue weld intensity, by glue index.
	 * @param FragmentUniforms      fragment         Its appearance (marshal, do not retain).
	 * @param DrawTextures          textures         The textures it samples.
	 */
	fun drawPuppetMeshFromStore(
		mesh: GpuMesh,
		store: DeformedPositionStore,
		baseVertexOffset: Int,
		glueIntensities: FloatArray,
		fragment: FragmentUniforms,
		textures: DrawTextures,
	)

	/**
	 * Draws one image quad of a UV scene (the pipeline must be [PipelinePurpose.AtlasPageDraw]): the unit
	 * square's corners carried into world space by [quadToWorld], textured through the fragment's uvAffine
	 * from the quad's V-flipped unit coordinates (corner (0, 1) samples the image's top-left), or filled with
	 * the fragment's flat color when [texture] is null and the fragment says so.  An atlas page is the quad
	 * diag(W, H) over its whole image; the placement drag's crops and scrims are the others.
	 *
	 * @param GpuTexture?      texture     The image, or null for a flat-color quad.
	 * @param FloatArray       quadToWorld The unit-corner-to-world affine, rows first (m00 m01 m02 m10 m11 m12).
	 * @param FragmentUniforms fragment    Its appearance.
	 */
	fun drawImageQuad(texture: GpuTexture?, quadToWorld: FloatArray, fragment: FragmentUniforms)

	/**
	 * Fills the target with the grid backdrop.
	 *
	 * @param GridUniforms uniforms The grid's inputs.
	 */
	fun drawGrid(uniforms: GridUniforms)

	/**
	 * Composites a rendered layer over the destination, blending in-shader (full-screen triangle;
	 * the pipeline must be [PipelinePurpose.Composite], whose blending is disabled - the shader
	 * computes the whole blend from the layer and the destination snapshot).
	 *
	 * @param CompositeUniforms composite The blend modes, channels, and mask flags (marshal, do not retain).
	 * @param DrawTextures      textures [DrawTextures.compositeLayer] + [DrawTextures.destinationSnapshot],
	 *                                   plus [DrawTextures.maskCoverage] when the composite is clipped.
	 */
	fun drawComposite(composite: CompositeUniforms, textures: DrawTextures)

	/**
	 * Draws one world-origin axis line.
	 *
	 * @param AxisLineUniforms uniforms The line's inputs.
	 */
	fun drawAxisLine(uniforms: AxisLineUniforms)

	/**
	 * Draws the mesh overlay's face fills of one mesh: every triangle in [buffers] as one instance,
	 * positions fetched from [store].  There is no active fill (the active face fills as selected), so a
	 * fill draw is never an active draw.  The bound pipeline must be [PipelinePurpose.OverlayFaceFill] -
	 * never a [PipelinePurpose.PuppetStoreDraw] pipeline, whose encoder latches the puppet's store on the
	 * position unit.
	 *
	 * @param OverlayMeshBuffers    buffers  The mesh's resident overlay buffers.
	 * @param DeformedPositionStore store    The overlay's deformed positions.
	 * @param OverlayDrawUniforms   uniforms The draw's inputs.
	 */
	fun drawOverlayFaceFill(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms)

	/**
	 * Draws the mesh overlay's weight fill of one mesh, as [drawOverlayFaceFill] draws its face fills: every triangle in
	 * the weight ramp's colors, by the weights [RenderDevice.updateOverlayMeshWeights] gave its corners.  The bound
	 * pipeline must be [PipelinePurpose.OverlayWeightFill].
	 *
	 * @param OverlayMeshBuffers    buffers  The mesh's resident overlay buffers, which hold weights.
	 * @param DeformedPositionStore store    The overlay's deformed positions.
	 * @param OverlayDrawUniforms   uniforms The draw's inputs.
	 */
	fun drawOverlayWeightFill(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms)

	/**
	 * Draws the mesh overlay's edges of one mesh, as [drawOverlayFaceFill] draws its fills, or the one
	 * active edge when the uniforms say so; the bound pipeline must be [PipelinePurpose.OverlayEdge].  With
	 * a cull order in the uniforms the draw samples [orderTexture], the frame's draw-order target, at its
	 * own framebuffer pixel and leaves out the edge where a drawable in front of the mesh's own was drawn.
	 *
	 * @param OverlayMeshBuffers    buffers      The mesh's resident overlay buffers.
	 * @param DeformedPositionStore store        The overlay's deformed positions.
	 * @param OverlayDrawUniforms   uniforms     The draw's inputs.
	 * @param GpuTexture?           orderTexture The draw-order texture a culling draw reads, or null for none.
	 */
	fun drawOverlayEdges(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms, orderTexture: GpuTexture? = null)

	/**
	 * Draws the mesh overlay's vertex dots of one mesh: one instance per dotted vertex (the first
	 * [OverlayMeshSpec.vertexDotCount]), the instance index being the vertex index; the bound pipeline must be
	 * [PipelinePurpose.OverlayVertexDot].
	 *
	 * @param OverlayMeshBuffers    buffers  The mesh's resident overlay buffers.
	 * @param DeformedPositionStore store    The overlay's deformed positions.
	 * @param OverlayDrawUniforms   uniforms The draw's inputs.
	 */
	fun drawOverlayVertexDots(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms)

	/**
	 * Draws the mesh overlay's face-centroid dots of one mesh: one instance per run of
	 * [OverlayMeshSpec.trianglesPerFaceDot] triangles, at the centroid of the run's first [OverlayMeshSpec.faceDotCorners]
	 * entry when the mesh has them, else of its own corners, with that triangle's flag; the bound pipeline must be
	 * [PipelinePurpose.OverlayFaceDot].
	 *
	 * @param OverlayMeshBuffers    buffers  The mesh's resident overlay buffers.
	 * @param DeformedPositionStore store    The overlay's deformed positions.
	 * @param OverlayDrawUniforms   uniforms The draw's inputs.
	 */
	fun drawOverlayFaceDots(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms)

	/** Ends the pass. */
	fun end()
}

/** Records the pass-1 deform capture. */
public interface DeformCapturePassEncoder {
	/**
	 * Evaluates the deform for every vertex of [mesh] and writes each result into the store at
	 * [destinationVertexOffset] plus the vertex's index, without drawing.
	 *
	 * GL uses transform feedback (GLES 3.0 copies from buffer into a 2D texture); Metal uses a compute
	 * kernel.
	 *
	 * @param GpuMesh        mesh                    The mesh to deform.
	 * @param DeformUniforms deform                  Its per-pose deform inputs (marshal, do not retain).
	 * @param DrawTextures   textures                Its delta and warp control-point textures.
	 * @param Int            destinationVertexOffset This mesh's base index in the store.
	 * @param Int            vertexCount             How many vertices to capture.
	 */
	fun captureDeformedPositions(
		mesh: GpuMesh,
		deform: DeformUniforms,
		textures: DrawTextures,
		destinationVertexOffset: Int,
		vertexCount: Int,
	)

	/** Ends the pass. */
	fun end()
}