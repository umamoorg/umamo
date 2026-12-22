package org.umamo.editor.desktop.midi

import dev.atsushieno.ktmidi.MidiAccess
import dev.atsushieno.ktmidi.MidiInput
import dev.atsushieno.ktmidi.MidiOutput
import dev.atsushieno.ktmidi.MidiPortConnectionState
import dev.atsushieno.ktmidi.MidiPortDetails
import dev.atsushieno.ktmidi.OnMidiReceivedEventListener
import javax.sound.midi.MidiDevice
import javax.sound.midi.MidiMessage
import javax.sound.midi.MidiSystem
import javax.sound.midi.Receiver
import javax.sound.midi.Sequencer
import javax.sound.midi.Synthesizer
import javax.sound.midi.Transmitter

/**
 * The JDK's MIDI input devices as ktmidi's [MidiAccess]: WinMM on Windows, ALSA on Linux, CoreMIDI on macOS, all
 * through javax.sound.midi in java.desktop, which the packaged runtime already carries.
 *
 * ktmidi's own JvmMidiAccess is not used: it opens a transmitter on every device each time the ports are listed and
 * never closes them, numbers a port by its place in the list, which moves when a device is plugged in, and on close
 * releases the transmitter but keeps the device open, so the port stays held from every other application.
 *
 * Input only: the editor sends nothing to a device.
 */
internal class JavaSoundMidiAccess : MidiAccess() {
	/**
	 * Each device the JDK has listed, by the identity of its info, which the JDK keeps while the device stays
	 * plugged in.  A device that is not an input port maps to null, so listing again makes no new instance of the
	 * JDK's own software synthesizer every poll.
	 */
	private val devices = HashMap<MidiDevice.Info, MidiDevice?>()

	override val name: String
		get() = "javax.sound.midi"

	override val inputs: Iterable<MidiPortDetails>
		get() = inputDevices().map { (portId, device) -> JavaSoundPortDetails(portId, device.deviceInfo) }

	override val outputs: Iterable<MidiPortDetails>
		get() = emptyList()

	override suspend fun openInput(portId: String): MidiInput {
		val device = inputDevices().firstOrNull { (listedId, _) -> listedId == portId }?.second ?: throw IllegalArgumentException("No MIDI input port $portId")
		// Throws MidiUnavailableException while another application holds the port.
		device.open()

		val transmitter =
			try {
				device.transmitter
			} catch (failure: Exception) {
				device.close()

				throw failure
			}

		return JavaSoundMidiInput(JavaSoundPortDetails(portId, device.deviceInfo), device, transmitter)
	}

	override suspend fun openOutput(portId: String): MidiOutput = throw UnsupportedOperationException("The editor sends no MIDI")

	/**
	 * The input ports the JDK lists now, each with an id made of its name and its place among the ports of that name,
	 * so the id holds while other devices come and go.
	 *
	 * @return List<Pair<String, MidiDevice>> Each port's id and device, in the JDK's order.
	 */
	@Synchronized
	private fun inputDevices(): List<Pair<String, MidiDevice>> {
		val listed = MidiSystem.getMidiDeviceInfo().toList()
		devices.keys.retainAll(listed.toSet())

		val inputs = listed.mapNotNull { info -> devices.getOrPut(info) { inputDeviceOf(info) } }

		return portIdsFor(inputs.map { device -> device.deviceInfo.name }).zip(inputs)
	}
}

/**
 * The id of each port in a listing: its name and its place among the ports of that name, counted from 1
 * (`nanoKONTROL2#1`).  A port keeps its id while ports of other names come and go.
 *
 * @param List<String> names The ports' names, in the listing's order.
 * @return List<String> Their ids, in the same order.
 */
internal fun portIdsFor(names: List<String>): List<String> {
	val occurrences = HashMap<String, Int>()

	return names.map { name ->
		val occurrence = (occurrences[name] ?: 0) + 1
		occurrences[name] = occurrence

		"$name#$occurrence"
	}
}

/**
 * The device behind a listed info when it is an input port a controller can be plugged into.
 *
 * @param MidiDevice.Info info The listed device.
 * @return MidiDevice? The device, or null for one with no input (an output port, the JDK's software synthesizer)
 *   or the JDK's own sequencer, which lists itself as an input but plays files rather than any device.
 */
internal fun inputDeviceOf(info: MidiDevice.Info): MidiDevice? {
	val device =
		try {
			MidiSystem.getMidiDevice(info)
		} catch (failure: Exception) {
			return null
		}

	return device.takeUnless { listed -> listed is Sequencer || listed is Synthesizer || listed.maxTransmitters == 0 }
}

/**
 * A port's details as ktmidi reads them.
 *
 * @property String id The port's id: its name and its place among the ports of that name.
 * @param MidiDevice.Info info The JDK's description of the device.
 */
private class JavaSoundPortDetails(override val id: String, info: MidiDevice.Info) : MidiPortDetails {
	override val manufacturer: String? = info.vendor
	override val name: String? = info.name
	override val version: String? = info.version
	override val midiTransportProtocol: Int = 1
}

/**
 * One open input port: the device, held open, and the transmitter its messages arrive through.
 *
 * @property MidiPortDetails details The port.
 * @param MidiDevice  device      The opened device.
 * @param Transmitter transmitter The transmitter the device delivers through.
 */
private class JavaSoundMidiInput(
	override val details: MidiPortDetails,
	private val device: MidiDevice,
	private val transmitter: Transmitter,
) : MidiInput {
	@Volatile
	private var listener: OnMidiReceivedEventListener? = null

	@Volatile
	private var state = MidiPortConnectionState.OPEN

	init {
		transmitter.receiver =
			object : Receiver {
				override fun send(message: MidiMessage?, timeStamp: Long) {
					val delivered = message ?: return
					// The JDK stamps in microseconds, or -1 where the device keeps no time; ktmidi takes nanoseconds.
					val nanoseconds = if (timeStamp < 0) 0L else timeStamp * 1000

					listener?.onEventReceived(delivered.message, 0, delivered.length, nanoseconds)
				}

				override fun close() {}
			}
	}

	override val connectionState: MidiPortConnectionState
		get() = state

	override fun setMessageReceivedListener(listener: OnMidiReceivedEventListener) {
		this.listener = listener
	}

	/** Closes the transmitter and the device, which is what hands the port back to the other applications. */
	override fun close() {
		state = MidiPortConnectionState.CLOSED
		transmitter.close()
		device.close()
	}
}