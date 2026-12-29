package org.umamo.storage

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import java.io.File

/**
 * Builds the desktop [AppStorage] over the directories of the current user ([desktopDirectories]).  IO goes through the
 * real filesystem (`FileSystem.SYSTEM`).
 *
 * @param String applicationName The app's directory name (e.g. "umamo").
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
 * The app's directories: Linux follows XDG (`~/.config`, `~/.local/share`, `~/.cache`), macOS uses
 * `~/Library/Application Support` and `~/Library/Caches`, and Windows uses `%APPDATA%` and `%LOCALAPPDATA%`, where the
 * cache is a folder in the data directory because Windows has no place of its own for one.
 *
 * @param String   applicationName The app's directory name.
 * @param String   osName          The system's name, as the `os.name` property has it.
 * @param String   home            The user's home directory.
 * @param Function variable        Reads an environment variable, null when it is not set.
 * @return DesktopDirectories The directories.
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
			 * The app's directory in one of XDG's base directories.
			 *
			 * @param String name     The variable that moves the base directory.
			 * @param String fallback The base directory without it, from the home directory.
			 * @return String The app's directory.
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