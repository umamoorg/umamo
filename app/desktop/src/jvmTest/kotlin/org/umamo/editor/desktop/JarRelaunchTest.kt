package org.umamo.editor.desktop

import org.umamo.ui.app.JAR_HEAP_OPTION
import org.umamo.ui.app.LOW_HEAP_NOTICE_BELOW_BYTES
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests jar heap relaunch decisions and command construction: only a plain, small-heap jar launch
 * relaunches, preserving user options and avoiding double relaunches or debugger interference.
 */
class JarRelaunchTest {
	private val twoGibibytes = 2L * 1024 * 1024 * 1024

	/**
	 * Builds [JarLaunchFacts] for a small-heap jar launch with optional overrides.
	 *
	 * @param List    inputArguments JVM options.
	 * @param Long    maxHeapBytes   Heap limit in bytes.
	 * @param String? javaCommand    Running Java executable, or null.
	 * @param String? relaunchedFrom Relaunch marker property, or null.
	 * @return JarLaunchFacts The launch facts.
	 */
	private fun smallJarLaunch(
		inputArguments: List<String> = listOf("-Dfile.encoding=UTF-8"),
		maxHeapBytes: Long = twoGibibytes,
		javaCommand: String? = "/usr/lib/jvm/java-21/bin/java",
		relaunchedFrom: String? = null,
	): JarLaunchFacts = JarLaunchFacts("/home/rigger/umamo-linux-x64-0.4.0.jar", javaCommand, inputArguments, maxHeapBytes, relaunchedFrom)

	/**
	 * Extracts the [RunInProcessReason] from [decision], failing if it is a relaunch.
	 *
	 * @param JarRelaunchDecision decision The decision.
	 * @return RunInProcessReason The reason.
	 */
	private fun reasonOf(decision: JarRelaunchDecision): RunInProcessReason = assertIs<JarRelaunchDecision.RunInProcess>(decision).reason

	@Test
	fun aSmallJarLaunchRelaunchesAsTheSameLaunchWithTheOption() {
		val decision = decideJarRelaunch(smallJarLaunch(), listOf("/home/rigger/rig.uma"))

		assertEquals(
			listOf(
				"/usr/lib/jvm/java-21/bin/java",
				"-Dfile.encoding=UTF-8",
				JAR_HEAP_OPTION,
				"-D$RELAUNCHED_PROPERTY=$twoGibibytes",
				"-jar",
				"/home/rigger/umamo-linux-x64-0.4.0.jar",
				"/home/rigger/rig.uma",
			),
			assertIs<JarRelaunchDecision.Relaunch>(decision).command,
		)
	}

	@Test
	fun aLimitTheRiggerChoseIsKept() {
		for (option in listOf("-Xmx1g", "-XX:MaxHeapSize=1073741824", "-XX:MaxRAMPercentage=25", "-XX:MaxRAMFraction=4")) {
			assertEquals(RunInProcessReason.ExplicitHeapLimit, reasonOf(decideJarRelaunch(smallJarLaunch(inputArguments = listOf(option)), emptyList())), option)
		}
	}

	@Test
	fun aMachineSizeAloneIsNotAHeapLimit() {
		// -XX:MaxRAM sets physical RAM size, not heap limit, so it still relaunches and forwards the flag.
		val decision = decideJarRelaunch(smallJarLaunch(inputArguments = listOf("-XX:MaxRAM=4g")), emptyList())

		assertEquals("-XX:MaxRAM=4g", assertIs<JarRelaunchDecision.Relaunch>(decision).command[1])
	}

	@Test
	fun aDebuggedLaunchRunsInProcess() {
		for (agent in listOf("-agentlib:jdwp=transport=dt_socket,server=y,address=5005", "-Xrunjdwp:transport=dt_socket")) {
			assertEquals(RunInProcessReason.DebuggerAttached, reasonOf(decideJarRelaunch(smallJarLaunch(inputArguments = listOf(agent)), emptyList())), agent)
		}
	}

	@Test
	fun aRelaunchedChildNeverRelaunchesAgain() {
		assertEquals(RunInProcessReason.AlreadyRelaunched, reasonOf(decideJarRelaunch(smallJarLaunch(relaunchedFrom = "$twoGibibytes"), emptyList())))
	}

	@Test
	fun theThresholdIsTheLowMemoryAlertsThreshold() {
		assertEquals(RunInProcessReason.HeapLargeEnough, reasonOf(decideJarRelaunch(smallJarLaunch(maxHeapBytes = LOW_HEAP_NOTICE_BELOW_BYTES), emptyList())))
		assertIs<JarRelaunchDecision.Relaunch>(decideJarRelaunch(smallJarLaunch(maxHeapBytes = LOW_HEAP_NOTICE_BELOW_BYTES - 1), emptyList()))
	}

	@Test
	fun withoutTheRunningJavaThereIsNothingToStart() {
		assertEquals(RunInProcessReason.NoJavaCommand, reasonOf(decideJarRelaunch(smallJarLaunch(javaCommand = null), emptyList())))
	}

	@Test
	fun programArgumentsStayWholeElements() {
		// ProcessBuilder passes each element verbatim, without shell splitting or quoting.
		val arguments = listOf("/home/rigger/My Rigs/リグ.uma", "--flag with spaces")

		val command = assertIs<JarRelaunchDecision.Relaunch>(decideJarRelaunch(smallJarLaunch(), arguments)).command

		assertEquals(arguments, command.takeLast(2))
	}

	@Test
	fun theJarPathIsMadeAbsolute() {
		assertEquals(File("umamo-linux-x64-0.4.0.jar").absolutePath, launchedJarPath("umamo-linux-x64-0.4.0.jar", ":"))
		assertEquals("/home/rigger/umamo-linux-x64-0.4.0.jar", launchedJarPath("/home/rigger/umamo-linux-x64-0.4.0.jar", ":"))
		assertNull(launchedJarPath("/opt/umamo/lib/app/ui-jvm.jar:/opt/umamo/lib/app/format-jvm.jar", ":"))
	}

	@Test
	fun theOptionGovernsOnlyWhenItIsTheLimitThatApplies() {
		assertTrue(jarHeapOptionGoverns(listOf(JAR_HEAP_OPTION)))
		assertTrue(jarHeapOptionGoverns(listOf("-XX:MaxRAMPercentage=25", JAR_HEAP_OPTION)), "the last percentage is the one the JVM keeps")
		assertFalse(jarHeapOptionGoverns(listOf("-XX:MaxRAMPercentage=25")))
		assertFalse(jarHeapOptionGoverns(listOf(JAR_HEAP_OPTION, "-XX:MaxRAMPercentage=75")))
		// An absolute limit outranks any percentage, wherever it stands.
		assertFalse(jarHeapOptionGoverns(listOf(JAR_HEAP_OPTION, "-Xmx1g")))
		assertFalse(jarHeapOptionGoverns(listOf("-XX:MaxHeapSize=1073741824", JAR_HEAP_OPTION)))
		assertFalse(jarHeapOptionGoverns(listOf(JAR_HEAP_OPTION, "-XX:MaxRAMFraction=4")))
		assertFalse(jarHeapOptionGoverns(emptyList()))
	}

	@Test
	fun aJarStartedWithTheOptionIsNotToldToUseIt() {
		// On machines under ~6 GB the option still yields a heap below the alert threshold; suppress the redundant hint.
		val startedWithTheOption = smallJarLaunch(inputArguments = listOf(JAR_HEAP_OPTION))
		assertEquals(RunInProcessReason.ExplicitHeapLimit, reasonOf(decideJarRelaunch(startedWithTheOption, emptyList())))

		assertTrue(detectHostHeap(startedWithTheOption).heapOptionApplied)
		assertTrue(detectHostHeap(smallJarLaunch(inputArguments = listOf(JAR_HEAP_OPTION, "-D$RELAUNCHED_PROPERTY=$twoGibibytes"), relaunchedFrom = "$twoGibibytes")).heapOptionApplied)
		assertFalse(detectHostHeap(smallJarLaunch()).heapOptionApplied)
		assertFalse(detectHostHeap(smallJarLaunch(inputArguments = listOf("-Xmx1g"))).heapOptionApplied)
		assertFalse(detectHostHeap(null).heapOptionApplied, "the installed launcher and a development run gather no jar facts")
	}

	@Test
	fun theChildSaysHowItCameToBe() {
		assertEquals("relaunched from the jar with $JAR_HEAP_OPTION; the first launch's heap could grow to 2048 MiB", relaunchLogLine("$twoGibibytes"))
		assertNull(relaunchLogLine(null))
	}
}