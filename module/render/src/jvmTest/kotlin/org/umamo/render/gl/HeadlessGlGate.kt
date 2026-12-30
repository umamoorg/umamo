package org.umamo.render.gl

import org.junit.Assume
import org.lwjgl.glfw.GLFW
import org.lwjgl.glfw.GLFWErrorCallback
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL14
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL21
import org.lwjgl.opengl.GL30
import org.lwjgl.opengl.GL31
import org.lwjgl.system.MemoryUtil

// Set by CI (-Dumamo.requireGl=true) to make a missing GL context a hard failure instead of a skip.
private const val REQUIRE_GL_PROPERTY = "umamo.requireGl"

// Retries per acquisition because Xvfb + Mesa software GL context creation can fail intermittently.
private const val ACQUIRE_ATTEMPT_LIMIT = 3

// Matches the hidden 1x1 window's default framebuffer and initial viewport size.
private const val HIDDEN_WINDOW_SIZE = 1

// The process-wide context: created on first use, then kept current for the JVM's lifetime.
private var sharedGlWindow: Long = MemoryUtil.NULL
private var sharedGlAttempted = false
private var acquireFailureReason: String? = null
private var lastGlfwErrorText: String? = null

/**
 * Prepares the shared headless GL context for a test, skipping when none is available.
 *
 * Fails instead of skipping when `-Dumamo.requireGl=true` is set.
 *
 * @param String tag The test's log tag, e.g. "[world-axis-lines]".
 */
internal fun requireHeadlessGl(tag: String) {
	val window = acquireSharedGlWindow()

	if (window == MemoryUtil.NULL) {
		val message = "$tag no GL context (${acquireFailureReason ?: "cause not reported"})"

		if (System.getProperty(REQUIRE_GL_PROPERTY).toBoolean()) {
			// CI opted in: a missing context means the GL suite would cover nothing, so fail loudly.
			throw AssertionError("$message, and -D$REQUIRE_GL_PROPERTY=true requires one")
		}

		Assume.assumeTrue(message, false)

		return
	}

	resetSharedGlState()
}

/**
 * Returns the process-wide GL context, creating it on first call and caching the outcome.
 *
 * @return Long The GLFW window handle carrying the context, or MemoryUtil.NULL if none could be had.
 */
private fun acquireSharedGlWindow(): Long {
	if (sharedGlAttempted) {
		return sharedGlWindow
	}

	sharedGlAttempted = true
	installGlfwErrorReporting()

	for (attempt in 1..ACQUIRE_ATTEMPT_LIMIT) {
		lastGlfwErrorText = null
		val window = createHeadlessGlWindow()

		if (window != MemoryUtil.NULL) {
			sharedGlWindow = window
			GLFW.glfwMakeContextCurrent(window)
			GL.createCapabilities()

			return sharedGlWindow
		}

		System.err.println("[headless-gl] attempt $attempt/$ACQUIRE_ATTEMPT_LIMIT failed: $acquireFailureReason")
	}

	return MemoryUtil.NULL
}

/**
 * Creates a hidden 1x1 GL 3.3 core window, recording which GLFW step failed.
 *
 * @return Long The GLFW window handle, or MemoryUtil.NULL on failure.
 */
private fun createHeadlessGlWindow(): Long {
	if (!GLFW.glfwInit()) {
		acquireFailureReason = describeAcquireFailure("glfwInit() returned false")

		return MemoryUtil.NULL
	}

	GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE)
	GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3)
	GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3)
	GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE)
	GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_FORWARD_COMPAT, GLFW.GLFW_TRUE)
	val window = GLFW.glfwCreateWindow(HIDDEN_WINDOW_SIZE, HIDDEN_WINDOW_SIZE, "umamo-headless", MemoryUtil.NULL, MemoryUtil.NULL)

	if (window == MemoryUtil.NULL) {
		acquireFailureReason = describeAcquireFailure("glfwCreateWindow() returned NULL")
		// glfwInit succeeded, so the platform layer is up and owes a matching terminate before a retry.
		GLFW.glfwTerminate()

		return MemoryUtil.NULL
	}

	return window
}

/**
 * Routes GLFW error diagnostics to stderr and keeps the latest text for acquisition-failure messages.
 */
private fun installGlfwErrorReporting() {
	GLFWErrorCallback
		.create { errorCode, descriptionPointer ->
			val text = "GLFW error 0x${errorCode.toString(16)}: ${GLFWErrorCallback.getDescription(descriptionPointer)}"
			lastGlfwErrorText = text
			System.err.println("[headless-gl] $text")
		}.set()
}

/**
 * Joins the failing GLFW call to whatever the error callback reported for it.
 *
 * @param String step The GLFW call that failed, named as it appears in the source.
 * @return String A one-line reason suitable for a skip message or an assertion failure.
 */
private fun describeAcquireFailure(step: String): String = "$step; ${lastGlfwErrorText ?: "no GLFW error reported"}"

/**
 * Restores the GL state touched by the renderer to post-creation defaults between tests.
 *
 * GL objects stay alive because each test builds its own [GlRenderDevice] and handles die with the JVM.
 */
private fun resetSharedGlState() {
	GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0)
	GL30.glBindVertexArray(0)
	GL20.glUseProgram(0)
	GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)
	GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0)
	GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0)
	GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0)
	GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0)
	GL13.glActiveTexture(GL13.GL_TEXTURE0)
	GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0)
	GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0)

	GL11.glDisable(GL11.GL_SCISSOR_TEST)
	GL11.glDisable(GL11.GL_BLEND)
	GL11.glDisable(GL11.GL_CULL_FACE)
	GL11.glDisable(GL11.GL_DEPTH_TEST)
	GL11.glDisable(GL11.GL_STENCIL_TEST)
	GL11.glDisable(GL30.GL_RASTERIZER_DISCARD)

	GL14.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO)
	GL11.glFrontFace(GL11.GL_CCW)
	GL11.glCullFace(GL11.GL_BACK)
	GL11.glColorMask(true, true, true, true)
	GL11.glDepthMask(true)
	GL11.glClearColor(0f, 0f, 0f, 0f)
	GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4)
	GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4)
	GL11.glViewport(0, 0, HIDDEN_WINDOW_SIZE, HIDDEN_WINDOW_SIZE)
}