package org.umamo.ui.input.midi

import dev.atsushieno.ktmidi.MidiAccess
import dev.atsushieno.ktmidi.MidiInput
import dev.atsushieno.ktmidi.MidiOutput
import dev.atsushieno.ktmidi.MidiPortConnectionState
import dev.atsushieno.ktmidi.MidiPortDetails
import dev.atsushieno.ktmidi.OnMidiReceivedEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** The MIDI input service over a platform with one port, which a UI test plays a controller through. */
internal class OnePortMidi : AutoCloseable {
	private val port = FakeInput()
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

	/** The service, for the composition to provide. */
	val service = MidiInputService(accessFactory = { OnePortAccess(port) }, scope = scope)

	/** The one port the fake platform lists. */
	private class FakeInput : MidiInput {
		@Volatile
		var listener: OnMidiReceivedEventListener? = null

		override val details: MidiPortDetails =
			object : MidiPortDetails {
				override val id: String = "pad"
				override val name: String = "Pad"
				override val manufacturer: String? = null
				override val version: String? = null
				override val midiTransportProtocol: Int = 1
			}

		override val connectionState: MidiPortConnectionState = MidiPortConnectionState.OPEN

		override fun setMessageReceivedListener(listener: OnMidiReceivedEventListener) {
			this.listener = listener
		}

		override fun close() {}
	}

	/**
	 * A platform with the one port.
	 *
	 * @property FakeInput port The port.
	 */
	private class OnePortAccess(private val port: FakeInput) : MidiAccess() {
		override val name: String = "fake"

		override val inputs: Iterable<MidiPortDetails>
			get() = listOf(port.details)

		override val outputs: Iterable<MidiPortDetails>
			get() = emptyList()

		override suspend fun openInput(portId: String): MidiInput = port

		override suspend fun openOutput(portId: String): MidiOutput = throw UnsupportedOperationException()
	}

	/** Turns MIDI input on and waits until the port is open. */
	fun listen() {
		service.configure(enabled = true, disabledPorts = emptySet())
		val deadline = System.currentTimeMillis() + 5_000

		while (port.listener == null && System.currentTimeMillis() < deadline) {
			Thread.sleep(10)
		}

		checkNotNull(port.listener) { "the fake port opens" }
	}

	/**
	 * Delivers bytes as the controller sending them.
	 *
	 * @param Int bytes The bytes, each 0 to 255.
	 */
	fun send(vararg bytes: Int) {
		val data = ByteArray(bytes.size) { byteIndex -> bytes[byteIndex].toByte() }
		port.listener?.onEventReceived(data, 0, data.size, 0)
	}

	override fun close() {
		service.close()
		scope.cancel()
	}
}