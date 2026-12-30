package org.umamo.editor.desktop.midi

import dev.atsushieno.ktmidi.MidiAccess
import dev.atsushieno.ktmidi.MidiInput
import dev.atsushieno.ktmidi.MidiOutput
import dev.atsushieno.ktmidi.MidiPortConnectionState
import dev.atsushieno.ktmidi.MidiPortDetails
import dev.atsushieno.ktmidi.OnMidiReceivedEventListener
import org.umamo.editor.desktop.viewport.isMacOs
import javax.sound.midi.MidiDevice
import javax.sound.midi.MidiMessage
import javax.sound.midi.MidiSystem
import javax.sound.midi.Receiver
import javax.sound.midi.Sequencer
import javax.sound.midi.Synthesizer
import javax.sound.midi.Transmitter

/** What the JDK describes a port as when the system gives it no description (MidiInDeviceProvider.c). */
private const val NO_DESCRIPTION = "No details available"

/** The ALSA address the JDK ends a Linux port's name with: the card, the device, and the subdevice where it lists them. */
private val alsaAddress = Regex("""\[hw:\d+,(\d+(?:,\d+)?)]$""")

/**
 * Input-only [MidiAccess] backed by `javax.sound.midi` (WinMM, ALSA, CoreMIDI).  Replaces ktmidi's
 * `JvmMidiAccess`, which leaks transmitters and devices and assigns unstable list-index port ids.
 */
internal class JavaSoundMidiAccess : MidiAccess() {
	private val finder = InputDeviceFinder()

	init {
		if (isMacOs()) {
			followCoreMidiDevices()
		}
	}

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
	 * The input ports the JDK lists now, each with an id made of what the JDK calls it and its place among the ports
	 * called the same, so the id holds while other devices come and go.  The id keeps all of what the JDK says, the
	 * Linux card number included: a port that returns under another number is opened anew.
	 *
	 * @return List<Pair<String, MidiDevice>> Each port's id and device, in the JDK's order.
	 */
	private fun inputDevices(): List<Pair<String, MidiDevice>> {
		val inputs = finder.inputsAmong(MidiSystem.getMidiDeviceInfo().toList())

		return portIdsFor(inputs.map { device -> "${device.deviceInfo.name} ${device.deviceInfo.description}" }).zip(inputs)
	}
}

/**
 * Finds real input ports among JDK-listed devices, caching non-inputs so polling does not repeatedly
 * instantiate software synthesizers and sequencers.
 *
 * @param Function deviceOf Resolves a listed info to its device.
 */
internal class InputDeviceFinder(private val deviceOf: (MidiDevice.Info) -> MidiDevice = MidiSystem::getMidiDevice) {
	/** The listed devices known not to be input ports, by the identity of their infos, which is how the JDK compares them. */
	private val notInputs = HashSet<MidiDevice.Info>()

	/**
	 * The input ports among [listed].
	 *
	 * @param List<MidiDevice.Info> listed The devices the JDK lists now.
	 * @return List<MidiDevice> The ports a controller can be plugged into, in the listing's order.
	 */
	@Synchronized
	fun inputsAmong(listed: List<MidiDevice.Info>): List<MidiDevice> {
		notInputs.retainAll(listed.toSet())

		return listed.filterNot { info -> info in notInputs }.mapNotNull { info ->
			val device = resolve(info) ?: return@mapNotNull null

			if (isInputPort(device)) {
				device
			} else {
				notInputs += info
				null
			}
		}
	}

	/**
	 * The device behind a listed info.  A failure is not remembered: a device pulled out as it was listed says nothing
	 * of what it is.
	 *
	 * @param MidiDevice.Info info The listed device.
	 * @return MidiDevice? The device, or null when the JDK could not give it.
	 */
	private fun resolve(info: MidiDevice.Info): MidiDevice? =
		try {
			deviceOf(info)
		} catch (failure: Exception) {
			null
		}
}

/**
 * Stable display/storage name for [info].  On macOS uses CoreMIDI's display name (`description`);
 * on Linux strips the volatile ALSA card index from `[hw:card,dev,sub]`.
 *
 * @param MidiDevice.Info info    The JDK's description of the port.
 * @param Boolean         onMacOs Whether the JDK took it from CoreMIDI.
 * @return String The name.
 */
internal fun portNameOf(info: MidiDevice.Info, onMacOs: Boolean): String =
	if (onMacOs) {
		info.description.takeUnless { description -> description.isBlank() || description == NO_DESCRIPTION } ?: info.name
	} else {
		alsaAddress.replace(info.name, "[$1]")
	}

/**
 * Returns the id of each port in a listing, formatted as its name and its place among the ports of that
 * name, counted from 1 (`nanoKONTROL2#1`).  A port keeps its id while ports of other names come and go.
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
 * Whether a device is an input port a controller can be plugged into.
 *
 * @param MidiDevice device The device.
 * @return Boolean False for one with no input (an output port, the JDK's software synthesizer) and for the JDK's own
 *                 sequencer, which lists itself as an input but plays files rather than any device.
 */
internal fun isInputPort(device: MidiDevice): Boolean = device !is Sequencer && device !is Synthesizer && device.maxTransmitters != 0

/**
 * A port's details as ktmidi reads them.
 *
 * @property String id The port's id, as [portIdsFor] gives it.
 * @param MidiDevice.Info info The JDK's description of the device.
 */
private class JavaSoundPortDetails(override val id: String, info: MidiDevice.Info) : MidiPortDetails {
	override val manufacturer: String? = info.vendor
	override val name: String? = portNameOf(info, isMacOs())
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