package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.flow.first
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.ViewportOverlayState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The publisher tells the demand tracker which overlays its area shows: each overlay's row under the master, sent again
 * on a flip, never for a UV editor or a missing state, and withdrawn as the area leaves.
 */
@OptIn(ExperimentalTestApi::class)
class OverlayDemandPublisherTest {
	@Test
	fun theAreasRowAndMasterDriveItsDemand() =
		runComposeUiTest {
			val demand = OverlayDemand()
			val state = ViewportOverlayState(OverlaySurface.Viewport2D)
			setContent { OverlayDemandPublisher(demand, "area", state) }
			waitForIdle()
			assertFalse(demand.wanted(OverlayToggle.Wireframe).first(), "the row is off by default")

			state[OverlayToggle.Wireframe] = true
			waitForIdle()
			assertTrue(demand.wanted(OverlayToggle.Wireframe).first(), "the row on counts")

			state.showOverlays = false
			waitForIdle()
			assertFalse(demand.wanted(OverlayToggle.Wireframe).first(), "the master off withdraws it")
		}

	@Test
	fun eachOverlayFollowsItsOwnRow() =
		runComposeUiTest {
			val demand = OverlayDemand()
			val state = ViewportOverlayState(OverlaySurface.Viewport2D)
			setContent { OverlayDemandPublisher(demand, "area", state) }
			waitForIdle()

			state[OverlayToggle.Weights] = true
			waitForIdle()

			assertTrue(demand.wanted(OverlayToggle.Weights).first(), "the weights' row asks for the weights")
			assertFalse(demand.wanted(OverlayToggle.Wireframe).first(), "and leaves the wireframe alone")
		}

	/** A UV editor's grid is on by default, and still counts for nothing: what is derived on demand is the 2D viewport's. */
	@Test
	fun aUvAreaAndAMissingStateNeverCount() =
		runComposeUiTest {
			val demand = OverlayDemand()
			val uvState = ViewportOverlayState(OverlaySurface.UvEditor)
			setContent {
				OverlayDemandPublisher(demand, "uv", uvState)
				OverlayDemandPublisher(demand, "bare", null)
			}
			waitForIdle()

			assertTrue(uvState.shows(OverlayToggle.Grid))
			assertFalse(demand.wanted(OverlayToggle.Grid).first())
		}

	@Test
	fun leavingTheCompositionWithdrawsIt() =
		runComposeUiTest {
			val demand = OverlayDemand()
			val state = ViewportOverlayState(OverlaySurface.Viewport2D)
			state[OverlayToggle.Wireframe] = true
			var mounted by mutableStateOf(true)
			setContent {
				if (mounted) {
					OverlayDemandPublisher(demand, "area", state)
				}
			}
			waitForIdle()
			assertTrue(demand.wanted(OverlayToggle.Wireframe).first())

			mounted = false
			waitForIdle()

			assertFalse(demand.wanted(OverlayToggle.Wireframe).first(), "an area that left no longer counts")
		}
}