package org.umamo.editor.desktop.viewport

import org.lwjgl.glfw.GLFW
import org.lwjgl.opengl.GL
import org.lwjgl.system.MemoryUtil
import org.umamo.render.gl.GlRenderDevice

/**
 * The offscreen GL context on every desktop OS: a hidden GLFW window carrying a GL 3.3 core context, made
 * current on the render thread.  GLFW's global state, and the platform it runs on, belong to [GlfwLifecycle].
 */
internal class GlfwOffscreenGlContext : OffscreenGlContext {
	override val backendName: String
		get() = GlfwLifecycle.platformName()?.let { platform -> "GLFW on $platform" } ?: "GLFW"

	private var window: Long = MemoryUtil.NULL

	/** Why the last attempt failed, or null. */
	private var failure: String? = null

	/**
	 * Creates the GLFW hidden-window GL 3.3 core context on this thread and makes it current, keeping a
	 * description of any failure, GLFW's own where GLFW reports one, for [failureReason].
	 *
	 * @return Boolean True on success.
	 */
	override fun createAndMakeCurrent(): Boolean {
		failure = null

		try {
			val initFailure = GlfwLifecycle.ensureInitialized()

			if (initFailure != null) {
				failure = initFailure

				return false
			}

			window = GlfwLifecycle.createHiddenWindow()

			if (window == MemoryUtil.NULL) {
				failure = "glfwCreateWindow for a GL 3.3 core context failed: ${GlfwLifecycle.lastError()}"

				return false
			}

			GLFW.glfwMakeContextCurrent(window)
			GL.createCapabilities()

			return true
		} catch (loadFailure: LinkageError) {
			// A native library that will not load (a missing or rejected dylib, dll, or so) costs the viewport, not
			// the editor.
			failure = "the GLFW or OpenGL natives did not load: $loadFailure"
			destroy()

			return false
		} catch (glFailure: IllegalStateException) {
			failure = "OpenGL capabilities could not be created: ${glFailure.message}"
			destroy()

			return false
		}
	}

	override fun failureReason(): String? = failure

	override fun describeContext(): String = GlRenderDevice().describeBackend()

	/**
	 * Releases the GLFW window and unbinds the context.  Runs on the render thread, where the context is
	 * current, after the engine's glFinish barrier - or from a failed [createAndMakeCurrent], to release the
	 * window it made.  Does nothing once no window is held, so a second call is harmless.
	 */
	override fun destroy() {
		if (window != MemoryUtil.NULL) {
			GLFW.glfwMakeContextCurrent(MemoryUtil.NULL)
			GlfwLifecycle.destroyWindow(window)
			window = MemoryUtil.NULL
		}
	}
}