package org.umamo.storage

import kotlin.test.Test
import kotlin.test.assertEquals

/** Unit tests for [desktopDirectories] across Linux, macOS, and Windows path rules. */
class DesktopStorageTest {
	private fun directoriesOn(osName: String, home: String, vararg variables: Pair<String, String>): List<String> {
		val directories = desktopDirectories("umamo", osName, home, mapOf(*variables)::get)

		return listOf(directories.config, directories.data, directories.cache)
	}

	@Test
	fun linuxFollowsXdg() {
		assertEquals(listOf("/home/rin/.config/umamo", "/home/rin/.local/share/umamo", "/home/rin/.cache/umamo"), directoriesOn("Linux", "/home/rin"))
		assertEquals(
			listOf("/config/umamo", "/data/umamo", "/cache/umamo"),
			directoriesOn("Linux", "/home/rin", "XDG_CONFIG_HOME" to "/config", "XDG_DATA_HOME" to "/data", "XDG_CACHE_HOME" to "/cache"),
		)
	}

	@Test
	fun anEmptyXdgVariableIsNotADirectory() {
		assertEquals("/home/rin/.cache/umamo", directoriesOn("Linux", "/home/rin", "XDG_CACHE_HOME" to "").last())
	}

	@Test
	fun macOsKeepsTheCacheOutOfApplicationSupport() {
		assertEquals(
			listOf("/Users/rin/Library/Application Support/umamo", "/Users/rin/Library/Application Support/umamo", "/Users/rin/Library/Caches/umamo"),
			directoriesOn("Mac OS X", "/Users/rin"),
		)
	}

	@Test
	fun windowsKeepsTheCacheInItsLocalData() {
		assertEquals(
			listOf("D:\\Roaming\\umamo", "D:\\Local\\umamo", "D:\\Local\\umamo\\cache"),
			directoriesOn("Windows 11", "C:\\Users\\rin", "APPDATA" to "D:\\Roaming", "LOCALAPPDATA" to "D:\\Local"),
		)
		assertEquals(
			listOf("C:\\Users\\rin\\AppData\\Roaming\\umamo", "C:\\Users\\rin\\AppData\\Local\\umamo", "C:\\Users\\rin\\AppData\\Local\\umamo\\cache"),
			directoriesOn("Windows 11", "C:\\Users\\rin"),
		)
	}
}