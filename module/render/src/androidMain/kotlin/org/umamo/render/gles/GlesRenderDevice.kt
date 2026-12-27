package org.umamo.render.gles

import org.umamo.format.raster.RasterImage
import org.umamo.render.device.DeformCapturePipeline
import org.umamo.render.device.DeformedPositionStore
import org.umamo.render.device.FrameEncoder
import org.umamo.render.device.GpuMesh
import org.umamo.render.device.GpuTexture
import org.umamo.render.device.MeshSpec
import org.umamo.render.device.OverlayMeshBuffers
import org.umamo.render.device.OverlayMeshSpec
import org.umamo.render.device.ReadbackTicket
import org.umamo.render.device.RenderDevice
import org.umamo.render.device.RenderPipeline
import org.umamo.render.device.RenderPipelineSpec
import org.umamo.render.device.RenderTarget
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.ScissorRect
import org.umamo.render.device.TextureFilter
import org.umamo.render.device.TextureFormat
import org.umamo.render.device.TextureWrap

/**
 * The Android GLES 3.0 [RenderDevice] - a STUB marking the port's entry point; nothing is implemented.
 *
 * The port is a near-transliteration of the desktop `GlRenderDevice` (jvmMain, `org.umamo.render.gl`):
 * the calls are the same, the shared GLSL comes from `org.umamo.render.glsl` with
 * `GlslDialect.Es300`, and `PuppetRenderer` needs no changes at all.  The mechanical difference is
 * binding style - LWJGL statics returning values vs `android.opengl.GLES30`'s out-parameter form
 * (`glGenTextures(1, ids, 0)` instead of `glGenTextures()`).
 *
 * The ONE real divergence is [createDeformedPositionStore].  The desktop device backs the position store
 * with a texture buffer object, and TBOs are GLES 3.2 - the baseline here is 3.0.  The 3.0-clean
 * route:
 *  - Store: a regular RG32F 2D texture, indexed `(index % width, index / width)` via texelFetch.
 *  - Capture: transform feedback IS core in ES 3.0 but can only target a buffer, so pass 1 becomes
 *    TF into a buffer, then buffer → texture via a GL_PIXEL_UNPACK_BUFFER bind + glTexSubImage2D
 *    (both core 3.0).  Do NOT reach for the point-scatter alternative here: rendering INTO an RG32F
 *    target needs EXT_color_buffer_float, which is not core until 3.2 either.
 *  - Shader: `puppetStoreVertexShader(Es300)` still emits `samplerBuffer` and must gain the 2D-texelFetch
 *    variant as part of this port - its `@warning` says so.
 *
 * Everything else - pipelines keyed by `PipelinePurpose`, the pass encoders, `barrier` as glFinish,
 * `readPixels` flipping GL's bottom-up read to the API's top-first contract - carries over as is.
 * Validate against the same oracles the desktop device passes: `GpuDeformValidationTest` and
 * `GpuGlueValidationTest` are the correctness bar, run on-device or on an emulator.
 *
 * The mesh overlay (the Edit-mode wireframe, dots, and fills) is five more pipelines, instanced over a
 * deformed-position store of its own: on this backend the per-instance index, flag, and weight buffers go through
 * glVertexAttribDivisor and glDrawArraysInstanced (core in ES 3.0), and its `samplerBuffer` read needs the
 * same 2D-texelFetch variant as the art's draw from the store.
 */
class GlesRenderDevice : RenderDevice {
	override fun createTexture(
		width: Int,
		height: Int,
		format: TextureFormat,
		filter: TextureFilter,
		pixels: ByteArray?,
		wrap: TextureWrap,
	): GpuTexture =
		TODO("GLES port: transliterate GlRenderDevice.createTexture (GLES30.glGenTextures out-param form)")

	override fun createFloatTexture(width: Int, height: Int, filter: TextureFilter, texels: FloatArray): GpuTexture =
		TODO("GLES port: transliterate GlRenderDevice.createFloatTexture")

	override fun updateFloatTexture(texture: GpuTexture, width: Int, height: Int, texels: FloatArray): Unit =
		TODO("GLES port: transliterate GlRenderDevice.updateFloatTexture (keep the once-per-pose contract)")

	override fun createMesh(spec: MeshSpec): GpuMesh = TODO("GLES port: transliterate GlRenderDevice.createMesh")

	override fun updateMeshPositions(mesh: GpuMesh, restPositions: FloatArray): Unit =
		TODO("GLES port: transliterate GlRenderDevice.updateMeshPositions")

	override fun updateMeshUvs(mesh: GpuMesh, uvs: FloatArray): Unit = TODO("GLES port: transliterate GlRenderDevice.updateMeshUvs")

	override fun createRenderTarget(spec: RenderTargetSpec): RenderTarget =
		TODO("GLES port: transliterate GlRenderDevice.createRenderTarget")

	override fun createDeformedPositionStore(vertexCapacity: Int): DeformedPositionStore =
		TODO("GLES port: THE divergence - RG32F 2D texture store + TF-to-buffer + PBO copy; see the class docblock")

	override fun createRenderPipeline(spec: RenderPipelineSpec): RenderPipeline =
		TODO("GLES port: link from org.umamo.render.glsl with GlslDialect.Es300")

	override fun createDeformCapturePipeline(): DeformCapturePipeline =
		TODO("GLES port: TF program (core in ES 3.0), capture into the store's staging buffer")

	override fun destroyTexture(texture: GpuTexture): Unit = TODO("GLES port")

	override fun destroyMesh(mesh: GpuMesh): Unit = TODO("GLES port")

	override fun destroyRenderTarget(target: RenderTarget): Unit = TODO("GLES port")

	override fun updateDeformedPositions(store: DeformedPositionStore, vertexOffset: Int, positions: FloatArray): Unit =
		TODO("GLES port: glTexSubImage2D over the rows the vertices span in the RG32F 2D-texture store, or glBufferSubData on an ES 3.2 texture buffer")

	override fun destroyDeformedPositionStore(store: DeformedPositionStore): Unit =
		TODO("GLES port: glDeleteTextures + glDeleteBuffers of the store's texture buffer and buffer (texture buffers are core in ES 3.2)")

	override fun createOverlayMeshBuffers(spec: OverlayMeshSpec): OverlayMeshBuffers =
		TODO("GLES port: transliterate GlRenderDevice.createOverlayMeshBuffers (glVertexAttribDivisor and glDrawArraysInstanced are core in ES 3.0)")

	override fun updateOverlayMeshFlags(buffers: OverlayMeshBuffers, vertexFlags: ByteArray, edgeFlags: ByteArray, faceFlags: ByteArray): Unit =
		TODO("GLES port: glBufferSubData on the three flag buffers")

	override fun updateOverlayMeshWeights(buffers: OverlayMeshBuffers, cornerWeights: FloatArray): Unit =
		TODO("GLES port: transliterate GlRenderDevice.updateOverlayMeshWeights (a float attribute at divisor 1 on the face array)")

	override fun destroyOverlayMeshBuffers(buffers: OverlayMeshBuffers): Unit = TODO("GLES port: delete the overlay VAOs and buffers")

	override fun beginFrame(): FrameEncoder = TODO("GLES port: transliterate GlFrameEncoder")

	override fun resolve(source: RenderTarget, destination: RenderTarget, region: ScissorRect?): Unit =
		TODO(
			"GLES port: two branches like desktop GlRenderDevice - region == null is the full-surface " +
				"GL_LINEAR downscale blit (the supersample resolve); region != null is a same-size, top-left-" +
				"origin sub-rect GL_NEAREST copy (the composite snapshot).  glBlitFramebuffer is core in ES 3.0.",
		)

	override fun resolveUsed(
		source: RenderTarget,
		sourceUsedWidth: Int,
		sourceUsedHeight: Int,
		destination: RenderTarget,
		destinationUsedWidth: Int,
		destinationUsedHeight: Int,
		region: ScissorRect?,
	): Unit =
		TODO(
			"GLES port: like resolve but over the bottom-left used regions (passes viewport at the " +
				"origin), flipping a non-null region against the USED height - see desktop GlRenderDevice.",
		)

	override fun beginReadback(target: RenderTarget): ReadbackTicket =
		TODO("GLES port: PBO + fence, same as desktop - GL_PIXEL_PACK_BUFFER and fence sync are core in ES 3.0")

	override fun beginReadback(target: RenderTarget, usedWidth: Int, usedHeight: Int): ReadbackTicket =
		TODO("GLES port: the full-target beginReadback with glReadPixels(0, 0, usedWidth, usedHeight, ...)")

	override fun pollReadback(ticket: ReadbackTicket): RasterImage? =
		TODO("GLES port: clientWaitSync(0) + glMapBufferRange (ES has no glMapBuffer; use the Range form)")

	override fun cancelReadback(ticket: ReadbackTicket): Unit = TODO("GLES port")

	override fun readPixels(target: RenderTarget): RasterImage =
		TODO("GLES port: glReadPixels + flipRowsVertically - GLES reads bottom-up like GL; the API contract is top-first")

	override fun readPixels(target: RenderTarget, usedWidth: Int, usedHeight: Int): RasterImage =
		TODO("GLES port: the full-target readPixels with glReadPixels(0, 0, usedWidth, usedHeight, ...)")

	override fun maxRenderTargetSize(): Int =
		TODO("GLES port: the least of GL_MAX_TEXTURE_SIZE, GL_MAX_RENDERBUFFER_SIZE, and both GL_MAX_VIEWPORT_DIMS")

	override fun maxTextureSize(): Int = TODO("GLES port: GL_MAX_TEXTURE_SIZE")

	override fun describeBackend(): String = TODO("GLES port: GLES20.glGetString(GL_RENDERER / GL_VERSION / GL_VENDOR)")
}