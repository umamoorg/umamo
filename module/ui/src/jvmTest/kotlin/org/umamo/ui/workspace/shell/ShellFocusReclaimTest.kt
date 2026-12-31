package org.umamo.ui.workspace.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.FilePicker
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.bundledBrushSettings
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** Verifies that Escape still closes Preferences after dropdown picks, locale rebuilds, and field commits. */
@OptIn(ExperimentalTestApi::class)
class ShellFocusReclaimTest {
	/** Escape closes Preferences with no prior interaction. */
	@Test
	fun escapeClosesPreferences() =
		runWithDefaultLocaleRestored {
			val registry = CommandRegistry()
			mount(this, registry)
			openPreferences(this, registry)
			pressEscape(this)
			assertEquals(0, onAllNodesWithText(SETTINGS_TITLE_ENGLISH).fetchSemanticsNodes().size, "Escape has to close Preferences")
		}

	/** Escape closes Preferences after picking a theme from the dropdown. */
	@Test
	fun escapeClosesPreferencesAfterPickingATheme() =
		runWithDefaultLocaleRestored {
			val registry = CommandRegistry()
			mount(this, registry)
			openPreferences(this, registry)
			onNodeWithContentDescription(THEME_DARK_ENGLISH).performClick()
			waitForIdle()
			onNodeWithText(THEME_LIGHT_ENGLISH).performClick()
			waitForIdle()
			pressEscape(this)
			assertEquals(0, onAllNodesWithText(SETTINGS_TITLE_ENGLISH).fetchSemanticsNodes().size, "Escape has to close Preferences")
		}

	/** Escape closes Preferences after switching language, which rebuilds localized content. */
	@Test
	fun escapeClosesPreferencesAfterPickingALanguage() =
		runWithDefaultLocaleRestored {
			val registry = CommandRegistry()
			mount(this, registry)
			openPreferences(this, registry)
			onNodeWithContentDescription(LANGUAGE_ENGLISH).performClick()
			waitForIdle()
			onNodeWithText(LANGUAGE_JAPANESE).performClick()
			waitForIdle()
			assertEquals(1, onAllNodesWithText(SETTINGS_TITLE_JAPANESE).fetchSemanticsNodes().size, "the pick has to switch the language with Preferences still open")
			pressEscape(this)
			assertEquals(0, onAllNodesWithText(SETTINGS_TITLE_JAPANESE).fetchSemanticsNodes().size, "Escape has to close Preferences")
		}

	/** Escape closes Preferences after switching language while a text field is focused. */
	@Test
	fun escapeClosesPreferencesAfterPickingALanguageMidEdit() =
		runWithDefaultLocaleRestored {
			val registry = CommandRegistry()
			mount(this, registry)
			openPreferences(this, registry)
			tapHistoryStepsField(this)
			onNodeWithContentDescription(LANGUAGE_ENGLISH).performClick()
			waitForIdle()
			onNodeWithText(LANGUAGE_JAPANESE).performClick()
			waitForIdle()
			assertEquals(1, onAllNodesWithText(SETTINGS_TITLE_JAPANESE).fetchSemanticsNodes().size, "the pick has to switch the language with Preferences still open")
			pressEscape(this)
			assertEquals(0, onAllNodesWithText(SETTINGS_TITLE_JAPANESE).fetchSemanticsNodes().size, "Escape has to close Preferences")
		}

	/** Escape closes Preferences after committing a typed field value with Enter. */
	@Test
	fun escapeClosesPreferencesAfterAnEnterCommit() =
		runWithDefaultLocaleRestored {
			val registry = CommandRegistry()
			mount(this, registry)
			openPreferences(this, registry)
			tapHistoryStepsField(this)
			onNode(hasSetTextAction()).performTextReplacement(HISTORY_STEPS_TYPED)
			onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()
			assertEquals(1, onAllNodesWithText(HISTORY_STEPS_TYPED, useUnmergedTree = true).fetchSemanticsNodes().size, "Enter has to commit the typed value")
			pressEscape(this)
			assertEquals(0, onAllNodesWithText(SETTINGS_TITLE_ENGLISH).fetchSemanticsNodes().size, "Escape has to close Preferences")
		}

	/** Escape closes Preferences after pressing Enter on an unchanged field value. */
	@Test
	fun escapeClosesPreferencesAfterAnUnchangedEnter() =
		runWithDefaultLocaleRestored {
			val registry = CommandRegistry()
			mount(this, registry)
			openPreferences(this, registry)
			tapHistoryStepsField(this)
			onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()
			assertEquals(0, onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size, "Enter has to close the field")
			pressEscape(this)
			assertEquals(0, onAllNodesWithText(SETTINGS_TITLE_ENGLISH).fetchSemanticsNodes().size, "Escape has to close Preferences")
		}

	/**
	 * Runs a UI test and restores the process-wide default locale afterwards.
	 *
	 * @param Function block Test body.
	 */
	private fun runWithDefaultLocaleRestored(block: suspend ComposeUiTest.() -> Unit) {
		val defaultLocale = Locale.getDefault()

		try {
			runComposeUiTest { block() }
		} finally {
			Locale.setDefault(defaultLocale)
		}
	}

	/**
	 * Mounts [PersistentEditorShell] with bundled default settings.
	 *
	 * @param ComposeUiTest   test     Running UI test.
	 * @param CommandRegistry registry Command registry populated by the shell.
	 */
	private fun mount(test: ComposeUiTest, registry: CommandRegistry) {
		val settings = bundledSettings()
		test.setContent {
			CompositionLocalProvider(LocalSettings provides settings, LocalBrushSettings provides bundledBrushSettings()) {
				PersistentEditorShell(commandRegistry = registry, filePicker = NoFilePicker)
			}
		}
		test.waitForIdle()
	}

	/**
	 * Opens Preferences via `edit.preferences` and asserts it is visible.
	 *
	 * @param ComposeUiTest   test     Running UI test.
	 * @param CommandRegistry registry Command registry.
	 */
	private fun openPreferences(test: ComposeUiTest, registry: CommandRegistry) {
		test.runOnIdle { registry.invoke("edit.preferences") }
		test.waitForIdle()
		assertEquals(1, test.onAllNodesWithText(SETTINGS_TITLE_ENGLISH).fetchSemanticsNodes().size, "Preferences has to open")
	}

	/**
	 * Taps the History Steps field to open text editing (a drag would scrub instead).
	 * Uses the unmerged tree because the card merges its descendants.
	 *
	 * @param ComposeUiTest test Running UI test.
	 */
	private fun tapHistoryStepsField(test: ComposeUiTest) {
		test.onNodeWithText(HISTORY_STEPS_VALUE, useUnmergedTree = true).performMouseInput {
			advanceEventTime(GESTURE_GAP_MILLIS)
			moveTo(center)
			press()
			advanceEventTime(GESTURE_STEP_MILLIS)
			release()
		}
		test.waitForIdle()
		assertEquals(1, test.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size, "the tap has to open the field for editing")
	}

	/**
	 * Presses and releases Escape at the root node.
	 *
	 * @param ComposeUiTest test Running UI test.
	 */
	private fun pressEscape(test: ComposeUiTest) {
		test.onRoot().performKeyInput { pressKey(Key.Escape) }
		test.waitForIdle()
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

	/** Unused file picker implementation. */
	private object NoFilePicker : FilePicker {
		override suspend fun openFile(extensions: List<String>): PlatformFile? = null

		override suspend fun saveFile(suggestedName: String, extension: String): PlatformFile? = null
	}

	private companion object {
		/** The Preferences window's title in English and in Japanese. */
		const val SETTINGS_TITLE_ENGLISH = "Settings"
		const val SETTINGS_TITLE_JAPANESE = "設定"

		/** The language dropdown's current value, which doubles as its accessible label, and the option picked. */
		const val LANGUAGE_ENGLISH = "English"
		const val LANGUAGE_JAPANESE = "日本語"

		/** The theme dropdown's current value, which doubles as its accessible label, and the option picked. */
		const val THEME_DARK_ENGLISH = "Dark"
		const val THEME_LIGHT_ENGLISH = "Light"

		/** The History Steps field's value under the bundled defaults, and the one a case types over it. */
		const val HISTORY_STEPS_VALUE = "200"
		const val HISTORY_STEPS_TYPED = "150"

		/** The time between two pointer events of one gesture, and between two separate gestures. */
		const val GESTURE_STEP_MILLIS = 16L
		const val GESTURE_GAP_MILLIS = 1_000L
	}
}