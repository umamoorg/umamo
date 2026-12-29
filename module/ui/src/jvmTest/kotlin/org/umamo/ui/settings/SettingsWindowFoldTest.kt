package org.umamo.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.jetbrains.compose.resources.stringResource
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.LocalSettings
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.settings_category_colors
import org.umamo.ui.resources.settings_category_viewport
import org.umamo.ui.resources.settings_colors_group_bone
import org.umamo.ui.resources.settings_colors_group_lattice
import org.umamo.ui.resources.settings_colors_group_weight
import org.umamo.ui.resources.settings_colors_role_hovered
import org.umamo.ui.resources.settings_colors_role_unkeyed
import org.umamo.ui.resources.settings_colors_weight_zero
import org.umamo.ui.resources.settings_interface_theme
import org.umamo.ui.resources.settings_section_display
import org.umamo.ui.resources.settings_viewport_show_by_default
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.ViewportColorSetting
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The preferences window's cards under real pointer input: a header click folds its card, the fold is written to
 * settings at once, and it is still folded when the window opens again.
 *
 * Everything inside the window is looked up in the unmerged tree: the card's click-swallowing clickable merges its
 * descendants, so a merged lookup resolves to the whole card.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsWindowFoldTest {
	/** Folding the Interface page's Display card hides its rows, persists, and survives closing and reopening. */
	@Test
	fun aFoldedCardStaysFoldedAcrossReopening() =
		runComposeUiTest {
			val settings = bundledSettings()
			val labels = mutableMapOf<String, String>()
			var open by mutableStateOf(true)
			setContent {
				labels["display"] = stringResource(Res.string.settings_section_display)
				labels["theme"] = stringResource(Res.string.settings_interface_theme)
				UmamoTheme {
					CompositionLocalProvider(LocalSettings provides settings) {
						Box(modifier = Modifier.size(width = 1000.dp, height = 800.dp)) {
							if (open) {
								SettingsWindow(onDismiss = {})
							}
						}
					}
				}
			}
			waitForIdle()
			onNodeWithText(labels.getValue("theme"), useUnmergedTree = true).assertExists()

			onNodeWithText(labels.getValue("display"), useUnmergedTree = true).performClick()
			waitForIdle()

			onNodeWithText(labels.getValue("theme"), useUnmergedTree = true).assertDoesNotExist()
			assertEquals(setOf(PreferencesSection.InterfaceDisplay.id), collapsedSectionIdsOf(settings))

			open = false
			waitForIdle()
			open = true
			waitForIdle()

			onNodeWithText(labels.getValue("theme"), useUnmergedTree = true).assertDoesNotExist()

			onNodeWithText(labels.getValue("display"), useUnmergedTree = true).performClick()
			waitForIdle()

			onNodeWithText(labels.getValue("theme"), useUnmergedTree = true).assertExists()
			assertEquals(emptySet(), collapsedSectionIdsOf(settings))
		}

	/**
	 * Two pages' cards sharing a title fold apart: the Interface page's Display card folded leaves the Viewport
	 * page's Display card open.
	 */
	@Test
	fun cardsSharingATitleFoldApart() =
		runComposeUiTest {
			val settings = bundledSettings()
			val labels = mutableMapOf<String, String>()
			setContent {
				labels["display"] = stringResource(Res.string.settings_section_display)
				labels["viewport"] = stringResource(Res.string.settings_category_viewport)
				labels["showByDefault"] = stringResource(Res.string.settings_viewport_show_by_default)
				UmamoTheme {
					CompositionLocalProvider(LocalSettings provides settings) {
						Box(modifier = Modifier.size(width = 1000.dp, height = 800.dp)) {
							SettingsWindow(onDismiss = {})
						}
					}
				}
			}
			waitForIdle()
			onNodeWithText(labels.getValue("display"), useUnmergedTree = true).performClick()
			waitForIdle()

			onNodeWithText(labels.getValue("viewport"), useUnmergedTree = true).performClick()
			waitForIdle()

			onNodeWithText(labels.getValue("showByDefault"), useUnmergedTree = true).assertExists()
		}

	/**
	 * The Colors page's Deformers card holds one sub-panel for the warp lattice and one for the bone, each with its own
	 * rows: the bone's six show the bone's own settings, its Unkeyed and Envelope rows among them, and folding the Bone
	 * sub-panel leaves the lattice's rows showing.
	 */
	@Test
	fun theDeformersCardHoldsALatticeAndABoneSubPanel() =
		runComposeUiTest {
			val settings = bundledSettings()
			// A color of its own under each bone key, which no lattice row holds.
			val boneColors =
				mapOf(
					ViewportColorSetting.BoneIdle.key to "#FF010203",
					ViewportColorSetting.BoneSelected.key to "#FF040506",
					ViewportColorSetting.BoneActive.key to "#FF070809",
					ViewportColorSetting.BonePending.key to "#FF0D0E0F",
					ViewportColorSetting.BoneHover.key to "#FF0A0B0C",
					ViewportColorSetting.BoneEnvelope.key to "#FF101112",
				)

			for ((key, hex) in boneColors) {
				settings.set(key, JsonPrimitive(hex))
			}

			val labels = mutableMapOf<String, String>()
			setContent {
				labels["colors"] = stringResource(Res.string.settings_category_colors)
				labels["lattice"] = stringResource(Res.string.settings_colors_group_lattice)
				labels["bone"] = stringResource(Res.string.settings_colors_group_bone)
				labels["hovered"] = stringResource(Res.string.settings_colors_role_hovered)
				labels["unkeyed"] = stringResource(Res.string.settings_colors_role_unkeyed)
				UmamoTheme {
					CompositionLocalProvider(LocalSettings provides settings) {
						Box(modifier = Modifier.size(width = 1000.dp, height = 800.dp)) {
							SettingsWindow(onDismiss = {})
						}
					}
				}
			}
			waitForIdle()
			onNodeWithText(labels.getValue("colors"), useUnmergedTree = true).performClick()
			waitForIdle()

			onNodeWithText(labels.getValue("lattice"), useUnmergedTree = true).assertExists()
			onNodeWithText(labels.getValue("bone"), useUnmergedTree = true).assertExists()
			assertEquals(2, onAllNodesWithText(labels.getValue("hovered"), useUnmergedTree = true).fetchSemanticsNodes().size, "a Hovered row for the lattice and one for the bone")
			assertEquals(2, onAllNodesWithText(labels.getValue("unkeyed"), useUnmergedTree = true).fetchSemanticsNodes().size, "an Unkeyed row for the lattice and one for the bone")

			for (hex in boneColors.values) {
				assertEquals(1, onAllNodesWithText(hex, useUnmergedTree = true).fetchSemanticsNodes().size, "$hex shows in one bone row")
			}

			// The Bone sub-panel is the page's last, below the fold of the window.
			onNodeWithText(labels.getValue("bone"), useUnmergedTree = true).performScrollTo().performClick()
			waitForIdle()

			assertEquals(1, onAllNodesWithText(labels.getValue("hovered"), useUnmergedTree = true).fetchSemanticsNodes().size, "the bone's rows fold away and the lattice's stay")
			assertEquals(1, onAllNodesWithText(labels.getValue("unkeyed"), useUnmergedTree = true).fetchSemanticsNodes().size)
			assertEquals(setOf(PreferencesSection.ColorsDeformersBone.id), collapsedSectionIdsOf(settings))
		}

	/** The Colors page's Mesh Editing card holds a Weight sub-panel whose one row shows and writes the zero weight color. */
	@Test
	fun theMeshEditingCardHoldsTheZeroWeightColor() =
		runComposeUiTest {
			val settings = bundledSettings()
			settings.set(ViewportColorSetting.WeightZero.key, JsonPrimitive("#FF010203"))
			val labels = mutableMapOf<String, String>()
			setContent {
				labels["colors"] = stringResource(Res.string.settings_category_colors)
				labels["weight"] = stringResource(Res.string.settings_colors_group_weight)
				labels["zero"] = stringResource(Res.string.settings_colors_weight_zero)
				UmamoTheme {
					CompositionLocalProvider(LocalSettings provides settings) {
						Box(modifier = Modifier.size(width = 1000.dp, height = 800.dp)) {
							SettingsWindow(onDismiss = {})
						}
					}
				}
			}
			waitForIdle()
			onNodeWithText(labels.getValue("colors"), useUnmergedTree = true).performClick()
			waitForIdle()

			onNodeWithText(labels.getValue("zero"), useUnmergedTree = true).assertExists()
			assertEquals(1, onAllNodesWithText("#FF010203", useUnmergedTree = true).fetchSemanticsNodes().size, "the row shows the setting's color")

			onNodeWithText(labels.getValue("weight"), useUnmergedTree = true).performScrollTo().performClick()
			waitForIdle()

			onNodeWithText(labels.getValue("zero"), useUnmergedTree = true).assertDoesNotExist()
			assertEquals(setOf(PreferencesSection.ColorsMeshEditingWeight.id), collapsedSectionIdsOf(settings))
		}

	/**
	 * Settings over the bundled defaults and an empty in-memory config directory - a first run's.
	 *
	 * @return Settings The loaded settings.
	 */
	private fun bundledSettings(): Settings {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())

		return Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()), runBlocking { defaultSettingsJson() })
	}
}