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
import kotlin.test.assertTrue

/** Verifies that bundled viewport defaults match Kotlin fallbacks. */
class ViewportSettingsTest {
	/** Bundled chrome defaults match [ViewportSettings] and [ViewportChromeState]. */
	@Test
	fun theBundledChromeDefaultsMatchTheFallbacks() {
		val settings = bundledSettings()

		assertEquals(ViewportSettings.SHOW_TOOLBAR_DEFAULT, settings.getBoolean(ViewportSettings.SHOW_TOOLBAR_KEY), "the toolbar")
		assertEquals(ViewportSettings.SHOW_SIDEBAR_DEFAULT, settings.getBoolean(ViewportSettings.SHOW_SIDEBAR_KEY), "the sidebar")
		assertEquals(ViewportChromeState(showToolbar = true, showSidebar = true), ViewportChromeState())
	}

	/** Bundled zoom steps match [ViewportSettings], and scaling with the zoom is on. */
	@Test
	fun theBundledZoomStepsMatchTheFallbacks() {
		val settings = bundledSettings()

		assertEquals(ViewportSettings.ZOOM_STEP_DEFAULT, settings.getDouble(ViewportSettings.ZOOM_STEP_KEY), "the step")
		assertEquals(ViewportSettings.ZOOM_STEP_COARSE_DEFAULT, settings.getDouble(ViewportSettings.ZOOM_STEP_COARSE_KEY), "the Shift step")
		assertEquals(ViewportSettings.ZOOM_STEP_SCALES_DEFAULT, settings.getBoolean(ViewportSettings.ZOOM_STEP_SCALES_KEY), "whether both scale")
		assertTrue(ViewportSettings.ZOOM_STEP_SCALES_DEFAULT)
	}

	/** Bundled grid defaults match [GridConfig.applicationDefault] per surface. */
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

	/** Bundled overlay colors match [ViewportColorSetting.defaultHex]. */
	@Test
	fun theBundledColorsMatchTheFallbacks() {
		val settings = bundledSettings()

		for (setting in ViewportColorSetting.entries) {
			assertEquals(setting.defaultHex, settings.getString(setting.key), setting.key)
		}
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