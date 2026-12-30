package org.umamo.ui.kit.chip

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.UmamoTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests that [DropdownChip] retains its width when its parent constrains it below its natural size.
 */
class DropdownChipSizingTest {
	/** A chip in a roomy parent and one in a 24.dp parent measure the same. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun aHeaderChipKeepsItsWidthInAStarvedParent() {
		assertEquals(chipWidth(parentWidth = 400.dp), chipWidth(parentWidth = 24.dp))
	}

	/** A chip keeps its width even inside a zero-width parent. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun aHeaderChipKeepsItsWidthWithNoRoomAtAll() {
		assertEquals(chipWidth(parentWidth = 400.dp), chipWidth(parentWidth = 0.dp))
	}

	/**
	 * Composes a labelled [DropdownChip] inside a fixed-width parent and measures its painted face
	 * from the unmerged semantics node rather than the constrained outer anchor box.
	 *
	 * @param Dp parentWidth The width of the box the chip is placed in.
	 * @return Dp The chip face's measured width.
	 */
	@OptIn(ExperimentalTestApi::class)
	private fun chipWidth(parentWidth: Dp): Dp {
		var measured = 0.dp
		runComposeUiTest {
			setContent {
				UmamoTheme {
					Box(modifier = Modifier.width(parentWidth)) {
						DropdownChip(
							expanded = false,
							onExpandRequest = {},
							contentDescription = CHIP_LABEL,
							icon = LocalUmamoIcons.pivotMedian,
							label = "Median Point",
						) {}
					}
				}
			}
			waitForIdle()
			measured = onNodeWithContentDescription(CHIP_LABEL, useUnmergedTree = true).getUnclippedBoundsInRoot().width
		}

		return measured
	}

	private companion object {
		/** The chip's accessible name, which is also how the test addresses its painted face. */
		const val CHIP_LABEL = "Pivot"
	}
}