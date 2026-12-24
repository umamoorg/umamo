package org.umamo.ui.viewport

import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.workspace.ViewportChromeState
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins the bundled defaults of the viewport settings to the Kotlin-side fallbacks: a fresh install and an
 * area with no settings behind it draw the same grid on each surface and show the same chrome.
 */
class ViewportSettingsTest {
	/** The chrome defaults resolve out of defaultSettings.json to the constants a standalone shell renders. */
	@Test
	fun theBundledChromeDefaultsMatchTheFallbacks() {
		val settings = bundledSettings()

		assertEquals(ViewportSettings.SHOW_TOOLBAR_DEFAULT, settings.getBoolean(ViewportSettings.SHOW_TOOLBAR_KEY), "the toolbar")
		assertEquals(ViewportSettings.SHOW_SIDEBAR_DEFAULT, settings.getBoolean(ViewportSettings.SHOW_SIDEBAR_KEY), "the sidebar")
		assertEquals(ViewportChromeState(showToolbar = true, showSidebar = true), ViewportChromeState())
	}

	/** Each surface's pair resolves out of defaultSettings.json to the constants the code falls back on. */
	@Test
	fun theBundledGridDefaultsMatchTheFallbacks() {
		val settings = bundledSettings()

		for (surface in OverlaySurface.entries) {
			val default = GridConfig.applicationDefault(surface)
			assertEquals(default.scale.toDouble(), settings.getDouble(ViewportSettings.gridScaleKey(surface)), "$surface scale")
			assertEquals(default.subdivisions, settings.getInt(ViewportSettings.gridSubdivisionsKey(surface)), "$surface subdivisions")
		}

		assertEquals(100.0, settings.getDouble(ViewportSettings.GRID_SCALE_KEY), "the 2D viewport's world grid")
		assertEquals(10, settings.getInt(ViewportSettings.GRID_SUBDIVISIONS_KEY))
		assertEquals(256.0, settings.getDouble(ViewportSettings.UV_GRID_SCALE_KEY), "the UV editor's texel grid")
		assertEquals(8, settings.getInt(ViewportSettings.UV_GRID_SUBDIVISIONS_KEY))
	}

	/** The zero weight color resolves out of defaultSettings.json to the constant the code falls back on. */
	@Test
	fun theBundledZeroWeightColorMatchesTheFallback() {
		assertEquals(ViewportColorSettings.WEIGHT_ZERO_DEFAULT, bundledSettings().getString(ViewportColorSettings.WEIGHT_ZERO_KEY))
	}

	/** Each deformer color resolves out of defaultSettings.json to the constant the code falls back on. */
	@Test
	fun theBundledDeformerColorsMatchTheFallbacks() {
		val settings = bundledSettings()
		val fallbackByKey =
			mapOf(
				ViewportColorSettings.LATTICE_IDLE_KEY to ViewportColorSettings.LATTICE_IDLE_DEFAULT,
				ViewportColorSettings.LATTICE_SELECTED_KEY to ViewportColorSettings.LATTICE_SELECTED_DEFAULT,
				ViewportColorSettings.LATTICE_ACTIVE_KEY to ViewportColorSettings.LATTICE_ACTIVE_DEFAULT,
				ViewportColorSettings.LATTICE_PENDING_KEY to ViewportColorSettings.LATTICE_PENDING_DEFAULT,
				ViewportColorSettings.LATTICE_HOVER_KEY to ViewportColorSettings.LATTICE_HOVER_DEFAULT,
				ViewportColorSettings.BONE_IDLE_KEY to ViewportColorSettings.BONE_IDLE_DEFAULT,
				ViewportColorSettings.BONE_SELECTED_KEY to ViewportColorSettings.BONE_SELECTED_DEFAULT,
				ViewportColorSettings.BONE_ACTIVE_KEY to ViewportColorSettings.BONE_ACTIVE_DEFAULT,
				ViewportColorSettings.BONE_PENDING_KEY to ViewportColorSettings.BONE_PENDING_DEFAULT,
				ViewportColorSettings.BONE_HOVER_KEY to ViewportColorSettings.BONE_HOVER_DEFAULT,
			)

		for ((key, fallback) in fallbackByKey) {
			assertEquals(fallback, settings.getString(key), key)
		}
	}

	/**
	 * Settings over the bundled defaults and an empty in-memory config directory - a first run's.
	 *
	 * @return Settings The loaded settings.
	 */
	private fun bundledSettings(): Settings {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())

		return Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath()), runBlocking { defaultSettingsJson() })
	}
}