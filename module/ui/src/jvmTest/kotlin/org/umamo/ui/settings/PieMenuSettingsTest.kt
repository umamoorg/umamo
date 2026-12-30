package org.umamo.ui.settings

import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.kit.menu.PieMenuNumbering
import kotlin.test.Test
import kotlin.test.assertEquals

/** Verifies that the bundled pie menu default matches its Kotlin fallback. */
class PieMenuSettingsTest {
	/** Bundled default matches [PieMenuSettings.NUMBERING_DEFAULT] by key. */
	@Test
	fun theBundledNumberingMatchesTheFallback() {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())
		val settings = Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()), runBlocking { defaultSettingsJson() })

		assertEquals(PieMenuSettings.NUMBERING_DEFAULT.key, settings.getString(PieMenuSettings.NUMBERING_KEY))
		assertEquals(PieMenuNumbering.Sequential, PieMenuSettings.NUMBERING_DEFAULT, "Cardinal is opt-in")
	}

	/** Known keys round-trip through [PieMenuSettings.numberingFromKey]; unknown or null keys fall back to the default. */
	@Test
	fun aStoredKeyNamesItsNumbering() {
		for (numbering in PieMenuNumbering.entries) {
			assertEquals(numbering, PieMenuSettings.numberingFromKey(numbering.key), numbering.key)
		}

		assertEquals(PieMenuSettings.NUMBERING_DEFAULT, PieMenuSettings.numberingFromKey(null), "a missing key")
		assertEquals(PieMenuSettings.NUMBERING_DEFAULT, PieMenuSettings.numberingFromKey("spiral"), "a key from a newer build")
	}
}