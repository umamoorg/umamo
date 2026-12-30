package org.umamo.render.glsl

/**
 * GLSL version flavor for GL-family backends (desktop GL 3.3 core and Android GLES 3.0).
 */
internal enum class GlslDialect {
	/** Desktop OpenGL 3.3 core profile. */
	Core330,

	/** OpenGL ES 3.0 - the Android baseline (3.0 is the floor because VAOs and gl_VertexID need it). */
	Es300,
}

/**
 * Returns the `#version` preamble for [dialect], including the precision qualifiers ES requires
 * (omitting them fails to compile on ES where fragment shaders have no default precision).
 *
 * @param GlslDialect dialect The target flavor.
 * @return String The preamble, newline-terminated.
 */
internal fun glslHeader(dialect: GlslDialect): String =
	when (dialect) {
		GlslDialect.Core330 -> "#version 330 core\n"
		GlslDialect.Es300 -> "#version 300 es\nprecision highp float;\nprecision highp int;\n"
	}