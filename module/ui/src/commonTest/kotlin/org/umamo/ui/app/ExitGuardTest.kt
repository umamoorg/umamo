package org.umamo.ui.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Verifies that the host-side quit guard consults an installed guard and falls back to an immediate exit when none is installed. */
class ExitGuardTest {
	@Test
	fun withNoGuardInstalledTheExitRunsAtOnce() {
		val guard = ExitGuard()
		var exitCount = 0

		guard.request { exitCount++ }

		assertEquals(1, exitCount)
	}

	@Test
	fun anInstalledGuardReceivesTheExitAndDecidesWhenItRuns() {
		val guard = ExitGuard()
		var exitCount = 0
		var held: (() -> Unit)? = null
		guard.install { exit -> held = exit }

		guard.request { exitCount++ }

		assertEquals(0, exitCount, "the guard holds the exit while it asks")
		assertNotNull(held, "and keeps it to run later")
		held.invoke()
		assertEquals(1, exitCount)
	}

	@Test
	fun uninstallingRestoresTheDirectExit() {
		val guard = ExitGuard()
		var guardedCount = 0
		var exitCount = 0
		val cleanup = guard.install { guardedCount++ }

		cleanup()
		guard.request { exitCount++ }

		assertEquals(0, guardedCount)
		assertEquals(1, exitCount)
	}

	@Test
	fun aStaleCleanupLeavesAReplacementGuardInPlace() {
		// The shell re-installs before a disposed composition's cleanup runs.
		val guard = ExitGuard()
		var replacementCount = 0
		var exitCount = 0
		val staleCleanup = guard.install { }
		guard.install { replacementCount++ }

		staleCleanup()
		guard.request { exitCount++ }

		assertEquals(1, replacementCount)
		assertEquals(0, exitCount)
	}

	@Test
	fun theHostSeesTheWorkAnExitWaitsFor() {
		// Android handles back directly for a clean document, and routes through the guard while work runs.
		val guard = ExitGuard()
		var exportRunning = false
		assertFalse(guard.workRunning, "with no guard installed there is nothing to wait for")

		val cleanup = guard.install(workRunning = { exportRunning }) {}
		assertFalse(guard.workRunning)
		exportRunning = true
		assertTrue(guard.workRunning, "the host reads the probe as it is now")

		cleanup()
		assertFalse(guard.workRunning, "an uninstalled guard reports nothing")
	}
}