package org.umamo.ui.settings

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.action.KeymapCategory
import org.umamo.ui.defaultSettingsJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies persisted fold state for preferences cards and keybinding categories. */
class PreferencesSettingsTest {
	/** Default collapsed list is empty so every card starts expanded. */
	@Test
	fun theBundledFoldListIsEmpty() {
		val settings = bundledSettings()

		assertEquals(JsonArray(emptyList()), settings.get(PreferencesSettings.COLLAPSED_SECTIONS_KEY))
		assertEquals(emptySet(), collapsedSectionIdsOf(settings))
	}

	/** Toggling a card collapses and persists its id; toggling again removes it. */
	@Test
	fun aToggleFoldsAndASecondOneOpens() {
		val settings = bundledSettings()
		val folds = PreferencesFolds(settings)

		folds.toggle(PreferencesSection.ViewportGrids)

		assertFalse(folds.isExpanded(PreferencesSection.ViewportGrids))
		assertTrue(folds.isExpanded(PreferencesSection.ViewportNavigation), "only the clicked card folds")
		assertEquals(setOf("viewport.grids"), collapsedSectionIdsOf(settings))

		folds.toggle(PreferencesSection.ViewportGrids)

		assertTrue(folds.isExpanded(PreferencesSection.ViewportGrids))
		assertEquals(emptySet(), collapsedSectionIdsOf(settings))
	}

	/** A sub-panel folds independently from its enclosing card. */
	@Test
	fun aSubPanelFoldsApartFromItsCard() {
		val folds = PreferencesFolds(bundledSettings())

		folds.toggle(PreferencesSection.ColorsMeshEditingEdge)

		assertTrue(folds.isExpanded(PreferencesSection.ColorsMeshEditing))
		assertFalse(folds.isExpanded(PreferencesSection.ColorsMeshEditingEdge))
		assertTrue(folds.isExpanded(PreferencesSection.ColorsMeshEditingVertex))
	}

	/** Reloading picks up external writes to collapsed sections. */
	@Test
	fun aReloadFollowsAnOutsideWrite() {
		val settings = bundledSettings()
		val folds = PreferencesFolds(settings)

		settings.set(PreferencesSettings.COLLAPSED_SECTIONS_KEY, JsonArray(listOf(JsonPrimitive("import.meshes"))))
		folds.reload()

		assertFalse(folds.isExpanded(PreferencesSection.ImportMeshes))
	}

	/** Non-array values return an empty set and non-string array entries are ignored. */
	@Test
	fun anUnreadableValueFoldsNothing() {
		val settings = bundledSettings()

		settings.set(PreferencesSettings.COLLAPSED_SECTIONS_KEY, JsonPrimitive("viewport.grids"))

		assertEquals(emptySet(), collapsedSectionIdsOf(settings), "a bare string")

		settings.set(PreferencesSettings.COLLAPSED_SECTIONS_KEY, JsonArray(listOf(JsonPrimitive(3), JsonPrimitive("viewport.grids"))))

		assertEquals(setOf("viewport.grids"), collapsedSectionIdsOf(settings), "a number among the ids")
	}

	/** Every card, sub-panel, and keybinding category uses a unique persistence id. */
	@Test
	fun everySectionHasItsOwnId() {
		val ids = PreferencesSection.entries.map { section -> section.id } + KeymapCategory.entries.map { category -> keybindingFoldId(category) }

		assertEquals(ids.size, ids.toSet().size, ids.toString())
	}

	/** Keybinding category cards persist independently under their own ids. */
	@Test
	fun aKeybindingCardFoldsUnderItsOwnId() {
		val settings = bundledSettings()
		val folds = PreferencesFolds(settings)

		folds.toggle(keybindingFoldId(KeymapCategory.Snap))

		assertFalse(folds.isExpanded(keybindingFoldId(KeymapCategory.Snap)))
		assertTrue(folds.isExpanded(keybindingFoldId(KeymapCategory.Select)))
		assertEquals(setOf("keybindings.snap"), collapsedSectionIdsOf(settings))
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