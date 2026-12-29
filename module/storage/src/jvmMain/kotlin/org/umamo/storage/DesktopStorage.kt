package org.umamo.storage

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import java.io.File

/**
 * Builds desktop [AppStorage] over [desktopDirectories] using `FileSystem.SYSTEM`.
 *
 * @param String applicationName The app's directory name (e.g., "umamo").
 * @return AppStorage The desktop storage.
 */
fun desktopAppStorage(applicationName: String): AppStorage {
	val directories = desktopDirectories(applicationName, System.getProperty("os.name").orEmpty(), System.getProperty("user.home") ?: ".", System::getenv)

	return OkioAppStorage(
		FileSystem.SYSTEM,
		configDirectory = absolutePathOf(directories.config),
		dataDirectory = absolutePathOf(directories.data),
		cacheDirectory = absolutePathOf(directories.cache),
	)
}

/**
 * Where the app keeps its files on a desktop system.
 *
 * @property String config The config directory.
 * @property String data   The data directory.
 * @property String cache  The cache directory.
 */
internal class DesktopDirectories(val config: String, val data: String, val cache: String)

/**
 * Resolves per-OS app directories: XDG on Linux, Application Support / Caches on macOS,
 * and `%APPDATA%` / `%LOCALAPPDATA%` on Windows (with cache nested inside local data).
 *
 * @param String   applicationName The app's directory name.
 * @param String   osName          The `os.name` system property.
 * @param String   home            The user's home directory.
 * @param Function variable        Environment variable lookup returning null when unset.
 * @return DesktopDirectories The resolved directories.
 */
internal fun desktopDirectories(applicationName: String, osName: String, home: String, variable: (String) -> String?): DesktopDirectories {
	val os = osName.lowercase()

	return when {
		os.contains("win") -> {
			val roaming = variable("APPDATA") ?: "$home\\AppData\\Roaming"
			val local = variable("LOCALAPPDATA") ?: "$home\\AppData\\Local"

			DesktopDirectories(
				config = "$roaming\\$applicationName",
				data = "$local\\$applicationName",
				cache = "$local\\$applicationName\\cache",
			)
		}

		os.contains("mac") || os.contains("darwin") -> {
			val support = "$home/Library/Application Support/$applicationName"

			DesktopDirectories(config = support, data = support, cache = "$home/Library/Caches/$applicationName")
		}

		else -> {
			/**
			 * Resolves an XDG subdirectory, falling back to [home]/[fallback] when [name] is unset or blank.
			 *
			 * @param String name     Environment variable name overriding the base directory.
			 * @param String fallback Fallback directory relative to [home].
			 * @return String The resolved app subdirectory.
			 */
			fun underXdg(name: String, fallback: String): String = "${variable(name)?.takeIf { it.isNotBlank() } ?: "$home/$fallback"}/$applicationName"

			DesktopDirectories(
				config = underXdg("XDG_CONFIG_HOME", ".config"),
				data = underXdg("XDG_DATA_HOME", ".local/share"),
				cache = underXdg("XDG_CACHE_HOME", ".cache"),
			)
		}
	}
}

/**
 * A directory as an absolute okio [Path].
 *
 * @param String directory The directory.
 * @return Path The path.
 */
private fun absolutePathOf(directory: String): Path = File(directory).absolutePath.toPath()