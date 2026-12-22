package org.umamo.ui.input.midi

import dev.atsushieno.ktmidi.MidiAccess
import dev.atsushieno.ktmidi.MidiInput
import dev.atsushieno.ktmidi.MidiOutput
import dev.atsushieno.ktmidi.MidiPortConnectionState
import dev.atsushieno.ktmidi.MidiPortDetails
import dev.atsushieno.ktmidi.OnMidiReceivedEventListener
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Which ports the MIDI input opens and closes as the preferences and the plugged-in devices change. */
@OptIn(ExperimentalCoroutinesApi::class)
class MidiInputServiceTest {
	/**
	 * A port as the fake platform lists it.
	 *
	 * @property String id   The port's id.
	 * @property String name The port's name.
	 */
	private class FakePortDetails(override val id: String, override val name: String) : MidiPortDetails {
		override val manufacturer: String? = null
		override val version: String? = null
		override val midiTransportProtocol: Int = 1
	}

	/**
	 * An opened port that records whether it was closed, and delivers bytes as a device would.
	 *
	 * @property MidiPortDetails details The port.
	 */
	private class FakeInput(override val details: MidiPortDetails) : MidiInput {
		var listener: OnMidiReceivedEventListener? = null
		var closed = false

		override val connectionState: MidiPortConnectionState
			get() = if (closed) MidiPortConnectionState.CLOSED else MidiPortConnectionState.OPEN

		override fun setMessageReceivedListener(listener: OnMidiReceivedEventListener) {
			this.listener = listener
		}

		override fun close() {
			closed = true
		}

		/**
		 * Delivers bytes as the device sending them.
		 *
		 * @param Int bytes The bytes, each 0 to 255.
		 */
		fun send(vararg bytes: Int) {
			val data = ByteArray(bytes.size) { byteIndex -> bytes[byteIndex].toByte() }
			listener?.onEventReceived(data, 0, data.size, 0)
		}
	}

	/** A platform whose ports the test plugs in, pulls out, and hands to another application. */
	private class FakeAccess : MidiAccess() {
		val plugged = mutableListOf<FakePortDetails>()
		val heldElsewhere = mutableSetOf<String>()
		val opened = mutableListOf<FakeInput>()

		override val name: String = "fake"

		override val inputs: Iterable<MidiPortDetails>
			get() = plugged.toList()

		override val outputs: Iterable<MidiPortDetails>
			get() = emptyList()

		override suspend fun openInput(portId: String): MidiInput {
			check(portId !in heldElsewhere) { "busy" }

			val port = plugged.first { listed -> listed.id == portId }

			return FakeInput(port).also { input -> opened.add(input) }
		}

		override suspend fun openOutput(portId: String): MidiOutput = throw UnsupportedOperationException()

		/**
		 * The ports open now.
		 *
		 * @return List<String> Their names.
		 */
		fun openNames(): List<String> = opened.filterNot { input -> input.closed }.mapNotNull { input -> input.details.name }
	}

	private val access = FakeAccess().apply { plugged.addAll(listOf(FakePortDetails("a", "Pad"), FakePortDetails("b", "Keys"))) }
	private var accessesMade = 0

	/** The wall clock, which the test moves on where the computer sleeps: the virtual clock then stands still. */
	private var wallTime = Instant.fromEpochSeconds(1_000_000)

	/**
	 * Starts a service over [access] whose polling runs on the running test's virtual clock.
	 *
	 * @return MidiInputService The service.
	 */
	private fun TestScope.startService(): MidiInputService =
		MidiInputService(
			accessFactory = {
				accessesMade++
				access
			},
			scope = backgroundScope,
			pollContext = StandardTestDispatcher(testScheduler),
			clock =
				object : Clock {
					override fun now(): Instant = wallTime
				},
		)

	/**
	 * How each port stands, by name.
	 *
	 * @param MidiInputService service The service.
	 * @return Map<String, MidiPortState> The states.
	 */
	private fun statesOf(service: MidiInputService): Map<String, MidiPortState> = service.ports.value.associate { port -> port.name to port.state }

	@Test
	fun offItTouchesNoDeviceAtAll() =
		runTest {
			val service = startService()
			service.configure(enabled = false, disabledPorts = emptySet())
			runCurrent()
			advanceTimeBy(MIDI_PORT_POLL_INTERVAL * 3)

			assertEquals(0, accessesMade, "the platform's MIDI is never started")
			assertEquals(emptyList(), access.opened)
		}

	@Test
	fun enabledItOpensEveryPortButTheUnticked() =
		runTest {
			val service = startService()
			service.configure(enabled = true, disabledPorts = setOf("Keys"))
			runCurrent()

			assertEquals(listOf("Pad"), access.openNames())
			assertEquals(mapOf("Pad" to MidiPortState.Listening, "Keys" to MidiPortState.Idle), statesOf(service))
		}

	@Test
	fun untickingAnOpenPortClosesIt() =
		runTest {
			val service = startService()
			service.configure(enabled = true, disabledPorts = emptySet())
			runCurrent()
			service.configure(enabled = true, disabledPorts = setOf("Pad"))
			runCurrent()

			assertEquals(listOf("Keys"), access.openNames())
		}

	@Test
	fun turningInputOffClosesEveryPort() =
		runTest {
			val service = startService()
			service.configure(enabled = true, disabledPorts = emptySet())
			runCurrent()
			service.configure(enabled = false, disabledPorts = emptySet())
			runCurrent()

			assertEquals(emptyList(), access.openNames())
			assertTrue(statesOf(service).values.all { state -> state == MidiPortState.Idle })
		}

	@Test
	fun aPortAnotherApplicationHoldsIsBusyUntilItIsLetGo() =
		runTest {
			access.heldElsewhere.add("a")
			val service = startService()
			service.configure(enabled = true, disabledPorts = emptySet())
			runCurrent()

			assertEquals(MidiPortState.Busy, statesOf(service)["Pad"])

			access.heldElsewhere.clear()
			advanceTimeBy(MIDI_PORT_POLL_INTERVAL)
			runCurrent()

			assertEquals(MidiPortState.Listening, statesOf(service)["Pad"])
		}

	@Test
	fun aDevicePluggedInIsOpenedAndOnePulledOutIsClosed() =
		runTest {
			val service = startService()
			service.configure(enabled = true, disabledPorts = emptySet())
			runCurrent()
			access.plugged.removeAll { port -> port.id == "b" }
			access.plugged.add(FakePortDetails("c", "Faders"))
			advanceTimeBy(MIDI_PORT_POLL_INTERVAL)
			runCurrent()

			assertEquals(listOf("Pad", "Faders"), access.openNames())
			assertEquals(listOf("Pad", "Faders"), service.ports.value.map { port -> port.name })
		}

	/**
	 * Two controllers of one name are told apart by their place in the listing alone.  With the first pulled out the
	 * second is listed in its place, under the id whose open port is the dead one, so that id has to be opened anew.
	 */
	@Test
	fun pullingOutOneOfTwoOfANameOpensTheOtherAnew() =
		runTest {
			access.plugged.add(FakePortDetails("a2", "Pad"))
			val service = startService()
			service.configure(enabled = true, disabledPorts = emptySet())
			runCurrent()
			val openedFirst = access.opened.toList()
			access.plugged.removeAll { port -> port.id == "a2" }
			advanceTimeBy(MIDI_PORT_POLL_INTERVAL)
			runCurrent()

			assertEquals(listOf("a", "a2"), openedFirst.filter { input -> input.closed }.map { input -> input.details.id }, "both of the name are closed")
			assertEquals(listOf("Keys", "Pad"), access.openNames(), "the one listed is opened again, and the other name was left alone")
			assertEquals(MidiPortState.Listening, statesOf(service)["Pad"])
		}

	/** A sleeping computer cuts its USB ports off and lists them again on waking, with every handle opened before it dead. */
	@Test
	fun everyPortIsOpenedAnewAfterTheComputerSlept() =
		runTest {
			val service = startService()
			service.configure(enabled = true, disabledPorts = emptySet())
			runCurrent()
			val openedFirst = access.opened.toList()
			wallTime += 1.hours
			advanceTimeBy(MIDI_PORT_POLL_INTERVAL)
			runCurrent()

			assertTrue(openedFirst.all { input -> input.closed })
			assertEquals(listOf("Pad", "Keys"), access.openNames())

			wallTime += MIDI_PORT_POLL_INTERVAL
			advanceTimeBy(MIDI_PORT_POLL_INTERVAL)
			runCurrent()

			assertEquals(4, access.opened.size, "and an ordinary poll opens nothing twice")
		}

	@Test
	fun theListShowsThePortsWhileInputIsOffAndOpensNone() =
		runTest {
			val service = startService()
			service.configure(enabled = false, disabledPorts = emptySet())
			service.setListing(true)
			runCurrent()

			assertEquals(mapOf("Pad" to MidiPortState.Idle, "Keys" to MidiPortState.Idle), statesOf(service))
			assertEquals(emptyList(), access.opened)
		}

	@Test
	fun closingHandsEveryPortBack() =
		runTest {
			val service = startService()
			service.configure(enabled = true, disabledPorts = emptySet())
			runCurrent()
			service.close()

			assertEquals(emptyList(), access.openNames())
		}

	@Test
	fun whatAPortSendsReachesTheEventsAndTheMonitor() =
		runTest {
			val service = startService()
			service.configure(enabled = true, disabledPorts = setOf("Keys"))
			runCurrent()
			val received = backgroundScope.launch { service.events.first() }
			runCurrent()
			access.opened.single().send(0xB0, 21, 87)
			runCurrent()

			assertTrue(received.isCompleted, "a collector receives the event")
			assertEquals(MidiControl.ControlChange(channel = 0, number = 21), service.lastEvent.value?.control)
			assertEquals(87, service.lastEvent.value?.value)
		}
}