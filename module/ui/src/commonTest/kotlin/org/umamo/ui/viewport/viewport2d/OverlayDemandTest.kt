package org.umamo.ui.viewport.viewport2d

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pins the demand register's one fact, whether any area shows its part of the overlay, as areas show it, hide it, and leave. */
class OverlayDemandTest {
	@Test
	fun anyAreaShowingIsWanted() {
		val demand = OverlayDemand()
		assertFalse(demand.wanted.value, "no area shows it at first")

		demand.set("left", true)
		assertTrue(demand.wanted.value, "one area showing it is enough")
		demand.set("right", true)
		demand.set("left", false)
		assertTrue(demand.wanted.value, "another area still shows it")
		demand.set("right", false)
		assertFalse(demand.wanted.value, "no area shows it")
	}

	@Test
	fun removingTheLastShowingAreaWithdrawsIt() {
		val demand = OverlayDemand()
		demand.set("left", true)

		demand.remove("left")

		assertFalse(demand.wanted.value)
		demand.remove("never")
		assertFalse(demand.wanted.value, "removing an area that never showed it is harmless")
	}
}