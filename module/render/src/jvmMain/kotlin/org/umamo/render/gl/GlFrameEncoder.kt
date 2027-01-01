package org.umamo.render.gl

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL14
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30
import org.lwjgl.opengl.GL31
import org.umamo.render.device.AxisLineUniforms
import org.umamo.render.device.CompositeUniforms
import org.umamo.render.device.DeformCapturePassEncoder
import org.umamo.render.device.DeformCapturePipeline
import org.umamo.render.device.DeformUniforms
import org.umamo.render.device.DeformedPositionStore
import org.umamo.render.device.DrawTextures
import org.umamo.render.device.FragmentUniforms
import org.umamo.render.device.FrameEncoder
import org.umamo.render.device.GpuMesh
import org.umamo.render.device.GpuTexture
import org.umamo.render.device.GridUniforms
import org.umamo.render.device.LoadAction
import org.umamo.render.device.OverlayDrawUniforms
import org.umamo.render.device.OverlayMeshBuffers
import org.umamo.render.device.PipelineBlend
import org.umamo.render.device.RenderPassEncoder
import org.umamo.render.device.RenderPassSpec
import org.umamo.render.device.RenderPipeline
import org.umamo.render.device.TextureFilter
import org.umamo.render.device.TextureWrap
import org.umamo.render.device.WorldToNdc
import org.umamo.render.glsl.MAX_BLEND_CORNERS
import org.umamo.render.glsl.MAX_CORNERS
import org.umamo.render.glsl.UNIT_ATLAS
import org.umamo.render.glsl.UNIT_CP
import org.umamo.render.glsl.UNIT_DELTA
import org.umamo.render.glsl.UNIT_DEST
import org.umamo.render.glsl.UNIT_DRAW_ORDER
import org.umamo.render.glsl.UNIT_LAYER
import org.umamo.render.glsl.UNIT_MASK
import org.umamo.render.glsl.UNIT_POSITION
import java.nio.FloatBuffer
import java.nio.IntBuffer

// The two-buffer draw list of an order pass's art draws, and the order a clear writes: nothing.
private val BOTH_DRAW_BUFFERS: IntBuffer = BufferUtils.createIntBuffer(2).put(GL30.GL_COLOR_ATTACHMENT0).put(GL30.GL_COLOR_ATTACHMENT1).flip()
private val ZERO_ORDER: FloatBuffer = BufferUtils.createFloatBuffer(4).put(0f).put(0f).put(0f).put(0f).flip()

/** The vertices one instanced face-fill instance draws: its triangle. */
private const val FACE_VERTICES = 3

/** The vertices one instanced band or dot instance draws: a quad as two triangles. */
private const val QUAD_VERTICES = 6

/**
 * OpenGL implementation of [FrameEncoder].
 *
 * GL has no command buffer, so recorded calls execute immediately against the current context.
 *
 * @param Int emptyVao Bound VAO for attribute-less draws (core profile requires one for `gl_VertexID` draws).
 */
internal class GlFrameEncoder(private val emptyVao: Int) : FrameEncoder {
	override fun beginRenderPass(spec: RenderPassSpec): RenderPassEncoder {
		val target = spec.colorTarget as GlRenderTarget
		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target.framebuffer)
		GL11.glViewport(0, 0, spec.viewportWidth, spec.viewportHeight)
		val scissor = spec.scissor

		if (scissor != null) {
			// The spec's rect is top-left-origin (the read-back convention); GL scissors bottom-up.
			GL11.glEnable(GL11.GL_SCISSOR_TEST)
			GL11.glScissor(scissor.x, spec.viewportHeight - scissor.y - scissor.height, scissor.width, scissor.height)
		} else {
			GL11.glDisable(GL11.GL_SCISSOR_TEST)
		}

		// Detach the draw-order attachment when unused so passes that sample it never leave it bound.
		// Track framebuffer state on the target to skip redundant attachment and draw-buffer calls.
		val order = spec.drawOrderTarget as GlRenderTarget?

		if (order !== target.attachedDrawOrder) {
			if (order == null) {
				listDrawBuffers(target, both = false)
			}

			GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT1, GL11.GL_TEXTURE_2D, order?.colorTexture ?: 0, 0)
			target.attachedDrawOrder = order
		}

		if (spec.loadAction == LoadAction.Clear) {
			// Clear only the color attachment so existing draw-order values remain intact.
			listDrawBuffers(target, both = false)
			GL11.glClearColor(spec.clearRed, spec.clearGreen, spec.clearBlue, spec.clearAlpha)
			GL11.glClear(GL11.GL_COLOR_BUFFER_BIT)
		}

		if (order != null && spec.clearDrawOrder) {
			// Cleared through its draw-buffer slot, so the color target's own load action is untouched.
			listDrawBuffers(target, both = true)
			GL30.glClearBufferfv(GL11.GL_COLOR, 1, ZERO_ORDER)
		}

		// Load preserves the target's contents (a bound FBO already holds them); DontCare needs no work on
		// GL - the pass overwrites every pixel, which a tile-based backend would exploit but GL cannot.
		return GlRenderPassEncoder(emptyVao, target, hasDrawOrder = order != null)
	}

	override fun beginDeformCapturePass(pipeline: DeformCapturePipeline, store: DeformedPositionStore): DeformCapturePassEncoder {
		val glPipeline = pipeline as GlDeformCapturePipeline
		GL20.glUseProgram(glPipeline.program)
		GL20.glUniform1i(glPipeline.locations.deltaTex, UNIT_DELTA)
		GL20.glUniform1i(glPipeline.locations.cpTex, UNIT_CP)
		// Discard the rasterizer: the capture writes positions via transform feedback and draws nothing.
		GL11.glEnable(GL30.GL_RASTERIZER_DISCARD)

		return GlDeformCapturePassEncoder(glPipeline, store as GlDeformedPositionStore)
	}

	override fun barrier(store: DeformedPositionStore) {
		// Full sync because Mesa/d3d12 does not order transform-feedback writes before texture-buffer reads.
		GL11.glFinish()
	}

	override fun endFrame() {
		// Calls execute immediately on GL.
	}
}

/**
 * Records draws into one GL render pass.
 *
 * @param Int            emptyVao     A bound VAO for the attribute-less draws.
 * @param GlRenderTarget target       The target the pass draws into, whose framebuffer's draw-buffer list the
 *                                    pipeline binds keep in step with what each program writes.
 * @param Boolean        hasDrawOrder Whether the pass carries a draw-order target as its second draw buffer, which
 *                                    the art pipelines write and every other pipeline leaves out of its draw-buffer list.
 */
internal class GlRenderPassEncoder(private val emptyVao: Int, private val target: GlRenderTarget, private val hasDrawOrder: Boolean = false) : RenderPassEncoder {
	private var pipeline: GlRenderPipeline? = null
	private val current: GlRenderPipeline get() = pipeline ?: error("setPipeline before drawing")

	// Re-upload per-program camera and store state only when the program switches.
	private var cameraApplied = false
	private var storeStateApplied = false

	// The deformed-position store the overlay draws currently sample: re-bound only when a draw hands in
	// a different one, since the overlay's own store differs from the puppet's store on the same unit.
	private var overlayStoreBound: GlDeformedPositionStore? = null

	// Scratch for the three overlay colors, reused across draws.
	private val overlayColorScratch = BufferUtils.createFloatBuffer(4)

	// Scratch for the corner uniform arrays, reused across draws so the per-draw marshalling never allocates.
	private val cornerCellScratch = BufferUtils.createIntBuffer(MAX_CORNERS)
	private val cornerWeightScratch = BufferUtils.createFloatBuffer(MAX_CORNERS)

	override fun setPipeline(pipeline: RenderPipeline) {
		val glPipeline = pipeline as GlRenderPipeline

		if (glPipeline === this.pipeline) {
			return // already bound: program, blend, and samplers are all still in effect
		}

		this.pipeline = glPipeline
		cameraApplied = false
		storeStateApplied = false
		overlayStoreBound = null
		GL20.glUseProgram(glPipeline.program)
		applyBlend(glPipeline.blend)
		applyCull(glPipeline.cullBackFaces)
		// Include the second draw buffer only for art pipelines inside an order pass.
		listDrawBuffers(target, both = hasDrawOrder && glPipeline.writesDrawOrder)
		// Sampler → texture unit is constant per program; -1 for a sampler the program lacks is a no-op.
		val locations = glPipeline.locations
		GL20.glUniform1i(locations.atlas, UNIT_ATLAS)
		GL20.glUniform1i(locations.maskTexture, UNIT_MASK)
		GL20.glUniform1i(locations.deltaTex, UNIT_DELTA)
		GL20.glUniform1i(locations.cpTex, UNIT_CP)
		GL20.glUniform1i(locations.positionBuffer, UNIT_POSITION)
		GL20.glUniform1i(locations.layerTexture, UNIT_LAYER)
		GL20.glUniform1i(locations.destTexture, UNIT_DEST)
		GL20.glUniform1i(locations.orderTexture, UNIT_DRAW_ORDER)
	}

	override fun setCamera(worldToNdc: WorldToNdc, screenTexWidth: Int, screenTexHeight: Int) {
		if (cameraApplied) {
			return // the current program already holds this pass's camera (constant across the pass)
		}

		cameraApplied = true
		val locations = current.locations
		GL20.glUniform4f(locations.worldToNdc, worldToNdc.scaleX, worldToNdc.scaleY, worldToNdc.offsetX, worldToNdc.offsetY)
		GL20.glUniform2f(locations.screenTexSize, screenTexWidth.toFloat(), screenTexHeight.toFloat())
	}

	override fun drawPuppetMesh(mesh: GpuMesh, deform: DeformUniforms, fragment: FragmentUniforms, textures: DrawTextures) {
		marshalDeformUniforms(current.locations, deform, textures, cornerCellScratch, cornerWeightScratch)
		setFragmentUniforms(current, fragment, textures)
		val glMesh = mesh as GlMesh
		GL30.glBindVertexArray(glMesh.vao)
		GL11.glDrawElements(GL11.GL_TRIANGLES, glMesh.indexCount, GL11.GL_UNSIGNED_INT, 0L)
	}

	override fun drawPuppetMeshFromStore(
		mesh: GpuMesh,
		store: DeformedPositionStore,
		baseVertexOffset: Int,
		glueIntensities: FloatArray,
		fragment: FragmentUniforms,
		textures: DrawTextures,
	) {
		val locations = current.locations

		// The weld intensities and the position texture buffer are constant across the pass, so bind them
		// once per bind of the store-draw program, not per draw.
		if (!storeStateApplied) {
			storeStateApplied = true
			GL20.glUniform1fv(locations.glueIntensity, glueIntensities)
			GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT_POSITION)
			GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, (store as GlDeformedPositionStore).textureBuffer)
		}

		GL20.glUniform1i(locations.baseOffset, baseVertexOffset)
		setFragmentUniforms(current, fragment, textures)
		val glMesh = mesh as GlMesh
		GL30.glBindVertexArray(glMesh.vao)
		GL11.glDrawElements(GL11.GL_TRIANGLES, glMesh.indexCount, GL11.GL_UNSIGNED_INT, 0L)
	}

	override fun drawImageQuad(texture: GpuTexture?, quadToWorld: FloatArray, fragment: FragmentUniforms) {
		val locations = current.locations
		GL20.glUniform3f(locations.quadRow0, quadToWorld[0], quadToWorld[1], quadToWorld[2])
		GL20.glUniform3f(locations.quadRow1, quadToWorld[3], quadToWorld[4], quadToWorld[5])
		setFragmentUniforms(current, fragment, DrawTextures().also { it.atlas = texture })
		GL30.glBindVertexArray(emptyVao)
		GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4)
	}

	override fun drawComposite(composite: CompositeUniforms, textures: DrawTextures) {
		val locations = current.locations
		GL20.glUniform1i(locations.colorMode, composite.colorMode)
		GL20.glUniform1i(locations.alphaMode, composite.alphaMode)
		GL20.glUniform1f(locations.opacity, composite.opacity)
		GL20.glUniform3f(locations.multiplyColor, composite.multiplyRed, composite.multiplyGreen, composite.multiplyBlue)
		GL20.glUniform3f(locations.screenColor, composite.screenRed, composite.screenGreen, composite.screenBlue)
		GL20.glUniform1i(locations.useMask, if (composite.useMask) 1 else 0)
		GL20.glUniform1i(locations.invertMask, if (composite.invertMask) 1 else 0)
		textures.compositeLayer?.let { bindTexture2D(UNIT_LAYER, it) }
		textures.destinationSnapshot?.let { bindTexture2D(UNIT_DEST, it) }

		if (composite.useMask) {
			textures.maskCoverage?.let { bindTexture2D(UNIT_MASK, it) }
		}

		GL30.glBindVertexArray(emptyVao)
		GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3)
	}

	override fun drawGrid(uniforms: GridUniforms) {
		val locations = current.locations
		val affine = uniforms.worldToNdc
		GL20.glUniform4f(locations.worldToNdc, affine.scaleX, affine.scaleY, affine.offsetX, affine.offsetY)
		GL20.glUniform2f(locations.viewportSize, uniforms.viewportWidth.toFloat(), uniforms.viewportHeight.toFloat())
		GL20.glUniform2f(locations.majorSpacing, uniforms.majorSpacingX, uniforms.majorSpacingY)
		GL20.glUniform2f(locations.gridOrigin, uniforms.originX, uniforms.originY)
		GL20.glUniform1f(locations.subdivisions, uniforms.subdivisions.toFloat())
		GL20.glUniform1f(locations.lineWidthPx, uniforms.lineWidthPx)
		val colors = uniforms.colors
		GL20.glUniform3f(locations.backgroundColor, colors.backgroundRed, colors.backgroundGreen, colors.backgroundBlue)
		GL20.glUniform3f(locations.majorColor, colors.majorRed, colors.majorGreen, colors.majorBlue)
		GL20.glUniform3f(locations.minorColor, colors.minorRed, colors.minorGreen, colors.minorBlue)
		val surface = uniforms.surface
		GL20.glUniform1i(locations.useSurface, if (surface != null) 1 else 0)

		if (surface != null) {
			GL20.glUniform4f(locations.surfaceBounds, surface.minX, surface.minY, surface.minX + surface.width, surface.minY + surface.height)
			GL20.glUniform3f(locations.surroundColor, colors.surroundRed, colors.surroundGreen, colors.surroundBlue)
			GL20.glUniform3f(locations.frameColor, colors.frameRed, colors.frameGreen, colors.frameBlue)
			GL20.glUniform1f(locations.frameWidthPx, uniforms.frameWidthPx)
		}

		GL30.glBindVertexArray(emptyVao)
		GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3)
	}

	override fun drawAxisLine(uniforms: AxisLineUniforms) {
		val locations = current.locations
		GL20.glUniform1f(locations.linePositionNdc, uniforms.linePositionNdc)
		GL20.glUniform1f(locations.lineVertical, if (uniforms.vertical) 1f else 0f)
		GL20.glUniform3f(locations.lineColor, uniforms.red, uniforms.green, uniforms.blue)
		GL30.glBindVertexArray(emptyVao)
		GL11.glDrawArrays(GL11.GL_LINES, 0, 2)
	}

	override fun drawOverlayFaceFill(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms) {
		val glBuffers = buffers as GlOverlayMeshBuffers
		drawOverlay(glBuffers.faceVao, glBuffers.faceCount, FACE_VERTICES, store, uniforms)
	}

	override fun drawOverlayWeightFill(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms) {
		val glBuffers = buffers as GlOverlayMeshBuffers

		if (glBuffers.faceWeightVbo != 0) {
			drawOverlay(glBuffers.faceVao, glBuffers.faceCount, FACE_VERTICES, store, uniforms)
		}
	}

	override fun drawOverlayEdges(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms, orderTexture: GpuTexture?) {
		val glBuffers = buffers as GlOverlayMeshBuffers
		drawOverlay(glBuffers.edgeVao, glBuffers.edgeCount, QUAD_VERTICES, store, uniforms, orderTexture)
	}

	override fun drawOverlayVertexDots(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms) {
		val glBuffers = buffers as GlOverlayMeshBuffers
		drawOverlay(glBuffers.vertexVao, glBuffers.vertexDotCount, QUAD_VERTICES, store, uniforms)
	}

	override fun drawOverlayFaceDots(buffers: OverlayMeshBuffers, store: DeformedPositionStore, uniforms: OverlayDrawUniforms) {
		val glBuffers = buffers as GlOverlayMeshBuffers
		val dotsHaveOwnCorners = glBuffers.faceDotVao != 0
		drawOverlay(
			if (dotsHaveOwnCorners) glBuffers.faceDotVao else glBuffers.faceVao,
			if (dotsHaveOwnCorners) glBuffers.faceDotCount else glBuffers.faceCount,
			QUAD_VERTICES,
			store,
			uniforms,
		)
	}

	/**
	 * Executes one overlay draw by binding the store on the position unit, setting uniforms, and issuing the instanced draw over the
	 * domain's VAO - or, for an active draw, one un-instanced primitive whose instance-0 attributes the
	 * shader reads and ignores.  A domain the mesh lacks (VAO 0) draws nothing.
	 *
	 * @param Int                   vao                 The domain's VAO, or 0.
	 * @param Int                   instanceCount       The domain's primitive count.
	 * @param Int                   verticesPerInstance Three for a fill, six for a band or a dot quad.
	 * @param DeformedPositionStore store               The overlay's deformed positions.
	 * @param OverlayDrawUniforms   uniforms            The draw's inputs.
	 * @param GpuTexture?           orderTexture        The draw-order texture a culling edge draw reads, or null.
	 */
	private fun drawOverlay(vao: Int, instanceCount: Int, verticesPerInstance: Int, store: DeformedPositionStore, uniforms: OverlayDrawUniforms, orderTexture: GpuTexture? = null) {
		if (vao == 0) {
			return
		}

		val glStore = store as GlDeformedPositionStore

		if (overlayStoreBound !== glStore) {
			overlayStoreBound = glStore
			GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT_POSITION)
			GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, glStore.textureBuffer)
		}

		val locations = current.locations
		GL20.glUniform2f(locations.viewportSize, uniforms.viewportWidth, uniforms.viewportHeight)
		GL20.glUniform1i(locations.baseOffset, uniforms.baseOffset)
		GL20.glUniform1f(locations.sizePx, uniforms.sizePx)
		GL20.glUniform1i(locations.fillIdle, if (uniforms.fillIdle) 1 else 0)
		GL20.glUniform1i(locations.activeDraw, if (uniforms.activeDraw) 1 else 0)
		GL20.glUniform3i(locations.activeIndices, uniforms.activeIndexA, uniforms.activeIndexB, uniforms.activeIndexC)
		setOverlayColor(locations.idleColor, uniforms.idleColor)
		setOverlayColor(locations.selectedColor, uniforms.selectedColor)
		setOverlayColor(locations.activeColor, uniforms.activeColor)
		GL20.glUniform1f(locations.backAlpha, uniforms.backAlpha)
		// The edge program alone declares the first of these, the weight fill's the next three, the face fill's and the
		// dots' the one after, and the dots' the last; the others resolve -1, a no-op.
		GL20.glUniform1i(locations.cullOrder, uniforms.cullOrder)
		GL20.glUniform1f(locations.weightOpacity, uniforms.weightOpacity)
		setOverlayColor(locations.zeroWeightColor, uniforms.zeroWeightColor)
		GL20.glUniform1f(locations.zeroWeightCeiling, uniforms.zeroWeightCeiling)
		GL20.glUniform1i(locations.warningDraw, if (uniforms.warningDraw) 1 else 0)
		GL20.glUniform1f(locations.holeRadiusPx, uniforms.holeRadiusPx)

		if (orderTexture != null) {
			bindTexture2D(UNIT_DRAW_ORDER, orderTexture)
		}

		GL30.glBindVertexArray(vao)

		if (uniforms.activeDraw) {
			GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, verticesPerInstance)
		} else if (instanceCount > 0) {
			GL31.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, verticesPerInstance, instanceCount)
		}
	}

	/**
	 * Sets one straight-RGBA overlay color uniform.
	 *
	 * @param Int        location The uniform location.
	 * @param FloatArray color    The four components.
	 */
	private fun setOverlayColor(location: Int, color: FloatArray) {
		overlayColorScratch.clear()
		overlayColorScratch.put(color, 0, 4)
		overlayColorScratch.flip()
		GL20.glUniform4fv(location, overlayColorScratch)
	}

	override fun end() {
		GL30.glBindVertexArray(0)
		GL20.glUseProgram(0)
		// Disable scissor so subsequent resolves and read-backs stay unclipped.
		GL11.glDisable(GL11.GL_SCISSOR_TEST)
	}

	/**
	 * Sets a draw's fragment uniforms and binds its atlas / mask textures when present.
	 *
	 * @param GlRenderPipeline pipeline The bound pipeline, whose uniform locations are used.
	 * @param FragmentUniforms fragment The draw's fragment uniform values.
	 * @param DrawTextures     textures The draw's atlas and mask textures.
	 */
	private fun setFragmentUniforms(pipeline: GlRenderPipeline, fragment: FragmentUniforms, textures: DrawTextures) {
		val locations = pipeline.locations
		GL20.glUniform1i(locations.useTexture, if (fragment.useTexture) 1 else 0)
		val atlas = textures.atlas

		if (fragment.useTexture && atlas != null) {
			bindTexture2D(UNIT_ATLAS, atlas)
			// The shader filters linear art itself, past the sampler, so it is told what the sampler would do.
			val glAtlas = atlas as GlTexture
			GL20.glUniform1i(locations.atlasLinear, if (glAtlas.filter == TextureFilter.Linear) 1 else 0)
			GL20.glUniform1i(locations.atlasTransparentBorder, if (glAtlas.wrap == TextureWrap.ClampToTransparentBorder) 1 else 0)
		} else {
			GL20.glUniform4f(locations.drawColor, fragment.colorRed, fragment.colorGreen, fragment.colorBlue, fragment.colorAlpha)
		}

		GL20.glUniform1f(locations.opacity, fragment.opacity)
		GL20.glUniform3f(locations.multiplyColor, fragment.multiplyRed, fragment.multiplyGreen, fragment.multiplyBlue)
		GL20.glUniform3f(locations.screenColor, fragment.screenRed, fragment.screenGreen, fragment.screenBlue)
		GL20.glUniform1f(locations.highlight, fragment.highlight)
		GL20.glUniform3f(locations.highlightColor, fragment.highlightRed, fragment.highlightGreen, fragment.highlightBlue)
		GL20.glUniform1i(locations.drawOrder, fragment.drawOrder)
		GL20.glUniform1f(locations.orderOpacity, fragment.orderOpacity)
		// Uniforms not declared by the active program resolve to -1, which glUniform ignores.
		GL20.glUniform3f(locations.uvAffineRow0, fragment.uvAffine[0], fragment.uvAffine[1], fragment.uvAffine[2])
		GL20.glUniform3f(locations.uvAffineRow1, fragment.uvAffine[3], fragment.uvAffine[4], fragment.uvAffine[5])
		GL20.glUniform1i(locations.useMask, if (fragment.useMask) 1 else 0)
		GL20.glUniform1i(locations.invertMask, if (fragment.invertMask) 1 else 0)

		if (fragment.useMask) {
			textures.maskCoverage?.let { bindTexture2D(UNIT_MASK, it) }
		}
	}
}

/**
 * Records pass-1 deform capture into the shared position store.
 *
 * Contiguous captures share one transform-feedback session to avoid per-mesh pipeline drains.
 */
internal class GlDeformCapturePassEncoder(
	private val pipeline: GlDeformCapturePipeline,
	private val store: GlDeformedPositionStore,
) : DeformCapturePassEncoder {
	private val cornerCellScratch = BufferUtils.createIntBuffer(MAX_CORNERS)
	private val cornerWeightScratch = BufferUtils.createFloatBuffer(MAX_CORNERS)

	// The vertex index the open feedback session writes next, or -1 while none is open.
	private var feedbackCursor = -1

	override fun captureDeformedPositions(
		mesh: GpuMesh,
		deform: DeformUniforms,
		textures: DrawTextures,
		destinationVertexOffset: Int,
		vertexCount: Int,
	) {
		marshalDeformUniforms(pipeline.locations, deform, textures, cornerCellScratch, cornerWeightScratch)
		GL30.glBindVertexArray((mesh as GlMesh).vao)

		if (feedbackCursor != destinationVertexOffset) {
			closeSession()
			// The range runs to the store's end, so the session's later appends land inside it; feedback never
			// writes past a range, so the store's capacity bounds the writes as it did per mesh.
			GL30.glBindBufferRange(
				GL30.GL_TRANSFORM_FEEDBACK_BUFFER,
				0,
				store.buffer,
				destinationVertexOffset.toLong() * 2 * Float.SIZE_BYTES,
				(store.vertexCapacity - destinationVertexOffset).toLong() * 2 * Float.SIZE_BYTES,
			)
			GL30.glBeginTransformFeedback(GL11.GL_POINTS)
			feedbackCursor = destinationVertexOffset
		}

		GL11.glDrawArrays(GL11.GL_POINTS, 0, vertexCount)
		feedbackCursor += vertexCount
	}

	override fun end() {
		closeSession()
		GL11.glDisable(GL30.GL_RASTERIZER_DISCARD)
	}

	/** Ends the open feedback session, if any. */
	private fun closeSession() {
		if (feedbackCursor >= 0) {
			GL30.glEndTransformFeedback()
			feedbackCursor = -1
		}
	}
}

/**
 * Marshals per-pose deform uniforms and binds the delta (and optional warp control-point) texture.
 *
 * Shared by pass-1 capture and pass-2 draw so both paths feed identical inputs to `DEFORM_GLSL`.
 *
 * @param GlUniformLocations locations           The bound program's uniform locations.
 * @param DeformUniforms     deform              The per-pose deform inputs.
 * @param DrawTextures       textures            The delta and (warp) control-point textures to bind.
 * @param IntBuffer          cornerCellScratch   Reused scratch for the corner-cell uniform array.
 * @param FloatBuffer        cornerWeightScratch Reused scratch for the corner-weight uniform array.
 */
private fun marshalDeformUniforms(
	locations: GlUniformLocations,
	deform: DeformUniforms,
	textures: DrawTextures,
	cornerCellScratch: IntBuffer,
	cornerWeightScratch: FloatBuffer,
) {
	val cornerCount = minOf(MAX_CORNERS, deform.cornerCount)
	cornerCellScratch.clear()
	cornerWeightScratch.clear()

	for (cornerIndex in 0 until cornerCount) {
		cornerCellScratch.put(deform.cornerCell[cornerIndex])
		cornerWeightScratch.put(deform.cornerWeight[cornerIndex])
	}

	cornerCellScratch.flip()
	cornerWeightScratch.flip()
	GL20.glUniform1i(locations.cornerCount, cornerCount)
	GL20.glUniform1iv(locations.cornerCell, cornerCellScratch)
	GL20.glUniform1fv(locations.cornerWeight, cornerWeightScratch)
	// Skip the blend-shape array uploads entirely for the zero-blend common case.
	val blendCount = minOf(MAX_BLEND_CORNERS, deform.blendCount)
	GL20.glUniform1i(locations.blendCount, blendCount)

	if (blendCount > 0) {
		GL20.glUniform1iv(locations.blendCell, deform.blendCell)
		GL20.glUniform1fv(locations.blendWeight, deform.blendWeight)
	}

	GL20.glUniform1i(locations.deltaColumns, deform.deltaColumns)
	GL20.glUniform1i(locations.parentType, deform.parentType)

	if (deform.parentType == 1) {
		GL20.glUniform1fv(locations.rot, deform.rotation)
	} else if (deform.parentType == 2) {
		GL20.glUniform1i(locations.warpCols, deform.warpColumns)
		GL20.glUniform1i(locations.warpRows, deform.warpRows)
		GL20.glUniform1i(locations.warpBilinear, if (deform.warpBilinear) 1 else 0)
		textures.warpControlPoints?.let { bindTexture2D(UNIT_CP, it) }
	}

	textures.deltaTexture?.let { bindTexture2D(UNIT_DELTA, it) }
}

/**
 * Sets the bound framebuffer's draw-buffer list to both attachments or to the color target alone, issuing
 * the call only when [target]'s list is the other one, since a draw-buffer change can make the driver
 * validate the framebuffer again.  [target]'s framebuffer must be the one bound.
 *
 * @param GlRenderTarget target The bound target, which records the list it is left with.
 * @param Boolean        both   True for both attachments, false for the color target alone.
 */
private fun listDrawBuffers(target: GlRenderTarget, both: Boolean) {
	if (both == target.listsBothDrawBuffers) {
		return
	}

	target.listsBothDrawBuffers = both

	if (both) {
		GL20.glDrawBuffers(BOTH_DRAW_BUFFERS)
	} else {
		GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0)
	}
}

/**
 * Binds [texture] to the given texture unit as a 2D texture.
 *
 * @param Int        unit    The texture unit, counted from zero.
 * @param GpuTexture texture The texture to bind.
 */
private fun bindTexture2D(unit: Int, texture: GpuTexture) {
	GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit)
	GL11.glBindTexture(GL11.GL_TEXTURE_2D, (texture as GlTexture).handle)
}

/**
 * Sets face-culling state for a pipeline.  Front faces are clockwise in the renderer's Y-negated
 * world space, inferred from corpus rest meshes (not yet cross-checked against the official editor).
 *
 * @param Boolean cullBackFaces True to cull back faces; false leaves the mesh double-sided.
 */
private fun applyCull(cullBackFaces: Boolean) {
	if (cullBackFaces) {
		GL11.glEnable(GL11.GL_CULL_FACE)
		GL11.glFrontFace(GL11.GL_CW)
		GL11.glCullFace(GL11.GL_BACK)
	} else {
		GL11.glDisable(GL11.GL_CULL_FACE)
	}
}

/**
 * Sets the fixed-function blend state for a pipeline's blend mode.
 *
 * @param PipelineBlend blend The pipeline's blend mode.
 */
private fun applyBlend(blend: PipelineBlend) {
	when (blend) {
		PipelineBlend.Opaque -> {
			GL11.glDisable(GL11.GL_BLEND)
		}

		PipelineBlend.Normal -> {
			GL11.glEnable(GL11.GL_BLEND)
			GL14.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA)
		}

		PipelineBlend.Additive -> {
			GL11.glEnable(GL11.GL_BLEND)
			GL14.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE)
		}

		PipelineBlend.Multiply -> {
			GL11.glEnable(GL11.GL_BLEND)
			GL14.glBlendFuncSeparate(GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE)
		}
	}
}