package org.umamo.ui.settings

import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.defaultSettingsJson
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins that a fresh install imports a skinning chain as the file stores it: a merged chain cannot be written back
 * to a CMO3, so the merge ships off.
 */
class LiftSkinningSettingTest {
	@Test
	fun theBundledDefaultLeavesTheMergeOff() {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())
		val settings = Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath()), runBlocking { defaultSettingsJson() })

		assertEquals(false, settings.getBoolean(IMPORT_LIFT_SKINNING_KEY))
	}
}