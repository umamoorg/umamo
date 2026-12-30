package org.umamo.ui.settings

import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.defaultSettingsJson
import kotlin.test.Test
import kotlin.test.assertEquals

/** Verifies that bundled Parameters panel defaults match Kotlin fallbacks. */
class ParametersSettingsTest {
	/** Bundled default matches [ParametersSettings.REPEAT_CONTROL_DEFAULT] by key. */
	@Test
	fun theBundledRepeatControlMatchesTheFallback() {
		val settings = bundledSettings()

		assertEquals(ParametersSettings.REPEAT_CONTROL_DEFAULT.key, settings.getString(ParametersSettings.REPEAT_CONTROL_KEY))
		assertEquals(RepeatControlSetting.Dial, ParametersSettings.REPEAT_CONTROL_DEFAULT, "the dial stays the default")
	}

	/** Known keys round-trip through [RepeatControlSetting.fromKey]; unknown or null keys fall back to the default. */
	@Test
	fun aStoredKeyNamesItsChoice() {
		for (setting in RepeatControlSetting.entries) {
			assertEquals(setting, RepeatControlSetting.fromKey(setting.key), setting.key)
		}

		assertEquals(ParametersSettings.REPEAT_CONTROL_DEFAULT, RepeatControlSetting.fromKey(null), "a missing key")
		assertEquals(ParametersSettings.REPEAT_CONTROL_DEFAULT, RepeatControlSetting.fromKey("knob"), "a key from a newer build")
	}

	/**
	 * Loads settings from bundled defaults with an empty in-memory config directory.
	 *
	 * @return Settings Loaded settings.
	 */
	private fun bundledSettings(): Settings {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())

		return Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()), runBlocking { defaultSettingsJson() })
	}
}