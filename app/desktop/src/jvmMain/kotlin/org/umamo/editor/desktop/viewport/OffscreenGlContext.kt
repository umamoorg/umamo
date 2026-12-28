package org.umamo.editor.desktop.viewport

import org.lwjgl.system.Configuration
import org.umamo.editor.desktop.PACKAGED_VERSION_PROPERTY

/**
 * Off-screen GL 3.3+ core context owned by one render thread.  [createAndMakeCurrent],
 * [describeContext], and [destroy] all run on that thread in order.
 */
internal interface OffscreenGlContext {
	/**
	 * A short backend label for the startup log line (for example "GLFW"), so the log
	 * records which path the running OS actually took.
	 */
	val backendName: String

	/**
	 * Creates the context and makes it current on the calling (render) thread.  On failure returns false so
	 * the caller degrades to a blank viewport rather than crashing - the same graceful fallback the engine
	 * already applies when GL is unavailable - and holds nothing: whatever the attempt made before it failed is
	 * released again.
	 *
	 * @return Boolean True on success (a context is now current), false to degrade to a blank viewport.
	 */
	fun createAndMakeCurrent(): Boolean

	/**
	 * Why the last [createAndMakeCurrent] failed, in the backend's own words, for the log line a bug report
	 * reads; null when it has not failed.
	 *
	 * @return String? The failure's description, or null.
	 */
	fun failureReason(): String?

	/**
	 * The renderer / version / vendor / GLSL of the current context, for the startup diagnostic.  Valid only
	 * after a successful [createAndMakeCurrent].
	 *
	 * @return String The context description.
	 */
	fun describeContext(): String

	/**
	 * Releases the context on the render thread.  Must NOT call glFinish - the engine issues one glFinish
	 * barrier before disposing its GL resources, and this runs last, after that barrier.  Harmless when
	 * nothing is held, which is how the engine can call it after a failed [createAndMakeCurrent] too.
	 */
	fun destroy()
}

/**
 * Selects the offscreen GL context implementation for the running OS.  GLFW is used on all platforms.
 *
 * @return OffscreenGlContext The context backend for this OS.
 */
internal fun createOffscreenGlContext(): OffscreenGlContext {
	configureLwjglNatives()

	return GlfwOffscreenGlContext()
}

/**
 * Sets how LWJGL finds and checks its native libraries on this OS, before anything loads them - the viewport's
 * render thread and the headless self-check alike, so both load them the same way.
 */
internal fun configureLwjglNatives() {
	if (isMacOs()) {
		// https://javadoc.lwjgl.org/org/lwjgl/glfw/package-summary.html#using-glfw-on-macos-heading
		Configuration.GLFW_LIBRARY_NAME.set("glfw_async")

		// Packaged bundle natives are re-signed during packaging, so their hashes differ from LWJGL's reference hashes.
		if (System.getProperty(PACKAGED_VERSION_PROPERTY) != null) {
			Configuration.DISABLE_HASH_CHECKS.set(true)
		}
	}
}