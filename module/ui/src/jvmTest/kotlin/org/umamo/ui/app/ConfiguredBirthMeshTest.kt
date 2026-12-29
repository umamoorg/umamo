package org.umamo.ui.app

import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.interop.art.BirthMeshMode
import org.umamo.interop.art.mesh.ArtMeshPreset
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.settings.IMPORT_BIRTH_MESH_KEY
import org.umamo.ui.settings.MESH_GENERATION_PRESET_KEY
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tests how [configuredBirthMesh] resolves birth mesh mode and preset from settings. */
class ConfiguredBirthMeshTest {
	/**
	 * Loads settings with empty defaults and no user file.
	 *
	 * @return Settings Unset settings instance.
	 */
	private fun emptySettings(): Settings {
		val fileSystem = FakeFileSystem()
		val configDirectory = "/config".toPath()
		fileSystem.createDirectories(configDirectory)

		return Settings.load(OkioAppStorage(fileSystem, configDirectory, "/data".toPath(), "/cache".toPath()), "{}")
	}

	@Test
	fun anUnsetInitialMeshIsGeneratedFromTheArtAtTheStandardPreset() {
		assertEquals(BirthMeshMode.Automatic(ArtMeshPreset.Standard.settings), configuredBirthMesh(emptySettings()))
	}

	@Test
	fun theSettingsPickTheModeAndThePreset() {
		val settings = emptySettings()

		settings.setString(IMPORT_BIRTH_MESH_KEY, "quad")
		assertEquals(BirthMeshMode.Quad, configuredBirthMesh(settings))

		settings.setString(IMPORT_BIRTH_MESH_KEY, "automatic")
		settings.setString(MESH_GENERATION_PRESET_KEY, "fine")
		assertEquals(BirthMeshMode.Automatic(ArtMeshPreset.Fine.settings), configuredBirthMesh(settings))

		settings.setString(IMPORT_BIRTH_MESH_KEY, "something-newer")
		assertEquals(BirthMeshMode.Automatic(ArtMeshPreset.Fine.settings), configuredBirthMesh(settings), "a value this version does not know reads as the default")
	}
}