package org.umamo.render.device

import org.umamo.render.puppet.GlueVertexAttributes

// Opaque device handles and creation specs.  Handles expose no backend members so GL/Metal state
// cannot leak into shared rendering code.

/** A texture the device owns, sampleable from a shader. */
public interface GpuTexture

/**
 * One mesh's vertex + index residency: rest positions, UVs, indices, and - for a mesh drawn from the
 * position store - the per-vertex weld attributes.  Whatever the backend needs to issue one indexed draw of it.
 */
public interface GpuMesh

/** A compiled, immutable draw pipeline: shader stages, blend, and attribute layout, fixed at creation. */
public interface RenderPipeline

/** A compiled pipeline that evaluates the deform per vertex and writes positions, drawing nothing. */
public interface DeformCapturePipeline

/**
 * A surface a pass renders into.
 *
 * Every pass names the target it writes rather than using an implicit current target, so no draw depends on whichever
 * framebuffer a caller happened to bind first.
 */
public interface RenderTarget {
	/** This target's contents as a sampleable texture, or null when created with `sampled = false`. */
	val sampledTexture: GpuTexture?
}

/**
 * A store of deformed world positions, addressed by global vertex index for glued/skinned meshes
 * (see `org.umamo.render.puppet.planPositionStoreLayout`) or by mesh store offset for overlays.
 * Backends choose the representation (texture buffer on desktop GL; 2D texture on GLES 3.0).
 */
public interface DeformedPositionStore

/** A texture/target pixel format.  Only the two the renderer actually uses. */
public enum class TextureFormat {
	/** 8-bit RGBA: atlases, mask coverage, and any target read back to the host. */
	Rgba8,

	/** 32-bit float RG: per-vertex morph deltas, warp control points, deformed positions. */
	Rg32F,
}

/** How a texture's texels are filtered between sample points. */
public enum class TextureFilter {
	/** No interpolation.  Correct for data textures, where a blend between texels is meaningless. */
	Nearest,

	/** Bilinear.  Correct for art. */
	Linear,
}

/** What a texture yields for a coordinate outside [0, 1]. */
public enum class TextureWrap {
	/** Repeats the nearest edge texel outward.  The default; art, atlas pages included, samples [ClampToTransparentBorder]. */
	ClampToEdge,

	/**
	 * Yields transparent black outside the image.  Used for source art (where meshes overhang the layer
	 * image) and atlas pages (which may lack padding), matching the padding around packed regions.
	 *
	 * @note `GL_CLAMP_TO_BORDER` with zero border on GL 3.3 / GLES 3.2; `clampToZero` on Metal.
	 */
	ClampToTransparentBorder,
}

/**
 * Semantic pipeline purpose.  Backends own their shader sources (GLSL for GL, precompiled MSL for
 * Metal), so callers request pipelines by purpose.
 */
public enum class PipelinePurpose {
	/** An art mesh that deforms in its own draw: deform in the vertex stage, project, sample the atlas. */
	PuppetDeformDraw,

	/**
	 * An art mesh drawn from the position store, glued or skinned: read its own and its weld partner's
	 * positions there, weld, project, sample the atlas.
	 */
	PuppetStoreDraw,

	/**
	 * A UV scene's image quad - an atlas page or source-layer underlay, or the placement drag's crops and
	 * scrims (attribute-less; corners from the vertex index).
	 */
	AtlasPageDraw,

	/** The world-aligned grid backdrop (attribute-less full-screen triangle). */
	GridBackdrop,

	/** One world-origin axis line (attribute-less; two endpoints from the vertex index). */
	WorldAxisLine,

	/**
	 * An attribute-less full-screen triangle whose fragment blends a
	 * rendered layer against a destination snapshot in-shader (the 18 color x 5 alpha modes are not
	 * fixed-function-expressible), writing with blending DISABLED.  Pair with [PipelineBlend.Opaque].
	 */
	Composite,

	/**
	 * Draws mesh overlay face fills with one instance per triangle over a deformed-position store, the three
	 * corners fetched by the vertex index; blends Normal, premultiplied in-shader.
	 */
	OverlayFaceFill,

	/**
	 * Draws mesh overlay weight fills with one instance per triangle, as [OverlayFaceFill], with the weight of each of its
	 * corners, which the fragment stage turns into a color of the weight ramp.
	 */
	OverlayWeightFill,

	/** Draws mesh overlay edges with one instance per edge, expanded to a screen-space six-vertex band. */
	OverlayEdge,

	/** Draws mesh overlay vertex dots with one instance per vertex as a round-masked six-vertex quad. */
	OverlayVertexDot,

	/** Draws mesh overlay face-centroid dots with one instance per triangle as a quad at the mean of its corners. */
	OverlayFaceDot,
}

/**
 * How fragments combine with the render target.  [Opaque] disables blending (used for the backdrop
 * and composite pass) and has no counterpart in `org.umamo.runtime.model.BlendMode`.
 */
public enum class PipelineBlend {
	/** Disables blending so the fragment replaces the target.  Used for the grid and axis backdrop. */
	Opaque,

	/** Premultiplied source-over.  The default for art. */
	Normal,

	/** Additive.  Glows and highlights. */
	Additive,

	/** Multiply.  Shadows and shading. */
	Multiply,
}

/**
 * The immutable description of a draw pipeline.  Created once at init and reused every frame.
 *
 * @property PipelinePurpose purpose       Which draw this pipeline performs.
 * @property PipelineBlend   blend         How its fragments combine with the target.
 * @property Boolean         cullBackFaces Whether back faces are culled (the Cubism drawable
 *                                         Culling toggle); false = double-sided, the default.  Part of the spec (not a draw parameter)
 *                                         so the state is bound with the pipeline, like blend.
 */
public data class RenderPipelineSpec(
	val purpose: PipelinePurpose,
	val blend: PipelineBlend,
	val cullBackFaces: Boolean = false,
)

/**
 * A render target to allocate.
 *
 * @property Int           width   Width in pixels.
 * @property Int           height  Height in pixels.
 * @property TextureFormat format  The pixel format.
 * @property Boolean       sampled Whether a later pass samples this target as a texture.  False lets a
 *                                 backend pick a write-only surface - the GL device allocates a renderbuffer rather than a texture,
 *                                 which cannot be read back directly but is otherwise cheaper.
 */
public data class RenderTargetSpec(
	val width: Int,
	val height: Int,
	val format: TextureFormat,
	val sampled: Boolean,
)

/**
 * A mesh's static residency to upload.
 *
 * @property FloatArray            restPositions  Rest positions, interleaved x,y.
 * @property FloatArray            uvs            Atlas UVs, interleaved u,v.
 * @property IntArray              indices        Triangle indices.  EMPTY IS LEGAL: a zero-triangle glue
 *                                                anchor draws nothing and exists only so its deformed positions can be a weld partner.
 * @property GlueVertexAttributes? glueAttributes Per-vertex weld attributes, or null for a mesh that deforms
 *                                                in its own draw.  A mesh drawn from the position store carries them whether or not a glue names it.
 */
public class MeshSpec(
	val restPositions: FloatArray,
	val uvs: FloatArray,
	val indices: IntArray,
	val glueAttributes: GlueVertexAttributes?,
)

/**
 * One mesh's resident overlay instance data, holding the per-primitive buffers the overlay draws read, in the
 * mesh's OWN vertex indices.  Opaque, like every handle; the device frees it through
 * [RenderDevice.destroyOverlayMeshBuffers].
 */
public interface OverlayMeshBuffers

/**
 * One mesh's overlay instance data to upload: its edges and triangles as the mesh's own vertex indices
 * (the draw adds the mesh's store offset), plus the flag of every vertex, edge, and triangle.  The flag
 * arrays are updated in place by [RenderDevice.updateOverlayMeshFlags] at the same sizes.
 *
 * @property IntArray  edgeEndpoints       Two vertex indices per edge.
 * @property IntArray  faceCorners         Three vertex indices per triangle.
 * @property ByteArray vertexFlags         One flag per vertex; its size is the mesh's vertex count.
 * @property ByteArray edgeFlags           One flag per edge.
 * @property ByteArray faceFlags           One flag per triangle.
 * @property IntArray? faceDotCorners      Three vertex indices per triangle whose centroid is where that triangle's face
 *                                         dot draws, parallel to [faceCorners] and sharing its flags; null draws each dot at its own triangle's centroid.
 *                                         A lattice points both triangles of a cell at the cell's center, so a cell shows one dot.
 * @property Int       vertexDotCount      How many of the vertices, from the first, draw a vertex dot; the rest are anchors a
 *                                         face dot points at and draw none.  Every vertex by default.
 * @property Int       trianglesPerFaceDot How many triangles in a row share one face dot, which reads the first one's
 *                                         [faceDotCorners] entry and flag: one instance per run, so a dot drawn at less than full alpha blends once.  One by
 *                                         default; above one only with [faceDotCorners], and the triangle count a multiple of it.
 */
public class OverlayMeshSpec(
	val edgeEndpoints: IntArray,
	val faceCorners: IntArray,
	val vertexFlags: ByteArray,
	val edgeFlags: ByteArray,
	val faceFlags: ByteArray,
	val faceDotCorners: IntArray? = null,
	val vertexDotCount: Int = vertexFlags.size,
	val trianglesPerFaceDot: Int = 1,
)