package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.ViewportOverlayState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The publisher tells the demand register whether its area shows the part it is asked about: that part's row under
 * the master, re-sent on a flip, never for a UV editor or a missing state, and withdrawn as the area leaves.
 */
@OptIn(ExperimentalTestApi::class)
class OverlayDemandPublisherTest {
	@Test
	fun theAreasRowAndMasterDriveItsDemand() =
		runComposeUiTest {
			val demand = OverlayDemand()
			val state = ViewportOverlayState(OverlaySurface.Viewport2D)
			setContent { OverlayDemandPublisher(demand, "area", state, ViewportOverlayState::effectiveWireframe) }
			waitForIdle()
			assertFalse(demand.wanted.value, "the row is off by default")

			state.showWireframe = true
			waitForIdle()
			assertTrue(demand.wanted.value, "the row on counts")

			state.showOverlays = false
			waitForIdle()
			assertFalse(demand.wanted.value, "the master off withdraws it")
		}

	@Test
	fun eachPartFollowsItsOwnRow() =
		runComposeUiTest {
			val wireframe = OverlayDemand()
			val weights = OverlayDemand()
			val state = ViewportOverlayState(OverlaySurface.Viewport2D)
			setContent {
				OverlayDemandPublisher(wireframe, "area", state, ViewportOverlayState::effectiveWireframe)
				OverlayDemandPublisher(weights, "area", state, ViewportOverlayState::effectiveWeights)
			}
			waitForIdle()

			state.showWeights = true
			waitForIdle()

			assertTrue(weights.wanted.value, "the weights' row reaches the weights' register")
			assertFalse(wireframe.wanted.value, "and leaves the wireframe's alone")
		}

	@Test
	fun aUvAreaAndAMissingStateNeverCount() =
		runComposeUiTest {
			val demand = OverlayDemand()
			val uvState = ViewportOverlayState(OverlaySurface.UvEditor).apply { showWireframe = true }
			setContent {
				OverlayDemandPublisher(demand, "uv", uvState, ViewportOverlayState::effectiveWireframe)
				OverlayDemandPublisher(demand, "bare", null, ViewportOverlayState::effectiveWireframe)
			}
			waitForIdle()

			assertFalse(demand.wanted.value)
		}

	@Test
	fun leavingTheCompositionWithdrawsIt() =
		runComposeUiTest {
			val demand = OverlayDemand()
			val state = ViewportOverlayState(OverlaySurface.Viewport2D).apply { showWireframe = true }
			var mounted by mutableStateOf(true)
			setContent {
				if (mounted) {
					OverlayDemandPublisher(demand, "area", state, ViewportOverlayState::effectiveWireframe)
				}
			}
			waitForIdle()
			assertTrue(demand.wanted.value)

			mounted = false
			waitForIdle()

			assertFalse(demand.wanted.value, "an area that left no longer counts")
		}
}