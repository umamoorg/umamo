package org.umamo.ui.viewport.viewport2d

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.umamo.ui.viewport.OverlayToggle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Tests that [OverlayDemand.wanted] tracks whether any area currently shows an overlay. */
@OptIn(ExperimentalCoroutinesApi::class)
class OverlayDemandTest {
	@Test
	fun anyAreaShowingIsWanted() =
		runTest {
			val demand = OverlayDemand()
			assertFalse(demand.wantsWireframe(), "no area shows it at first")

			demand.set("left", setOf(OverlayToggle.Wireframe))
			assertTrue(demand.wantsWireframe(), "one area showing it is enough")
			demand.set("right", setOf(OverlayToggle.Wireframe))
			demand.set("left", emptySet())
			assertTrue(demand.wantsWireframe(), "another area still shows it")
			demand.set("right", emptySet())
			assertFalse(demand.wantsWireframe(), "no area shows it")
		}

	@Test
	fun removingTheLastShowingAreaWithdrawsIt() =
		runTest {
			val demand = OverlayDemand()
			demand.set("left", setOf(OverlayToggle.Wireframe))

			demand.remove("left")

			assertFalse(demand.wantsWireframe())
			demand.remove("never")
			assertFalse(demand.wantsWireframe(), "removing an area that never showed it is harmless")
		}

	/** Each overlay is wanted on its own, and one overlay's change is no news to what follows another. */
	@Test
	fun eachOverlayIsWantedOnItsOwn() =
		runTest {
			val demand = OverlayDemand()
			val wireframeNews = mutableListOf<Boolean>()
			backgroundScope.launch { demand.wanted(OverlayToggle.Wireframe).collect { wanted -> wireframeNews.add(wanted) } }
			runCurrent()

			demand.set("left", setOf(OverlayToggle.Weights, OverlayToggle.Grid))
			runCurrent()
			assertTrue(demand.wanted(OverlayToggle.Weights).first())
			assertEquals(listOf(false), wireframeNews, "the wireframe is not shown, and nothing was sent again")

			demand.set("left", setOf(OverlayToggle.Weights, OverlayToggle.Wireframe))
			runCurrent()
			assertEquals(listOf(false, true), wireframeNews)
		}

	/**
	 * Whether the demand has an area showing the wireframe right now.
	 *
	 * @return Boolean True when one does.
	 */
	private suspend fun OverlayDemand.wantsWireframe(): Boolean = wanted(OverlayToggle.Wireframe).first()
}