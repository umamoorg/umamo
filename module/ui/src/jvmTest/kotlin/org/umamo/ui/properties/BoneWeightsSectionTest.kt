package org.umamo.ui.properties

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.ui.LocalSettings
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.properties_bone_weight_deformer
import org.umamo.ui.resources.properties_bone_weight_parent
import org.umamo.ui.resources.properties_section_bone_weights
import org.umamo.ui.sidebar.ProvideSidebarLocals
import org.umamo.ui.sidebar.builtInSidebarRegistry
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.transform.SkinTestRig
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.commands.inMemorySettings
import org.umamo.ui.workspace.spaces.properties.PropertiesSpace
import kotlin.test.Test
import kotlin.test.assertNotEquals

/**
 * The Properties panel's Bone Weights section, mounted on the Data tab over the skin rig: a skinned drawable lists
 * each deformer it is weighted to by name with its vertex count, then the weight left with its parent, and a
 * drawable with no skin shows no such section.
 */
@OptIn(ExperimentalTestApi::class)
class BoneWeightsSectionTest {
	private companion object {
		/** The upper bone's name in the mounted rig. */
		const val UPPER_NAME = "Upper Arm"
	}

	/**
	 * Mounts the Properties panel on its Data tab, showing one of the rig's drawables, at density 1.
	 *
	 * @param DrawableId drawableId The drawable to show.
	 */
	private fun ComposeUiTest.mountDataShowing(drawableId: DrawableId) {
		// The upper bone under a name of its own, so its line is seen to show the name and not the id.
		val rig = SkinTestRig.model()
		val session = EditorSession(rig.copy(deformers = rig.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == SkinTestRig.upper) deformer.copy(name = UPPER_NAME) else deformer }))
		val target = SelectionTarget.Drawable(drawableId)
		session.setSelection(Selection(setOf(target), target))
		val settings = inMemorySettings()
		val scope = AreaScope("properties")
		scope.spaceState(PROPERTIES_VIEW_STATE_KEY) { PropertiesViewState() }.activeTab = PropertyTabId.Data
		setContent {
			UmamoTheme {
				ProvideSidebarLocals(
					session,
					builtInSidebarRegistry(),
					LocalDensity provides Density(1f),
					LocalSettings provides settings,
					LocalPropertyTabRegistry provides defaultPropertyTabRegistry(),
				) {
					Box(modifier = Modifier.size(420.dp, 900.dp)) {
						PropertiesSpace(scope)
					}
				}
			}
		}
		waitForIdle()
	}

	@Test
	fun aSkinnedDrawableListsItsWeightedDeformersAndItsParent() =
		runComposeUiTest {
			mountDataShowing(SkinTestRig.strip)

			onNodeWithText(getString(Res.string.properties_section_bone_weights)).assertExists()
			onNodeWithText(getString(Res.string.properties_bone_weight_deformer, UPPER_NAME, 3)).assertExists()
			onNodeWithText(getString(Res.string.properties_bone_weight_deformer, SkinTestRig.lower.raw, 3)).assertExists()
			onNodeWithText(getString(Res.string.properties_bone_weight_parent, 2)).assertExists()
			// The lines are looked up by the catalog's own text, so a line that lost its name or its count would
			// still be found: each has to read differently for another name and for another count.
			assertNotEquals(getString(Res.string.properties_bone_weight_deformer, UPPER_NAME, 3), getString(Res.string.properties_bone_weight_deformer, UPPER_NAME, 4), "a deformer's line carries its count")
			assertNotEquals(getString(Res.string.properties_bone_weight_deformer, UPPER_NAME, 3), getString(Res.string.properties_bone_weight_deformer, SkinTestRig.lower.raw, 3), "and its name")
			assertNotEquals(getString(Res.string.properties_bone_weight_parent, 2), getString(Res.string.properties_bone_weight_parent, 3), "the parent's line carries its count")
		}

	@Test
	fun aDrawableWithNoSkinShowsNoSection() =
		runComposeUiTest {
			mountDataShowing(SkinTestRig.parentShare)

			onAllNodesWithText(getString(Res.string.properties_section_bone_weights)).assertCountEquals(0)
		}
}