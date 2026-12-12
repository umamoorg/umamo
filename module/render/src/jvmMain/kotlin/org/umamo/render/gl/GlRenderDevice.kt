package org.umamo.render.gl

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL21
import org.lwjgl.opengl.GL30
import org.lwjgl.opengl.GL31
import org.lwjgl.opengl.GL32
import org.lwjgl.opengl.GL33
import org.umamo.format.raster.RasterImage
import org.umamo.render.device.DeformCapturePipeline
import org.umamo.render.device.DeformedPositionStore
import org.umamo.render.device.FrameEncoder
import org.umamo.render.device.GpuMesh
import org.umamo.render.device.GpuTexture
import org.umamo.render.device.MeshSpec
import org.umamo.render.device.OverlayMeshBuffers
import org.umamo.render.device.OverlayMeshSpec
import org.umamo.render.device.PipelinePurpose
import org.umamo.render.device.ReadbackTicket
import org.umamo.render.device.RenderDevice
import org.umamo.render.device.RenderPipeline
import org.umamo.render.device.RenderPipelineSpec
import org.umamo.render.device.RenderTarget
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.ScissorRect
import org.umamo.render.device.SkinBlendPipeline
import org.umamo.render.device.TextureFilter
import org.umamo.render.device.TextureFormat
import org.umamo.render.device.TextureWrap
import org.umamo.render.glsl.GlslDialect
import org.umamo.render.glsl.MAX_SKIN_SOURCES
import org.umamo.render.glsl.OverlayShape
import org.umamo.render.glsl.atlasPageVertexShader
import org.umamo.render.glsl.axisFragmentShader
import org.umamo.render.glsl.axisVertexShader
import org.umamo.render.glsl.compositeFragmentShader
import org.umamo.render.glsl.compositeVertexShader
import org.umamo.render.glsl.gridFragmentShader
import org.umamo.render.glsl.gridVertexShader
import org.umamo.render.glsl.overlayDotVertexShader
import org.umamo.render.glsl.overlayEdgeVertexShader
import org.umamo.render.glsl.overlayFaceFillVertexShader
import org.umamo.render.glsl.overlayFragmentShader
import org.umamo.render.glsl.puppetFragmentShader
import org.umamo.render.glsl.puppetStoreVertexShader
import org.umamo.render.glsl.puppetVertexShader
import org.umamo.render.glsl.skinBlendVertexShader
import org.umamo.render.glsl.tfDeformVertexShader
import org.umamo.render.glsl.tfDiscardFragmentShader
import org.umamo.render.puppet.GlueVertexAttributes
import org.umamo.render.puppet.SkinVertexAttributes
import org.umamo.render.puppet.flipRowsVertically
import java.nio.ByteBuffer

/** This backend is desktop OpenGL 3.3 core; the shared GLSL is emitted for it. */
private val DIALECT = GlslDialect.Core330

/**
 * The desktop OpenGL 3.3 core [RenderDevice], over LWJGL.
 *
 * This is where the GL lives.  Everything above it - the puppet renderer, the eval, the pose resolution -
 * is backend-neutral, so a second backend is a second device rather than a second renderer.  Every method
 * assumes a GL context is current on the calling thread; the host makes it so.
 *
 * A near-transliteration of this becomes the Android GLES 3.0 device: the calls are the same, differing
 * only in binding style (LWJGL statics vs the GLES out-param form) and the one place GLES 3.0 lacks a
 * texture buffer (the puppet's and the overlay's stores, [createDeformedPositionStore], where the GLES port repacks
 * as a 2D texture behind [DeformedPositionStore]).
 */
class GlRenderDevice : RenderDevice {
	// An empty VAO for the attribute-less draws (grid, axis lines, image quads): a core profile still
	// requires a bound VAO even when the vertex shader synthesises its positions from gl_VertexID.
	private var emptyVao = 0

	// Pipelines are immutable and reused every frame, so they are cached by their spec rather than rebuilt.
	private val renderPipelines = HashMap<RenderPipelineSpec, GlRenderPipeline>()
	private var deformCapturePipeline: GlDeformCapturePipeline? = null
	private var skinBlendPipeline: GlSkinBlendPipeline? = null

	/**
	 * The vertex array with no attributes, created on first use.
	 *
	 * @return Int The vertex array's name.
	 */
	private fun ensureEmptyVao(): Int {
		if (emptyVao == 0) {
			emptyVao = GL30.glGenVertexArrays()
		}

		return emptyVao
	}

	override fun createTexture(
		width: Int,
		height: Int,
		format: TextureFormat,
		filter: TextureFilter,
		pixels: ByteArray?,
		wrap: TextureWrap,
	): GpuTexture {
		val handle = GL11.glGenTextures()
		GL11.glBindTexture(GL11.GL_TEXTURE_2D, handle)
		setTextureParameters(filter, wrap)
		val pixelBuffer =
			pixels?.let {
				BufferUtils.createByteBuffer(it.size).apply {
					put(it)
					flip()
				}
			}
		GL11.glTexImage2D(
			GL11.GL_TEXTURE_2D,
			0,
			internalFormatOf(format),
			width,
			height,
			0,
			pixelFormatOf(format),
			pixelTypeOf(format),
			pixelBuffer,
		)

		return GlTexture(handle, filter, wrap)
	}

	override fun createFloatTexture(width: Int, height: Int, filter: TextureFilter, texels: FloatArray): GpuTexture {
		val handle = GL11.glGenTextures()
		GL11.glBindTexture(GL11.GL_TEXTURE_2D, handle)
		setTextureParameters(filter, TextureWrap.ClampToEdge)
		val texelBuffer =
			BufferUtils.createFloatBuffer(texels.size).apply {
				put(texels)
				flip()
			}
		GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG32F, width, height, 0, GL30.GL_RG, GL11.GL_FLOAT, texelBuffer)

		return GlTexture(handle, filter, TextureWrap.ClampToEdge)
	}

	override fun updateFloatTexture(texture: GpuTexture, width: Int, height: Int, texels: FloatArray) {
		val glTexture = texture as GlTexture
		val texelBuffer =
			BufferUtils.createFloatBuffer(texels.size).apply {
				put(texels)
				flip()
			}
		GL11.glBindTexture(GL11.GL_TEXTURE_2D, glTexture.handle)
		GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG32F, width, height, 0, GL30.GL_RG, GL11.GL_FLOAT, texelBuffer)
	}

	override fun createMesh(spec: MeshSpec): GpuMesh {
		val vao = GL30.glGenVertexArrays()
		GL30.glBindVertexArray(vao)

		val positionVbo = uploadArrayBuffer(spec.restPositions, GL15.GL_DYNAMIC_DRAW)
		GL20.glEnableVertexAttribArray(0)
		GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 2 * Float.SIZE_BYTES, 0L)

		val vertexCount = spec.restPositions.size / 2
		// A mesh whose UVs are shorter than its vertices gets a zero-filled UV buffer of the right length,
		// so an in-place UV re-upload later has a target of the expected size.
		val safeUvs = if (spec.uvs.size >= vertexCount * 2) spec.uvs else FloatArray(vertexCount * 2)
		val uvVbo = uploadArrayBuffer(safeUvs, GL15.GL_DYNAMIC_DRAW)
		GL20.glEnableVertexAttribArray(1)
		GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 2 * Float.SIZE_BYTES, 0L)

		var glueVbo = 0
		spec.glueAttributes?.let { attributes ->
			glueVbo = GL15.glGenBuffers()
			GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, glueVbo)
			GL15.glBufferData(GL15.GL_ARRAY_BUFFER, interleaveGlueAttributes(attributes), GL15.GL_STATIC_DRAW)
			val stride = 3 * Int.SIZE_BYTES
			GL20.glEnableVertexAttribArray(2)
			GL30.glVertexAttribIPointer(2, 1, GL11.GL_INT, stride, 0L)
			GL20.glEnableVertexAttribArray(3)
			GL30.glVertexAttribIPointer(3, 1, GL11.GL_INT, stride, Int.SIZE_BYTES.toLong())
			GL20.glEnableVertexAttribArray(4)
			GL20.glVertexAttribPointer(4, 1, GL11.GL_FLOAT, false, stride, (2 * Int.SIZE_BYTES).toLong())
		}

		var skinVbo = 0
		spec.skinAttributes?.let { attributes ->
			skinVbo = GL15.glGenBuffers()
			GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, skinVbo)
			GL15.glBufferData(GL15.GL_ARRAY_BUFFER, interleaveSkinAttributes(attributes), GL15.GL_STATIC_DRAW)
			val stride = MAX_SKIN_SOURCES * (Int.SIZE_BYTES + Float.SIZE_BYTES)
			GL20.glEnableVertexAttribArray(5)
			GL30.glVertexAttribIPointer(5, MAX_SKIN_SOURCES, GL11.GL_INT, stride, 0L)
			GL20.glEnableVertexAttribArray(6)
			GL20.glVertexAttribPointer(6, MAX_SKIN_SOURCES, GL11.GL_FLOAT, false, stride, (MAX_SKIN_SOURCES * Int.SIZE_BYTES).toLong())
		}

		var indexEbo = 0

		if (spec.indices.isNotEmpty()) {
			val indexBuffer =
				BufferUtils.createIntBuffer(spec.indices.size).apply {
					put(spec.indices)
					flip()
				}
			indexEbo = GL15.glGenBuffers()
			GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indexEbo)
			GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBuffer, GL15.GL_STATIC_DRAW)
		}

		GL30.glBindVertexArray(0)

		return GlMesh(vao, positionVbo, uvVbo, glueVbo, skinVbo, indexEbo, vertexCount, spec.indices.size)
	}

	override fun updateMeshPositions(mesh: GpuMesh, restPositions: FloatArray) {
		subDataArrayBuffer((mesh as GlMesh).positionVbo, restPositions)
	}

	override fun updateMeshUvs(mesh: GpuMesh, uvs: FloatArray) {
		subDataArrayBuffer((mesh as GlMesh).uvVbo, uvs)
	}

	override fun createRenderTarget(spec: RenderTargetSpec): RenderTarget {
		val framebuffer = GL30.glGenFramebuffers()
		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
		var colorTexture = 0
		var colorRenderbuffer = 0

		if (spec.sampled) {
			colorTexture = GL11.glGenTextures()
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, colorTexture)
			setTextureParameters(TextureFilter.Linear, TextureWrap.ClampToEdge)
			GL11.glTexImage2D(
				GL11.GL_TEXTURE_2D,
				0,
				internalFormatOf(spec.format),
				spec.width,
				spec.height,
				0,
				pixelFormatOf(spec.format),
				pixelTypeOf(spec.format),
				null as ByteBuffer?,
			)
			GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colorTexture, 0)
		} else {
			// A write-only surface: cheaper, but cannot be sampled or read back directly.
			colorRenderbuffer = GL30.glGenRenderbuffers()
			GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, colorRenderbuffer)
			GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, internalFormatOf(spec.format), spec.width, spec.height)
			GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER, colorRenderbuffer)
		}

		return GlRenderTarget(framebuffer, colorTexture, colorRenderbuffer, spec.width, spec.height)
	}

	override fun createDeformedPositionStore(vertexCapacity: Int): DeformedPositionStore {
		// The overlay store is the first one sized to a whole rig, so the texture-buffer limit is checked
		// here rather than found as a silent read of zeros past the end.
		val maxTexels = GL11.glGetInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE)
		check(vertexCapacity <= maxTexels) { "a deformed-position store of $vertexCapacity vertices exceeds this GL's texture buffer limit of $maxTexels texels" }
		val buffer = GL15.glGenBuffers()
		GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer)
		GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, vertexCapacity.toLong() * 2 * Float.SIZE_BYTES, GL15.GL_DYNAMIC_COPY)
		val textureBuffer = GL11.glGenTextures()
		GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, textureBuffer)
		GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RG32F, buffer)

		return GlDeformedPositionStore(buffer, textureBuffer, vertexCapacity)
	}

	override fun createRenderPipeline(spec: RenderPipelineSpec): RenderPipeline =
		renderPipelines.getOrPut(spec) {
			val (vertexSource, fragmentSource) = sourcesFor(spec.purpose)
			val program = linkGlProgram(vertexSource, fragmentSource, spec.purpose.name)
			// The art programs alone write a pass's draw-order buffer; every other program's single output stays on the color target.
			val writesDrawOrder = spec.purpose == PipelinePurpose.PuppetDeformDraw || spec.purpose == PipelinePurpose.PuppetStoreDraw
			GlRenderPipeline(program, spec.blend, spec.cullBackFaces, GlUniformLocations(program), writesDrawOrder)
		}

	override fun createDeformCapturePipeline(): DeformCapturePipeline =
		deformCapturePipeline ?: run {
			val program = attachGlShaders(tfDeformVertexShader(DIALECT), tfDiscardFragmentShader(DIALECT))
			GL30.glTransformFeedbackVaryings(program, arrayOf("outWorld"), GL30.GL_INTERLEAVED_ATTRIBS)
			GL20.glLinkProgram(program)
			check(GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_FALSE) {
				"deform-capture program link failed: ${GL20.glGetProgramInfoLog(program)}"
			}
			GlDeformCapturePipeline(program, GlUniformLocations(program)).also { deformCapturePipeline = it }
		}

	override fun createSkinBlendPipeline(): SkinBlendPipeline =
		skinBlendPipeline ?: run {
			val program = attachGlShaders(skinBlendVertexShader(DIALECT), tfDiscardFragmentShader(DIALECT))
			GL30.glTransformFeedbackVaryings(program, arrayOf("outWorld"), GL30.GL_INTERLEAVED_ATTRIBS)
			GL20.glLinkProgram(program)
			check(GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_FALSE) {
				"skin-blend program link failed: ${GL20.glGetProgramInfoLog(program)}"
			}
			GlSkinBlendPipeline(program, GlUniformLocations(program)).also { skinBlendPipeline = it }
		}

	override fun destroyTexture(texture: GpuTexture) {
		GL11.glDeleteTextures((texture as GlTexture).handle)
	}

	override fun destroyMesh(mesh: GpuMesh) {
		val glMesh = mesh as GlMesh
		GL30.glDeleteVertexArrays(glMesh.vao)
		GL15.glDeleteBuffers(glMesh.positionVbo)
		GL15.glDeleteBuffers(glMesh.uvVbo)

		if (glMesh.glueVbo != 0) {
			GL15.glDeleteBuffers(glMesh.glueVbo)
		}

		if (glMesh.skinVbo != 0) {
			GL15.glDeleteBuffers(glMesh.skinVbo)
		}

		if (glMesh.indexEbo != 0) {
			GL15.glDeleteBuffers(glMesh.indexEbo)
		}
	}

	override fun updateDeformedPositions(store: DeformedPositionStore, vertexOffset: Int, positions: FloatArray) {
		val glStore = store as GlDeformedPositionStore
		check(positions.size % 2 == 0) { "positions come in x, y pairs: ${positions.size} floats" }
		check(vertexOffset >= 0 && vertexOffset + positions.size / 2 <= glStore.vertexCapacity) {
			"${positions.size / 2} vertices at $vertexOffset overrun a store of ${glStore.vertexCapacity}"
		}

		if (uploadScratch.capacity() < positions.size) {
			uploadScratch = BufferUtils.createFloatBuffer(positions.size)
		}

		uploadScratch.clear()
		uploadScratch.put(positions).flip()
		GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, glStore.buffer)
		GL15.glBufferSubData(GL31.GL_TEXTURE_BUFFER, vertexOffset.toLong() * 2 * Float.SIZE_BYTES, uploadScratch)
	}

	override fun destroyDeformedPositionStore(store: DeformedPositionStore) {
		val glStore = store as GlDeformedPositionStore
		GL11.glDeleteTextures(glStore.textureBuffer)
		GL15.glDeleteBuffers(glStore.buffer)
	}

	/**
	 * Binds [vertexArray] and gives it attribute 0: [indices] uploaded to a buffer of its own, [componentsPerInstance]
	 * integer indices per instance - an overlay domain's edges (2) or triangles (3) - read every [entriesPerInstance]th
	 * entry.  The array stays bound, for the caller to add its flag attribute.
	 *
	 * @param Int vertexArray The vertex array to fill.
	 * @param IntArray indices The per-instance indices.
	 * @param Int componentsPerInstance The indices per instance.
	 * @param Int entriesPerInstance How many entries of [componentsPerInstance] indices one instance steps over.
	 * @return Int The index buffer.
	 */
	private fun bindInstancedIndices(vertexArray: Int, indices: IntArray, componentsPerInstance: Int, entriesPerInstance: Int = 1): Int {
		GL30.glBindVertexArray(vertexArray)
		val buffer = uploadIntArrayBuffer(indices)
		GL20.glEnableVertexAttribArray(0)
		GL30.glVertexAttribIPointer(0, componentsPerInstance, GL11.GL_INT, componentsPerInstance * Int.SIZE_BYTES * entriesPerInstance, 0L)
		GL33.glVertexAttribDivisor(0, 1)

		return buffer
	}

	override fun createOverlayMeshBuffers(spec: OverlayMeshSpec): OverlayMeshBuffers {
		val edgeCount = spec.edgeEndpoints.size / 2
		val faceCount = spec.faceCorners.size / 3
		val vertexCount = spec.vertexFlags.size
		check(spec.edgeFlags.size == edgeCount) { "one edge flag per edge: ${spec.edgeFlags.size} flags for $edgeCount edges" }
		check(spec.faceFlags.size == faceCount) { "one face flag per triangle: ${spec.faceFlags.size} flags for $faceCount triangles" }
		check(spec.faceDotCorners == null || spec.faceDotCorners.size == spec.faceCorners.size) { "one face-dot triangle per face triangle" }
		check(spec.vertexDotCount in 0..vertexCount) { "${spec.vertexDotCount} vertex dots for $vertexCount vertices" }
		check(spec.trianglesPerFaceDot == 1 || (spec.trianglesPerFaceDot > 1 && spec.faceDotCorners != null && faceCount % spec.trianglesPerFaceDot == 0)) {
			"${spec.trianglesPerFaceDot} triangles per face dot over $faceCount triangles"
		}
		var edgeVao = 0
		var edgeVbo = 0
		var edgeFlagVbo = 0

		if (edgeCount > 0) {
			edgeVao = GL30.glGenVertexArrays()
			edgeVbo = bindInstancedIndices(edgeVao, spec.edgeEndpoints, 2)
			edgeFlagVbo = uploadFlagBuffer(spec.edgeFlags)
			bindFlagAttribute()
		}

		var faceVao = 0
		var faceVbo = 0
		var faceFlagVbo = 0

		if (faceCount > 0) {
			faceVao = GL30.glGenVertexArrays()
			faceVbo = bindInstancedIndices(faceVao, spec.faceCorners, 3)
			faceFlagVbo = uploadFlagBuffer(spec.faceFlags)
			bindFlagAttribute()
		}

		var faceDotVao = 0
		var faceDotVbo = 0
		val faceDotCorners = spec.faceDotCorners

		// The face dots' own corners, over the face flags already uploaded, so a flag update reaches both.  Both
		// attributes step over the triangles that share a dot, so each run draws once with its first triangle's flag.
		if (faceCount > 0 && faceDotCorners != null) {
			faceDotVao = GL30.glGenVertexArrays()
			faceDotVbo = bindInstancedIndices(faceDotVao, faceDotCorners, 3, spec.trianglesPerFaceDot)
			GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, faceFlagVbo)
			bindFlagAttribute(spec.trianglesPerFaceDot)
		}

		var vertexVao = 0
		var vertexFlagVbo = 0

		if (vertexCount > 0) {
			vertexVao = GL30.glGenVertexArrays()
			GL30.glBindVertexArray(vertexVao)
			vertexFlagVbo = uploadFlagBuffer(spec.vertexFlags)
			bindFlagAttribute()
		}

		GL30.glBindVertexArray(0)

		return GlOverlayMeshBuffers(
			edgeVao,
			edgeVbo,
			edgeFlagVbo,
			edgeCount,
			faceVao,
			faceVbo,
			faceFlagVbo,
			faceCount,
			vertexVao,
			vertexFlagVbo,
			vertexCount,
			faceDotVao,
			faceDotVbo,
			spec.vertexDotCount,
			faceCount / spec.trianglesPerFaceDot,
		)
	}

	override fun updateOverlayMeshFlags(buffers: OverlayMeshBuffers, vertexFlags: ByteArray, edgeFlags: ByteArray, faceFlags: ByteArray) {
		val glBuffers = buffers as GlOverlayMeshBuffers
		check(vertexFlags.size == glBuffers.vertexCount) { "vertex flags must keep their size: ${vertexFlags.size} for ${glBuffers.vertexCount} vertices" }
		check(edgeFlags.size == glBuffers.edgeCount) { "edge flags must keep their size: ${edgeFlags.size} for ${glBuffers.edgeCount} edges" }
		check(faceFlags.size == glBuffers.faceCount) { "face flags must keep their size: ${faceFlags.size} for ${glBuffers.faceCount} triangles" }

		if (glBuffers.vertexFlagVbo != 0) {
			subDataFlagBuffer(glBuffers.vertexFlagVbo, vertexFlags)
		}

		if (glBuffers.edgeFlagVbo != 0) {
			subDataFlagBuffer(glBuffers.edgeFlagVbo, edgeFlags)
		}

		if (glBuffers.faceFlagVbo != 0) {
			subDataFlagBuffer(glBuffers.faceFlagVbo, faceFlags)
		}
	}

	override fun destroyOverlayMeshBuffers(buffers: OverlayMeshBuffers) {
		val glBuffers = buffers as GlOverlayMeshBuffers

		for (vao in intArrayOf(glBuffers.edgeVao, glBuffers.faceVao, glBuffers.faceDotVao, glBuffers.vertexVao)) {
			if (vao != 0) {
				GL30.glDeleteVertexArrays(vao)
			}
		}

		for (vbo in intArrayOf(glBuffers.edgeVbo, glBuffers.edgeFlagVbo, glBuffers.faceVbo, glBuffers.faceFlagVbo, glBuffers.faceDotVbo, glBuffers.vertexFlagVbo)) {
			if (vbo != 0) {
				GL15.glDeleteBuffers(vbo)
			}
		}
	}

	override fun destroyRenderTarget(target: RenderTarget) {
		val glTarget = target as GlRenderTarget
		GL30.glDeleteFramebuffers(glTarget.framebuffer)

		if (glTarget.colorTexture != 0) {
			GL11.glDeleteTextures(glTarget.colorTexture)
		}

		if (glTarget.colorRenderbuffer != 0) {
			GL30.glDeleteRenderbuffers(glTarget.colorRenderbuffer)
		}
	}

	override fun beginFrame(): FrameEncoder = GlFrameEncoder(ensureEmptyVao())

	override fun resolve(source: RenderTarget, destination: RenderTarget, region: ScissorRect?) {
		val glSource = source as GlRenderTarget
		val glDestination = destination as GlRenderTarget
		resolveUsed(glSource, glSource.width, glSource.height, glDestination, glDestination.width, glDestination.height, region)
	}

	override fun resolveUsed(
		source: RenderTarget,
		sourceUsedWidth: Int,
		sourceUsedHeight: Int,
		destination: RenderTarget,
		destinationUsedWidth: Int,
		destinationUsedHeight: Int,
		region: ScissorRect?,
	) {
		val glSource = source as GlRenderTarget
		val glDestination = destination as GlRenderTarget
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, glSource.framebuffer)
		GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, glDestination.framebuffer)

		// Content sits at GL (0, 0): every pass runs glViewport(0, 0, used, used), so the used region
		// IS the bottom-left rows.  GL_LINEAR makes the downscale a box filter - the supersample
		// resolve.  On GL this whole primitive IS a blit; on Metal it cannot be (a blit encoder neither
		// filters nor scales), which is why the interface names the effect rather than the mechanism.
		if (region == null) {
			GL30.glBlitFramebuffer(
				0,
				0,
				sourceUsedWidth,
				sourceUsedHeight,
				0,
				0,
				destinationUsedWidth,
				destinationUsedHeight,
				GL11.GL_COLOR_BUFFER_BIT,
				GL11.GL_LINEAR,
			)
		} else {
			// A same-size sub-rectangle copy (the composite path's snapshot).  The rect is
			// top-left-origin per the ScissorRect contract; GL blits bottom-up, so the flip is against
			// the USED height - flipping against a larger allocation would land above the content.
			val bottomUpY = sourceUsedHeight - region.y - region.height
			GL30.glBlitFramebuffer(
				region.x,
				bottomUpY,
				region.x + region.width,
				bottomUpY + region.height,
				region.x,
				bottomUpY,
				region.x + region.width,
				bottomUpY + region.height,
				GL11.GL_COLOR_BUFFER_BIT,
				GL11.GL_NEAREST,
			)
		}

		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, glDestination.framebuffer)
	}

	/** A recyclable pixel-buffer object and its current byte capacity. */
	private class Pbo(val id: Int, var capacity: Int)

	/**
	 * An in-flight asynchronous read-back: the staging PBO, the fence gating it, and the read's extent.
	 * [spent] flips when the ticket is consumed or cancelled, making both one-shot and idempotent.
	 */
	private class GlReadbackTicket(
		val pbo: Pbo,
		val fence: Long,
		val width: Int,
		val height: Int,
		var spent: Boolean = false,
	) : ReadbackTicket

	// Staging PBOs are recycled rather than freed: a viewport read-back runs per frame, and reallocating
	// a multi-megabyte buffer 60x/sec is churn the pool exists to avoid.  Render-thread only.
	private val freePbos = ArrayDeque<Pbo>()

	override fun beginReadback(target: RenderTarget): ReadbackTicket {
		val glTarget = target as GlRenderTarget

		return beginReadback(glTarget, glTarget.width, glTarget.height)
	}

	override fun beginReadback(target: RenderTarget, usedWidth: Int, usedHeight: Int): ReadbackTicket {
		val glTarget = target as GlRenderTarget
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, glTarget.framebuffer)
		val pbo = acquirePbo(usedWidth * usedHeight * 4)
		GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pbo.id)
		// With a PBO bound, the last argument is a BUFFER OFFSET, not a client pointer - glReadPixels
		// returns immediately and the copy happens asynchronously on the GPU timeline.  The used
		// region is the bottom-left rows (passes viewport at the origin), so the read starts at (0, 0).
		GL11.glReadPixels(0, 0, usedWidth, usedHeight, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L)
		GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0)
		val fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
		GL11.glFlush() // submit the commands + fence so the fence can eventually signal

		return GlReadbackTicket(pbo, fence, usedWidth, usedHeight)
	}

	override fun pollReadback(ticket: ReadbackTicket): RasterImage? {
		val glTicket = ticket as GlReadbackTicket
		check(!glTicket.spent) { "pollReadback on a spent ticket" }
		val status = GL32.glClientWaitSync(glTicket.fence, 0, 0L)

		if (status != GL32.GL_ALREADY_SIGNALED && status != GL32.GL_CONDITION_SATISFIED) {
			return null // still in flight; the ticket stays live to poll again
		}

		// The fence signaled, so the read is done and the ticket is consumed HERE - exactly once, whether or
		// not the map below succeeds.  Returning null past this point would make the caller treat a consumed
		// ticket as still-in-flight and re-poll it, tripping the spent check and killing the render thread.
		glTicket.spent = true
		GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, glTicket.pbo.id)
		// Explicitly typed: the inferred type would carry LWJGL's jspecify @Nullable, which is not
		// on this module's classpath and fails compilation.
		val mapped: ByteBuffer? = GL15.glMapBuffer(GL21.GL_PIXEL_PACK_BUFFER, GL15.GL_READ_ONLY)
		val rowBytes = glTicket.width * 4
		val topDown = ByteArray(rowBytes * glTicket.height)

		if (mapped != null) {
			// Flip the GL bottom-up rows straight out of the mapped PBO into the API's top-first contract -
			// one bulk get per row, the direct-buffer equivalent of System.arraycopy.
			for (row in 0 until glTicket.height) {
				mapped.position((glTicket.height - 1 - row) * rowBytes)
				mapped.get(topDown, row * rowBytes, rowBytes)
			}

			GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER) // only when the map actually succeeded
		}

		// A map failure (a driver error that should never happen) leaves topDown zero-filled: one black
		// frame rather than a permanently frozen viewport, and null keeps meaning "still in flight".
		GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0)
		GL32.glDeleteSync(glTicket.fence)
		freePbos.addLast(glTicket.pbo)

		return RasterImage(glTicket.width, glTicket.height, topDown)
	}

	override fun cancelReadback(ticket: ReadbackTicket) {
		val glTicket = ticket as GlReadbackTicket

		if (glTicket.spent) {
			return
		}

		glTicket.spent = true
		GL32.glDeleteSync(glTicket.fence)
		freePbos.addLast(glTicket.pbo)
	}

	/**
	 * Acquires a PBO with at least [capacity] bytes from the free pool (allocating/growing as needed).
	 * GL_STREAM_READ: written by GL, read once by the client.
	 *
	 * @param Int capacity The minimum byte capacity needed.
	 * @return Pbo The acquired PBO.
	 */
	private fun acquirePbo(capacity: Int): Pbo {
		val pbo = freePbos.removeFirstOrNull() ?: Pbo(GL15.glGenBuffers(), 0)

		if (pbo.capacity < capacity) {
			GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pbo.id)
			GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, capacity.toLong(), GL15.GL_STREAM_READ)
			GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0)
			pbo.capacity = capacity
		}

		return pbo
	}

	override fun readPixels(target: RenderTarget): RasterImage {
		val glTarget = target as GlRenderTarget

		return readPixels(glTarget, glTarget.width, glTarget.height)
	}

	override fun readPixels(target: RenderTarget, usedWidth: Int, usedHeight: Int): RasterImage {
		val glTarget = target as GlRenderTarget
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, glTarget.framebuffer)
		val pixels = BufferUtils.createByteBuffer(usedWidth * usedHeight * 4)
		// The used region is the bottom-left rows (passes viewport at the origin): read from (0, 0).
		GL11.glReadPixels(0, 0, usedWidth, usedHeight, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels)
		val bottomUp = ByteArray(usedWidth * usedHeight * 4)
		pixels.get(bottomUp)

		// GL reads bottom-up; RasterImage is top-first.  The flip is this backend's; no caller asks.
		return RasterImage(usedWidth, usedHeight, flipRowsVertically(bottomUp, usedWidth, usedHeight))
	}

	override fun maxRenderTargetSize(): Int {
		val viewportDimensions = IntArray(2)
		GL11.glGetIntegerv(GL11.GL_MAX_VIEWPORT_DIMS, viewportDimensions)
		val textureSize = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE)
		val renderbufferSize = GL11.glGetInteger(GL30.GL_MAX_RENDERBUFFER_SIZE)

		return minOf(textureSize, renderbufferSize, viewportDimensions[0], viewportDimensions[1])
	}

	override fun maxTextureSize(): Int = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE)

	override fun describeBackend(): String {
		val renderer = GL11.glGetString(GL11.GL_RENDERER)
		val version = GL11.glGetString(GL11.GL_VERSION)
		val vendor = GL11.glGetString(GL11.GL_VENDOR)
		val glsl = GL11.glGetString(GL20.GL_SHADING_LANGUAGE_VERSION)

		return "renderer=$renderer | version=$version | vendor=$vendor | glsl=$glsl | maxTexture=${maxTextureSize()}"
	}

	/**
	 * The (vertex, fragment) GLSL for a pipeline purpose - this backend's shader library, keyed by purpose.
	 *
	 * @param PipelinePurpose purpose What the pipeline draws.
	 * @return Pair<String, String> The vertex source, then the fragment source.
	 */
	private fun sourcesFor(purpose: PipelinePurpose): Pair<String, String> =
		when (purpose) {
			PipelinePurpose.PuppetDeformDraw -> puppetVertexShader(DIALECT) to puppetFragmentShader(DIALECT)
			PipelinePurpose.PuppetStoreDraw -> puppetStoreVertexShader(DIALECT) to puppetFragmentShader(DIALECT)
			PipelinePurpose.AtlasPageDraw -> atlasPageVertexShader(DIALECT) to puppetFragmentShader(DIALECT)
			PipelinePurpose.GridBackdrop -> gridVertexShader(DIALECT) to gridFragmentShader(DIALECT)
			PipelinePurpose.WorldAxisLine -> axisVertexShader(DIALECT) to axisFragmentShader(DIALECT)
			PipelinePurpose.Composite -> compositeVertexShader(DIALECT) to compositeFragmentShader(DIALECT)
			PipelinePurpose.OverlayFaceFill -> overlayFaceFillVertexShader(DIALECT) to overlayFragmentShader(DIALECT, OverlayShape.Fill)
			PipelinePurpose.OverlayEdge -> overlayEdgeVertexShader(DIALECT) to overlayFragmentShader(DIALECT, OverlayShape.Band)
			PipelinePurpose.OverlayVertexDot -> overlayDotVertexShader(DIALECT, fromFaceCentroid = false) to overlayFragmentShader(DIALECT, OverlayShape.Round)
			PipelinePurpose.OverlayFaceDot -> overlayDotVertexShader(DIALECT, fromFaceCentroid = true) to overlayFragmentShader(DIALECT, OverlayShape.Round)
		}

	/**
	 * Sets nearest/linear filtering and the requested wrapping on the currently-bound 2D texture.
	 *
	 * The border color is set only for the border mode: it is per-texture state, so leaving it alone on the
	 * edge-clamp path costs one call less and changes nothing that path can observe.
	 *
	 * @param TextureFilter filter The filtering mode.
	 * @param TextureWrap   wrap   The wrapping mode, applied to both axes.
	 */
	private fun setTextureParameters(filter: TextureFilter, wrap: TextureWrap) {
		val glFilter = if (filter == TextureFilter.Nearest) GL11.GL_NEAREST else GL11.GL_LINEAR
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, glFilter)
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, glFilter)
		val glWrap = if (wrap == TextureWrap.ClampToTransparentBorder) GL13.GL_CLAMP_TO_BORDER else GL12.GL_CLAMP_TO_EDGE
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, glWrap)
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, glWrap)

		if (wrap == TextureWrap.ClampToTransparentBorder) {
			// Transparent AND black: under linear filtering the border's RGB joins the blend across the
			// art's outermost half-texel, so a border that is merely alpha-zero but colored tints that
			// fringe.  Zero everywhere matches what the packed atlas's own padding contributes there.
			GL11.glTexParameterfv(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BORDER_COLOR, floatArrayOf(0f, 0f, 0f, 0f))
		}
	}

	/**
	 * The GL internal format a texture format is stored as.
	 *
	 * @param TextureFormat format The texture format.
	 * @return Int The GL constant.
	 */
	private fun internalFormatOf(format: TextureFormat): Int = if (format == TextureFormat.Rgba8) GL11.GL_RGBA8 else GL30.GL_RG32F

	/**
	 * The GL pixel format a texture format is uploaded as.
	 *
	 * @param TextureFormat format The texture format.
	 * @return Int The GL constant.
	 */
	private fun pixelFormatOf(format: TextureFormat): Int = if (format == TextureFormat.Rgba8) GL11.GL_RGBA else GL30.GL_RG

	/**
	 * The GL pixel type a texture format is uploaded as.
	 *
	 * @param TextureFormat format The texture format.
	 * @return Int The GL constant.
	 */
	private fun pixelTypeOf(format: TextureFormat): Int = if (format == TextureFormat.Rgba8) GL11.GL_UNSIGNED_BYTE else GL11.GL_FLOAT

	/**
	 * Uploads [values] as a static array buffer and leaves it bound, for a VAO being built.
	 *
	 * @param IntArray values The per-instance indices.
	 * @return Int The buffer name.
	 */
	private fun uploadIntArrayBuffer(values: IntArray): Int {
		val buffer =
			BufferUtils.createIntBuffer(values.size).apply {
				put(values)
				flip()
			}
		val vbo = GL15.glGenBuffers()
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
		GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, GL15.GL_STATIC_DRAW)

		return vbo
	}

	/**
	 * Uploads [flags] as a dynamic array buffer and leaves it bound, for a VAO being built: the flags are
	 * the part a selection change replaces in place.
	 *
	 * @param ByteArray flags The per-instance flags.
	 * @return Int The buffer name.
	 */
	private fun uploadFlagBuffer(flags: ByteArray): Int {
		val vbo = GL15.glGenBuffers()
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
		GL15.glBufferData(GL15.GL_ARRAY_BUFFER, flagBufferOf(flags), GL15.GL_DYNAMIC_DRAW)

		return vbo
	}

	/**
	 * Replaces a flag buffer's contents in place.
	 *
	 * @param Int vbo The buffer name.
	 * @param ByteArray flags The new flags, at the buffer's size.
	 */
	private fun subDataFlagBuffer(vbo: Int, flags: ByteArray) {
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
		GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, flagBufferOf(flags))
	}

	/**
	 * Declares the bound array buffer as the per-instance flag attribute (location 1, one unsigned byte
	 * per instance, read every [flagsPerInstance]th byte) of the VAO being built.
	 *
	 * @param Int flagsPerInstance How many flags one instance steps over.
	 */
	private fun bindFlagAttribute(flagsPerInstance: Int = 1) {
		GL20.glEnableVertexAttribArray(1)
		GL30.glVertexAttribIPointer(1, 1, GL11.GL_UNSIGNED_BYTE, flagsPerInstance, 0L)
		GL33.glVertexAttribDivisor(1, 1)
	}

	/**
	 * A native buffer holding [flags], ready to upload.
	 *
	 * @param ByteArray flags The flags.
	 * @return ByteBuffer The buffer, flipped for reading.
	 */
	private fun flagBufferOf(flags: ByteArray): ByteBuffer =
		BufferUtils.createByteBuffer(flags.size).apply {
			put(flags)
			flip()
		}

	/**
	 * Uploads a float array into a fresh GL_ARRAY_BUFFER with the given usage; leaves it bound.
	 *
	 * @param FloatArray values The floats to upload.
	 * @param Int usage The GL usage hint.
	 * @return Int The new buffer's name.
	 */
	private fun uploadArrayBuffer(values: FloatArray, usage: Int): Int {
		val buffer =
			BufferUtils.createFloatBuffer(values.size).apply {
				put(values)
				flip()
			}
		val vbo = GL15.glGenBuffers()
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
		GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, usage)

		return vbo
	}

	// Reusable scratch for in-place VBO re-uploads, grown on demand so a live preview edit never allocates.
	private var uploadScratch = BufferUtils.createFloatBuffer(0)

	/**
	 * Re-specifies a whole array buffer's contents in place, reusing the scratch buffer.
	 *
	 * @param Int vbo The buffer to rewrite.
	 * @param FloatArray values The floats to write.
	 */
	private fun subDataArrayBuffer(vbo: Int, values: FloatArray) {
		if (uploadScratch.capacity() < values.size) {
			uploadScratch = BufferUtils.createFloatBuffer(values.size)
		}

		uploadScratch.clear()
		uploadScratch.put(values).flip()
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
		GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, uploadScratch)
	}
}

/**
 * Interleaves a mesh's planned weld attributes into the 12-byte-per-vertex form a store mesh's VAO reads:
 * int partner global index, int glue index, float weld weight, in the native byte order [BufferUtils]
 * allocates - which is what `glVertexAttribIPointer` reads back.
 *
 * The layout is GL's; `org.umamo.render.puppet.planPositionStoreLayout` decided the values.  A free function, not
 * a device method, since it touches no device state.
 *
 * @param GlueVertexAttributes attributes The mesh's planned per-vertex weld attributes.
 * @return ByteBuffer The interleaved buffer, flipped and ready to upload.
 */
private fun interleaveGlueAttributes(attributes: GlueVertexAttributes): ByteBuffer {
	val vertexCount = attributes.partnerIndex.size
	val buffer = BufferUtils.createByteBuffer(vertexCount * 3 * Int.SIZE_BYTES)

	for (vertexIndex in 0 until vertexCount) {
		buffer.putInt(attributes.partnerIndex[vertexIndex])
		buffer.putInt(attributes.glueIndex[vertexIndex])
		buffer.putFloat(attributes.weldWeight[vertexIndex])
	}

	buffer.flip()

	return buffer
}

/**
 * Interleaves a mesh's planned blend attributes into the 32-byte-per-vertex form a blended mesh's VAO reads:
 * four int source indices, then four float weights, in the native byte order [BufferUtils] allocates.
 *
 * The layout is GL's; `org.umamo.render.puppet.planSkinBlend` decided the values.
 *
 * @param SkinVertexAttributes attributes The mesh's planned per-vertex blend attributes.
 * @return ByteBuffer The interleaved buffer, flipped and ready to upload.
 */
private fun interleaveSkinAttributes(attributes: SkinVertexAttributes): ByteBuffer {
	val vertexCount = attributes.sourceIndex.size / MAX_SKIN_SOURCES
	val buffer = BufferUtils.createByteBuffer(vertexCount * MAX_SKIN_SOURCES * (Int.SIZE_BYTES + Float.SIZE_BYTES))

	for (vertexIndex in 0 until vertexCount) {
		for (slot in 0 until MAX_SKIN_SOURCES) {
			buffer.putInt(attributes.sourceIndex[vertexIndex * MAX_SKIN_SOURCES + slot])
		}

		for (slot in 0 until MAX_SKIN_SOURCES) {
			buffer.putFloat(attributes.sourceWeight[vertexIndex * MAX_SKIN_SOURCES + slot])
		}
	}

	buffer.flip()

	return buffer
}

/**
 * Links a GL program from vertex + fragment source, throwing with the info log on failure.
 *
 * @param String vertexSource   The vertex-stage GLSL.
 * @param String fragmentSource The fragment-stage GLSL.
 * @param String label          A name for the failure message.
 * @return Int The linked program handle.
 */
internal fun linkGlProgram(vertexSource: String, fragmentSource: String, label: String): Int {
	val program = attachGlShaders(vertexSource, fragmentSource)
	GL20.glLinkProgram(program)
	check(GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_FALSE) {
		"$label program link failed: ${GL20.glGetProgramInfoLog(program)}"
	}

	return program
}

/**
 * Compiles and attaches both stages onto a fresh program (not yet linked, so the TF varyings can be set).
 *
 * @param String vertexSource The vertex stage's GLSL.
 * @param String fragmentSource The fragment stage's GLSL.
 * @return Int The unlinked program's name.
 */
internal fun attachGlShaders(vertexSource: String, fragmentSource: String): Int {
	val vertexShader = compileGlShader(GL20.GL_VERTEX_SHADER, vertexSource)
	val fragmentShader = compileGlShader(GL20.GL_FRAGMENT_SHADER, fragmentSource)
	val program = GL20.glCreateProgram()
	GL20.glAttachShader(program, vertexShader)
	GL20.glAttachShader(program, fragmentShader)

	return program
}

/**
 * Compiles one shader stage, throwing with the info log if compilation fails.
 *
 * @param Int stage The GL shader stage.
 * @param String source The stage's GLSL.
 * @return Int The compiled shader's name.
 */
internal fun compileGlShader(stage: Int, source: String): Int {
	val shader = GL20.glCreateShader(stage)
	GL20.glShaderSource(shader, source)
	GL20.glCompileShader(shader)
	check(GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) != GL11.GL_FALSE) {
		"GL shader compile failed: ${GL20.glGetShaderInfoLog(shader)}"
	}

	return shader
}