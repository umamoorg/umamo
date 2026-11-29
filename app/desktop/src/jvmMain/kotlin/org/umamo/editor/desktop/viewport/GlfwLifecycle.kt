package org.umamo.editor.desktop.viewport

import org.lwjgl.glfw.GLFW
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import org.umamo.storage.UmamoLog

/**
 * The system property that picks the GLFW platform the viewport's context opens on: `x11`, `wayland`, or `auto` for
 * GLFW's own choice, so the platforms can be compared on one machine.  Only a command line or JAVA_TOOL_OPTIONS sets
 * it: never application.jvmArgs, so no installed launcher carries it, which the release workflow asserts.
 */
internal const val GLFW_PLATFORM_PROPERTY = "umamo.glfwPlatform"

/** The hidden window's edge in pixels: the renderer draws only to framebuffer objects, so its own surface is unused. */
private const val HIDDEN_WINDOW_SIZE = 1

/**
 * The [GLFW_PLATFORM_PROPERTY] value as a GLFW platform.
 *
 * @param String? value The property's value, or null when it is unset.
 * @return Int? The GLFW_PLATFORM init hint it names, or null when it is unset or names no platform.
 */
internal fun glfwPlatformOverride(value: String?): Int? =
	when (value?.trim()?.lowercase()) {
		"x11" -> GLFW.GLFW_PLATFORM_X11
		"wayland" -> GLFW.GLFW_PLATFORM_WAYLAND
		"auto" -> GLFW.GLFW_ANY_PLATFORM
		else -> null
	}

/**
 * The GLFW platform the viewport's context opens on.
 *
 * The editor window is an X11 client through AWT, by way of XWayland on a Wayland session, so the context joins the
 * same display server and GL API whenever this GLFW can reach it.  Left to itself, GLFW follows XDG_SESSION_TYPE, or
 * its own probe order, to its Wayland backend, whose one context API is EGL, and NVIDIA's driver fails EGL context
 * creation on Wayland in an LWJGL process.  Windows and macOS builds of GLFW have no X11 backend, so they keep their
 * native platform.
 *
 * @param Int? override The platform [GLFW_PLATFORM_PROPERTY] asks for, or null when it asks for none.
 * @param String? display The DISPLAY environment variable, or null when it is unset.
 * @param Boolean x11Supported Whether this GLFW build has its X11 backend.
 * @return Int The GLFW_PLATFORM init hint.
 */
internal fun preferredGlfwPlatform(override: Int?, display: String?, x11Supported: Boolean): Int {
	if (override != null) {
		return override
	}

	return if (x11Supported && !display.isNullOrBlank()) GLFW.GLFW_PLATFORM_X11 else GLFW.GLFW_ANY_PLATFORM
}

/**
 * A GLFW platform's name, for the log.
 *
 * @param Int platform A GLFW platform id, as glfwGetPlatform returns it or GLFW_PLATFORM takes it.
 * @return String The platform's name.
 */
internal fun glfwPlatformLabel(platform: Int): String =
	when (platform) {
		GLFW.GLFW_PLATFORM_X11 -> "X11"
		GLFW.GLFW_PLATFORM_WAYLAND -> "Wayland"
		GLFW.GLFW_PLATFORM_WIN32 -> "Win32"
		GLFW.GLFW_PLATFORM_COCOA -> "Cocoa"
		GLFW.GLFW_PLATFORM_NULL -> "Null"
		GLFW.GLFW_ANY_PLATFORM -> "any platform"
		else -> "platform 0x${platform.toString(16)}"
	}

/**
 * The process's one owner of GLFW's global state.  GLFW initializes once per process, with the platform chosen by
 * [preferredGlfwPlatform], and its window calls run one at a time: every document's render engine calls them from its
 * own thread, and a document swap starts the next engine before the last one has released its window.
 */
internal object GlfwLifecycle {
	private val lock = Any()

	// The platform GLFW initialized on, or null until an initialization succeeds; a failed one is tried again by the
	// next engine.  Written under the lock, read from any thread for the log.
	@Volatile
	private var platform: String? = null

	/**
	 * The platform GLFW initialized on, for the log.
	 *
	 * @return String? The platform's name, or null while GLFW is not initialized.
	 */
	fun platformName(): String? = platform

	/**
	 * Initializes GLFW on the chosen platform, unless it already is.  When the X11 the default chose will not
	 * initialize, GLFW gets to choose instead; a platform [GLFW_PLATFORM_PROPERTY] asked for gets no such retry.
	 *
	 * @return String? Why GLFW did not initialize, in GLFW's own words where it gave any; null once it is initialized.
	 */
	fun ensureInitialized(): String? {
		synchronized(lock) {
			if (platform != null) {
				return null
			}

			val requested = System.getProperty(GLFW_PLATFORM_PROPERTY)
			val override = glfwPlatformOverride(requested)

			if (!requested.isNullOrBlank() && override == null) {
				UmamoLog.warn("[GL] -D$GLFW_PLATFORM_PROPERTY=$requested names no platform (x11, wayland, or auto); ignored")
			}

			val preferred = preferredGlfwPlatform(override, System.getenv("DISPLAY"), GLFW.glfwPlatformSupported(GLFW.GLFW_PLATFORM_X11))
			val firstFailure = initializeOn(preferred) ?: return null

			if (override != null || preferred == GLFW.GLFW_ANY_PLATFORM) {
				return firstFailure
			}

			UmamoLog.warn("[GL] $firstFailure; letting GLFW choose the platform")
			val secondFailure = initializeOn(GLFW.GLFW_ANY_PLATFORM) ?: return null

			return "$firstFailure; $secondFailure"
		}
	}

	/**
	 * Initializes GLFW on [requestedPlatform].  A failed glfwInit has already terminated GLFW, so another platform can
	 * be tried straight after.
	 *
	 * @param Int requestedPlatform The GLFW_PLATFORM init hint.
	 * @return String? Why glfwInit failed; null on success.
	 */
	private fun initializeOn(requestedPlatform: Int): String? {
		// glfwInit on macOS takes over the NSApplication delegate that AWT's open-file and quit handlers need
		// (MacAppDelegate.kt), so the delegate is captured first and handed back after.
		val appKitDelegate = currentAppKitDelegate()
		GLFW.glfwInitHint(GLFW.GLFW_PLATFORM, requestedPlatform)

		if (!GLFW.glfwInit()) {
			return "glfwInit on ${glfwPlatformLabel(requestedPlatform)} failed: ${lastError()}"
		}

		restoreAppKitDelegate(appKitDelegate)
		platform = glfwPlatformLabel(GLFW.glfwGetPlatform())

		return null
	}

	/**
	 * Creates a hidden window carrying a GL 3.3 core context, which the caller makes current on its own thread.
	 *
	 * @return Long The window, or MemoryUtil.NULL when GLFW refused it ([lastError] says why).
	 * @pre [ensureInitialized] returned null.
	 */
	fun createHiddenWindow(): Long =
		synchronized(lock) {
			GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE)
			GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3)
			GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3)
			GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE)
			GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_FORWARD_COMPAT, GLFW.GLFW_TRUE)
			GLFW.glfwCreateWindow(HIDDEN_WINDOW_SIZE, HIDDEN_WINDOW_SIZE, "umamo-offscreen", MemoryUtil.NULL, MemoryUtil.NULL)
		}

	/**
	 * Destroys a window [createHiddenWindow] made.  Its context must no longer be current on any thread but the
	 * caller's.
	 *
	 * @param Long window The window to destroy.
	 */
	fun destroyWindow(window: Long) {
		synchronized(lock) {
			GLFW.glfwDestroyWindow(window)
		}
	}

	/**
	 * GLFW's most recent error on the calling thread, as its code and description.  Reading it clears it.
	 *
	 * @return String The error, or a note that GLFW reported none.
	 */
	fun lastError(): String =
		MemoryStack.stackPush().use { stack ->
			val description = stack.mallocPointer(1)
			val code = GLFW.glfwGetError(description)

			if (code == GLFW.GLFW_NO_ERROR) {
				"GLFW reported no error"
			} else {
				"GLFW error 0x${code.toString(16)}: ${MemoryUtil.memUTF8Safe(description.get(0)) ?: "no description"}"
			}
		}
}