package org.umamo.render.glsl

/*
 * The mesh overlay's shaders: the Edit-mode wireframe, dots, face fills, and weight fill drawn over the art, and
 * the UV editor's islands.
 *
 * Every overlay draw is INSTANCED over a deformed-position store: one instance per primitive, with the
 * primitive's vertex indices (and its flag) as per-instance attributes, and the quad or triangle corner
 * taken from gl_VertexID.  No vertex buffer carries positions; the vertex stage fetches each endpoint from
 * the store by `baseOffset + localIndex`, exactly as an art mesh's draw reads the puppet's store, so in the 2D
 * viewport the overlay sits on the very positions the art was deformed to (a UV scene fills its store with
 * the shown positions directly).  Lines and dots are expanded in framebuffer pixels, so
 * their on-screen size is constant at any zoom (the grid line does the same), and their edges fade over
 * one framebuffer pixel so they stay anti-aliased when the frame renders at scale 1.
 *
 * A primitive's flag is its role (0 idle, 1 selected, 2 active) in the low two bits, with the third bit (4) set when it
 * faces away from the viewer; the vertex stage tests the role alone and passes the whole flag on, and the fragment stage scales
 * a back-facing primitive's alpha by `backAlpha`.  The fourth bit (8) marks a vertex or a face with a warning, which only a
 * draw with `warningDraw` set reads: it draws the marked ones alone, all in the idle color.
 *
 * The frame is premultiplied, so the fragment writes `vec4(rgb * alpha, alpha)` for PipelineBlend.Normal.
 */

/** The six vertices of one quad as (along, across) corners: two counter-clockwise triangles. */
private const val QUAD_CORNER_GLSL =
	"vec2 quadCorner(int cornerIndex) {\n" +
		"	if (cornerIndex == 0) { return vec2(0.0, -1.0); }\n" +
		"	if (cornerIndex == 1) { return vec2(1.0, -1.0); }\n" +
		"	if (cornerIndex == 2) { return vec2(0.0, 1.0); }\n" +
		"	if (cornerIndex == 3) { return vec2(0.0, 1.0); }\n" +
		"	if (cornerIndex == 4) { return vec2(1.0, -1.0); }\n" +
		"	return vec2(1.0, 1.0);\n" +
		"}\n"

/** The flag a warning draw's instances pass on: the idle role, so all of them take the one color, facing as they do. */
private const val WARNING_FLAG_GLSL = "(inFlag & 4)"

/** A batched instance the vertex stage leaves to another draw: every corner lands behind the far plane. */
private const val CLIP_INSTANCE_GLSL =
	"		vFlag = 0;\n" +
		"		vLocal = vec2(0.0);\n" +
		"		gl_Position = vec4(0.0, 0.0, 2.0, 1.0);\n" +
		"		return;\n"

/**
 * The coverage rule an overlay fragment shader applies: a flat fill, a band around a line, or a round
 * dot, which a hole makes a ring.  One fragment builder serves every overlay pipeline, specialised by this.
 */
internal enum class OverlayShape {
	Fill,
	Band,
	Round,
}

/**
 * The uniforms, varyings, and helpers every overlay vertex shader shares: the store read and the
 * screen-space round trip.
 *
 * @return String The GLSL prologue.
 */
private fun overlayVertexPrologue(): String =
	"uniform samplerBuffer positionBuffer;\n" + // RG = the deformed positions of this overlay's meshes, by store index
		"uniform vec4 worldToNdc;\n" +
		"uniform vec2 viewportSize;\n" + // the pass viewport in framebuffer pixels
		"uniform float sizePx;\n" + // the line half-width or the dot radius, in framebuffer pixels
		"uniform int baseOffset;\n" + // this mesh's first vertex in positionBuffer
		"uniform int activeDraw;\n" + // 1: draw the one primitive at activeIndices in the active color
		"uniform ivec3 activeIndices;\n" +
		"flat out int vFlag;\n" +
		"out vec2 vLocal;\n" + // the fragment's offset from the line or the dot center, in framebuffer pixels
		"vec2 toScreen(int localIndex) {\n" +
		"	vec2 world = texelFetch(positionBuffer, baseOffset + localIndex).rg;\n" +
		"	vec2 ndc = vec2(world.x * worldToNdc.x + worldToNdc.z, world.y * worldToNdc.y + worldToNdc.w);\n" +
		"	return (ndc * 0.5 + 0.5) * viewportSize;\n" +
		"}\n" +
		"vec4 fromScreen(vec2 px) {\n" +
		"	return vec4(px / viewportSize * 2.0 - 1.0, 0.0, 1.0);\n" +
		"}\n" +
		QUAD_CORNER_GLSL

/**
 * The face-fill vertex shader: one instance per triangle, its three corners as a per-instance ivec3,
 * each corner's position fetched from the store.  Outside Face mode only the selected faces fill, so
 * an idle instance is clipped when `fillIdle` is 0; the active face fills as selected, since the active
 * face color belongs to its dot alone.  A warning draw fills the marked faces and clips the rest.
 *
 * @param GlslDialect dialect The target flavor.
 * @return String The ready-to-compile source.
 * @warning The [GlslDialect.Es300] output is NOT compilable as-is: `samplerBuffer` is GLES 3.2, so it
 *   needs the same 2D-texture store read as the art's draw from the store - see [puppetStoreVertexShader]'s warning.
 */
internal fun overlayFaceFillVertexShader(dialect: GlslDialect): String =
	glslHeader(dialect) +
		"layout(location = 0) in ivec3 inCorners;\n" +
		"layout(location = 1) in int inFlag;\n" +
		"uniform int fillIdle;\n" +
		"uniform int warningDraw;\n" +
		overlayVertexPrologue() +
		"void main() {\n" +
		"	int role = inFlag & 3;\n" +
		"	if (warningDraw == 1 ? (inFlag & 8) == 0 : (fillIdle == 0 && role == 0)) {\n" +
		CLIP_INSTANCE_GLSL +
		"	}\n" +
		"	int localIndex = gl_VertexID == 0 ? inCorners.x : (gl_VertexID == 1 ? inCorners.y : inCorners.z);\n" +
		"	vFlag = warningDraw == 1 ? $WARNING_FLAG_GLSL : (role == 2 ? (1 | (inFlag & 4)) : inFlag);\n" +
		"	vLocal = vec2(0.0);\n" +
		"	gl_Position = fromScreen(toScreen(localIndex));\n" +
		"}\n"

/**
 * The weight-fill vertex shader: one instance per triangle, as [overlayFaceFillVertexShader] draws its fills, with the
 * weight of each corner as a per-instance vec3.  It passes on the weight and, apart from it, whether the corner is
 * marked as a zero: interpolated together, a corner marked by a weight under 0 would pull the ramp down across the
 * whole triangle.
 *
 * @param GlslDialect dialect The target flavor.
 * @return String The ready-to-compile source.
 * @warning See [overlayFaceFillVertexShader] for the Es300 caveat.
 */
internal fun overlayWeightFillVertexShader(dialect: GlslDialect): String =
	glslHeader(dialect) +
		"layout(location = 0) in ivec3 inCorners;\n" +
		"layout(location = 2) in vec3 inWeights;\n" +
		"uniform float zeroWeightCeiling;\n" + // a weight at or under this is marked as a zero
		"out vec2 vWeight;\n" + // the weight, then how far the zero color covers it
		overlayVertexPrologue() +
		"void main() {\n" +
		"	int localIndex = gl_VertexID == 0 ? inCorners.x : (gl_VertexID == 1 ? inCorners.y : inCorners.z);\n" +
		"	float weight = gl_VertexID == 0 ? inWeights.x : (gl_VertexID == 1 ? inWeights.y : inWeights.z);\n" +
		"	vFlag = 0;\n" +
		"	vLocal = vec2(0.0);\n" +
		"	vWeight = vec2(clamp(weight, 0.0, 1.0), weight <= zeroWeightCeiling ? 1.0 : 0.0);\n" +
		"	gl_Position = fromScreen(toScreen(localIndex));\n" +
		"}\n"

/**
 * The weight-fill fragment shader: the weight ramp, blended toward the zero color where a marked corner reaches.
 *
 * The ramp is Blender's: the hue runs from blue at 0 through green at a half to red at 1, at full saturation, and
 * the brightness from a half to full.  Each channel is raised to 1 / 1.5, which widens the yellow and cyan bands
 * against the three primaries.  The zero color comes in by the square of the mark, so it stays near the vertices it
 * marks rather than darkening the triangles around them.
 *
 * @param GlslDialect dialect The target flavor.
 * @return String The ready-to-compile source.
 */
internal fun overlayWeightFragmentShader(dialect: GlslDialect): String =
	glslHeader(dialect) +
		"in vec2 vWeight;\n" +
		"uniform float weightOpacity;\n" +
		"uniform vec4 zeroWeightColor;\n" +
		"out vec4 fragColor;\n" +
		"vec3 weightRamp(float weight) {\n" +
		"	float hue = (1.0 - weight) * 2.0 / 3.0;\n" +
		"	vec3 channels = clamp(abs(fract(hue + vec3(0.0, 2.0, 1.0) / 3.0) * 6.0 - 3.0) - 1.0, 0.0, 1.0);\n" +
		"	return pow(channels, vec3(1.0 / 1.5)) * (0.5 + 0.5 * weight);\n" +
		"}\n" +
		"void main() {\n" +
		"	vec4 color = mix(vec4(weightRamp(vWeight.x), 1.0), zeroWeightColor, vWeight.y * vWeight.y);\n" +
		"	float alpha = color.a * weightOpacity;\n" +
		"	fragColor = vec4(color.rgb * alpha, alpha);\n" +
		"}\n"

/**
 * The edge vertex shader: one instance per edge, its two endpoints as a per-instance ivec2, expanded
 * to a six-vertex band of half-width `sizePx` plus one pixel of fade on each side, with butt caps.  A
 * batched instance flagged active is clipped: the active edge is drawn again by its own draw, with
 * `activeDraw` set, so it lands on top of every other edge.
 *
 * @param GlslDialect dialect The target flavor.
 * @return String The ready-to-compile source.
 * @warning See [overlayFaceFillVertexShader] for the Es300 caveat.
 */
internal fun overlayEdgeVertexShader(dialect: GlslDialect): String =
	glslHeader(dialect) +
		"layout(location = 0) in ivec2 inEndpoints;\n" +
		"layout(location = 1) in int inFlag;\n" +
		overlayVertexPrologue() +
		"void main() {\n" +
		"	if (activeDraw == 0 && (inFlag & 3) == 2) {\n" +
		CLIP_INSTANCE_GLSL +
		"	}\n" +
		"	ivec2 endpoints = activeDraw == 1 ? activeIndices.xy : inEndpoints;\n" +
		"	vec2 start = toScreen(endpoints.x);\n" +
		"	vec2 end = toScreen(endpoints.y);\n" +
		"	vec2 direction = end - start;\n" +
		"	float span = length(direction);\n" +
		"	vec2 normal = span > 0.0 ? vec2(-direction.y, direction.x) / span : vec2(0.0, 1.0);\n" +
		"	float reach = sizePx + 1.0;\n" +
		"	vec2 corner = quadCorner(gl_VertexID);\n" +
		"	vFlag = activeDraw == 1 ? 2 : inFlag;\n" +
		"	vLocal = vec2(0.0, corner.y * reach);\n" +
		"	gl_Position = fromScreen(mix(start, end, corner.x) + normal * (corner.y * reach));\n" +
		"}\n"

/**
 * The dot vertex shader: one instance per vertex (its store index is the instance index) or per
 * triangle (its centroid, from a per-instance ivec3 of corners), expanded to a six-vertex quad of
 * radius `sizePx` plus one pixel of fade.  A batched instance flagged active is clipped and drawn
 * again on top by its own draw, as the edges are.  A warning draw paints the marked dots and clips the rest.
 *
 * @param GlslDialect dialect          The target flavor.
 * @param Boolean     fromFaceCentroid True for the face-centroid dots, false for the vertex dots.
 * @return String The ready-to-compile source.
 * @warning See [overlayFaceFillVertexShader] for the Es300 caveat.
 */
internal fun overlayDotVertexShader(dialect: GlslDialect, fromFaceCentroid: Boolean): String =
	glslHeader(dialect) +
		(if (fromFaceCentroid) "layout(location = 0) in ivec3 inCorners;\n" else "") +
		"layout(location = 1) in int inFlag;\n" +
		"uniform int warningDraw;\n" +
		overlayVertexPrologue() +
		"void main() {\n" +
		"	if (activeDraw == 0 && (warningDraw == 1 ? (inFlag & 8) == 0 : (inFlag & 3) == 2)) {\n" +
		CLIP_INSTANCE_GLSL +
		"	}\n" +
		(
			if (fromFaceCentroid) {
				"	ivec3 corners = activeDraw == 1 ? activeIndices : inCorners;\n" +
					"	vec2 center = (toScreen(corners.x) + toScreen(corners.y) + toScreen(corners.z)) / 3.0;\n"
			} else {
				"	int localIndex = activeDraw == 1 ? activeIndices.x : gl_InstanceID;\n" +
					"	vec2 center = toScreen(localIndex);\n"
			}
		) +
		"	float reach = sizePx + 1.0;\n" +
		"	vec2 corner = quadCorner(gl_VertexID);\n" +
		"	vec2 offset = vec2(corner.x * 2.0 - 1.0, corner.y) * reach;\n" +
		"	vFlag = activeDraw == 1 ? 2 : (warningDraw == 1 ? $WARNING_FLAG_GLSL : inFlag);\n" +
		"	vLocal = offset;\n" +
		"	gl_Position = fromScreen(center + offset);\n" +
		"}\n"

/**
 * The one overlay fragment shader: the flag's role picks the idle, selected, or active color, its back-facing bit
 * scales the alpha by `backAlpha`, the shape decides the coverage (a fill has no soft edge, since one on tiled
 * triangles would seam), and the output is premultiplied for the Normal blend.
 *
 * The band alone reads the draw-order texture, discarding where a drawable in front of the edge's own was
 * drawn at its pixel.  A texel fetch, not a filtered sample, since the target is created filtering and an
 * order is not a color to blend.
 *
 * @param GlslDialect  dialect The target flavor.
 * @param OverlayShape shape   The coverage rule.
 * @return String The ready-to-compile source.
 */
internal fun overlayFragmentShader(dialect: GlslDialect, shape: OverlayShape): String =
	glslHeader(dialect) +
		"flat in int vFlag;\n" +
		"in vec2 vLocal;\n" +
		"uniform float sizePx;\n" +
		"uniform vec4 idleColor;\n" +
		"uniform vec4 selectedColor;\n" +
		"uniform vec4 activeColor;\n" +
		"uniform float backAlpha;\n" +
		(if (shape == OverlayShape.Band) "uniform sampler2D orderTexture;\nuniform int cullOrder;\n" else "") +
		(if (shape == OverlayShape.Round) "uniform float holeRadiusPx;\n" else "") + // above 0, the dot is a ring around a hole of this radius, in framebuffer pixels
		"out vec4 fragColor;\n" +
		"void main() {\n" +
		(
			if (shape == OverlayShape.Band) {
				"	if (cullOrder >= 0) {\n" +
					"		vec4 order = texelFetch(orderTexture, ivec2(gl_FragCoord.xy), 0);\n" +
					"		int front = int(order.r * 255.0 + 0.5) * 256 + int(order.g * 255.0 + 0.5);\n" +
					"		if (front > cullOrder) {\n" +
					"			discard;\n" +
					"		}\n" +
					"	}\n"
			} else {
				""
			}
		) +
		"	int role = vFlag & 3;\n" +
		"	vec4 color = role == 0 ? idleColor : (role == 1 ? selectedColor : activeColor);\n" +
		(
			when (shape) {
				OverlayShape.Fill -> {
					"	float coverage = 1.0;\n"
				}

				OverlayShape.Band -> {
					"	float coverage = clamp(sizePx - abs(vLocal.y) + 0.5, 0.0, 1.0);\n"
				}

				OverlayShape.Round -> {
					"	float reach = length(vLocal);\n" +
						"	float coverage = clamp(sizePx - reach + 0.5, 0.0, 1.0);\n" +
						"	if (holeRadiusPx > 0.0) {\n" +
						"		coverage = min(coverage, clamp(reach - holeRadiusPx + 0.5, 0.0, 1.0));\n" +
						"	}\n"
				}
			}
		) +
		"	float alpha = color.a * coverage * ((vFlag & 4) != 0 ? backAlpha : 1.0);\n" +
		"	fragColor = vec4(color.rgb * alpha, alpha);\n" +
		"}\n"