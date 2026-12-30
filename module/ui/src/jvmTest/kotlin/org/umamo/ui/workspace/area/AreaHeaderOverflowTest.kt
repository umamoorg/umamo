package org.umamo.ui.workspace.area

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.workspace.SpaceKind
import kotlin.test.Test

/**
 * Verifies that every space's real header strip composes and lays out through [OverflowRow] at both
 * the minimum area width and a comfortable width, catching CompositionLocal, key, and intrinsic-size
 * errors that synthetic kit tests cannot exercise.
 */
class AreaHeaderOverflowTest {
	/** Every space's header composes at a width no area can be dragged below. */
	@Test
	fun everySpaceHeaderComposesAtTheMinimumAreaWidth() {
		for (kind in SpaceKind.entries) {
			composeHeader(kind = kind, headerWidth = MIN_AREA_WIDTH)
		}
	}

	/** Every space's header composes with room to spare, where nothing should collapse. */
	@Test
	fun everySpaceHeaderComposesAtAComfortableWidth() {
		for (kind in SpaceKind.entries) {
			composeHeader(kind = kind, headerWidth = 900.dp)
		}
	}

	/**
	 * Verifies that the 2D viewport header collapses into an openable overflow panel, composing the
	 * collapsed builders inside the popup.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun theViewportHeaderCollapsesIntoAnOpenablePanel() {
		runComposeUiTest {
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = MIN_AREA_WIDTH)
			onNodeWithContentDescription(MORE_LABEL, useUnmergedTree = true).assertExists()
			onNodeWithContentDescription(MORE_LABEL, useUnmergedTree = true).performClick()
			waitForIdle()
			// The mode chip is pinned, so it is the one control that must still be on the strip itself.
			onNodeWithContentDescription(OBJECT_MODE_LABEL, useUnmergedTree = true).assertExists()
		}
	}

	/**
	 * Verifies that the Outliner header keeps both its search box and filter chip visible at 260.dp
	 * without prematurely collapsing the filter chip into the overflow menu.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun theOutlinerKeepsItsSearchAndFilterOnATightStrip() {
		runComposeUiTest {
			setAreaHeader(kind = SpaceKind.Outliner, headerWidth = 260.dp, puppet = mutableStateOf(emptyHeaderPuppet()))
			onNodeWithContentDescription(FILTERS_LABEL, useUnmergedTree = true).assertExists()
			onNodeWithContentDescription(MORE_LABEL, useUnmergedTree = true).assertDoesNotExist()
		}
	}

	/**
	 * The UV editor's layer picker is offered from the moment the document holds artwork: it reads the
	 * model itself, not whether one is open, so it has to be handed each model an edit publishes.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun theUvHeadersLayerPickerAppearsWithTheFirstArtwork() {
		runComposeUiTest {
			val puppet = mutableStateOf<PuppetModel?>(emptyHeaderPuppet())
			setAreaHeader(kind = SpaceKind.UvEditor, headerWidth = 900.dp, puppet = puppet)
			onNodeWithContentDescription(LAYER_PICKER_LABEL, useUnmergedTree = true).assertDoesNotExist()

			puppet.value = emptyHeaderPuppet().copy(atlas = PuppetAtlas(tiles = listOf(AtlasTile(AtlasTileId("tile-0"), "Art", 4, 4))))
			waitForIdle()

			onNodeWithContentDescription(LAYER_PICKER_LABEL, useUnmergedTree = true).assertExists()
		}
	}

	/**
	 * Composes one space's real header inside a fixed-width box and settles it.
	 *
	 * @param SpaceKind kind        The space whose header strip to mount.
	 * @param Dp        headerWidth The width the header is given.
	 */
	@OptIn(ExperimentalTestApi::class)
	private fun composeHeader(kind: SpaceKind, headerWidth: Dp) {
		runComposeUiTest {
			setAreaHeader(kind = kind, headerWidth = headerWidth)
		}
	}

	private companion object {
		/** The narrowest an area tree lets a leaf become, so the tightest strip the shell can actually produce. */
		val MIN_AREA_WIDTH = 48.dp

		/** The overflow chip's English name; it doubles as its accessible label. */
		const val MORE_LABEL = "More"

		/** The pinned mode chip's English name, taken from its current mode with no document open. */
		const val OBJECT_MODE_LABEL = "Object Mode"

		/** The filter chip's English name; it doubles as its accessible label. */
		const val FILTERS_LABEL = "Filters"

		/** The UV editor's layer picker's English name; it doubles as its accessible label. */
		const val LAYER_PICKER_LABEL = "Find by Artwork"
	}
}