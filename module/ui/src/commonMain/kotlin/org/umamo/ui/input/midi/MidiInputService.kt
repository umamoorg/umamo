package org.umamo.ui.input.midi

import dev.atsushieno.ktmidi.MidiAccess
import dev.atsushieno.ktmidi.MidiInput
import dev.atsushieno.ktmidi.MidiPortDetails
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** How often input ports are re-listed to detect connects and disconnects. */
internal val MIDI_PORT_POLL_INTERVAL = 2.seconds

/** Elapsed wall-clock gap between polls treated as a system sleep. */
internal val MIDI_SLEEP_GAP = 10.seconds

/** Pending event buffer capacity; oldest events are dropped under backpressure. */
private const val EVENT_BUFFER = 256

/** How an input port stands with the editor. */
enum class MidiPortState {
	/** Open, and its messages reach the editor. */
	Listening,

	/** Another application holds it (exclusive on Windows).  Retried on the next poll. */
	Busy,

	/** Not open: MIDI input is disabled, or the port is unticked. */
	Idle,
}

/**
 * One input port as the MIDI preferences list it.
 *
 * @property String        name  The port's platform name, used as the persistence key when unticked.
 * @property MidiPortState state How it stands.
 */
data class MidiPortStatus(val name: String, val state: MidiPortState)

/**
 * What the service is asked to do.
 *
 * @property Boolean     enabled       Whether MIDI input is on.
 * @property Set<String> disabledPorts The names of the ports the rigger unticked.
 * @property Boolean     listing       Whether the port list is visible (keeps polling active while input is off).
 */
private data class MidiInputConfig(val enabled: Boolean, val disabledPorts: Set<String>, val listing: Boolean)

/**
 * Manages MIDI input ports according to user preferences.
 *
 * Polls ports on [pollContext] every [MIDI_PORT_POLL_INTERVAL] while enabled or listing, reopens ports after
 * system sleep or when same-named port counts change (to recover from silent disconnects), and publishes decoded
 * messages from the platform's MIDI thread to [events] and [lastEvent].
 *
 * @param Function         accessFactory Creates the platform's MIDI access on first poll.
 * @param CoroutineScope   scope         The caller's scope hosting the poll loop.
 * @param CoroutineContext pollContext   Dispatcher/context for blocking port listing and opening.
 * @param Clock            clock         Wall clock (advances during sleep, unlike a monotonic clock).
 */
internal class MidiInputService(
	private val accessFactory: () -> MidiAccess,
	scope: CoroutineScope,
	pollContext: CoroutineContext = Dispatchers.Default,
	private val clock: Clock = Clock.System,
) {
	private val lock = SynchronizedObject()

	/** The open ports by id.  Guarded by [lock]: [close] runs on the caller's thread while a poll may be opening one. */
	private val openInputs = LinkedHashMap<String, MidiInput>()

	/** Set once by [close]; a port a poll opens after that is closed at once.  Guarded by [lock]. */
	private var closed = false

	/** The platform's access, made on the first poll and touched only by the poll loop. */
	private var access: MidiAccess? = null

	/** How many ports of each name the last listing found.  Touched only by the poll loop. */
	private var listedCounts: Map<String, Int> = emptyMap()

	/** When the last poll ended, or null before the first.  Touched only by the poll loop. */
	private var lastPolledAt: Instant? = null

	private val config = MutableStateFlow(MidiInputConfig(enabled = false, disabledPorts = emptySet(), listing = false))
	private val mutablePorts = MutableStateFlow<List<MidiPortStatus>>(emptyList())
	private val mutableEvents = MutableSharedFlow<MidiEvent>(extraBufferCapacity = EVENT_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)
	private val mutableLastEvent = MutableStateFlow<MidiEvent?>(null)

	/** Every input port the last listing found, in the platform's order. */
	val ports: StateFlow<List<MidiPortStatus>> = mutablePorts.asStateFlow()

	/** Each control event an open port delivers, as it arrives. */
	val events: SharedFlow<MidiEvent> = mutableEvents.asSharedFlow()

	/** The last control event any open port delivered, or null before the first. */
	val lastEvent: StateFlow<MidiEvent?> = mutableLastEvent.asStateFlow()

	private val loop: Job =
		scope.launch(pollContext) {
			config.collectLatest { current ->
				if (!current.enabled) {
					withContext(NonCancellable) { closeOpenInputs() }
				}

				if (!current.enabled && !current.listing) {
					mutablePorts.update { listed -> listed.map { port -> port.copy(state = MidiPortState.Idle) } }

					return@collectLatest
				}

				while (true) {
					// Never cancel a poll mid-flight so an opened port cannot leak before it is recorded.
					withContext(NonCancellable) { poll(current) }
					delay(MIDI_PORT_POLL_INTERVAL)
				}
			}
		}

	/**
	 * Follows the MIDI preferences: whether input is on, and which ports are unticked.
	 *
	 * @param Boolean     enabled       Whether MIDI input is on.
	 * @param Set<String> disabledPorts The names of the unticked ports.
	 */
	fun configure(enabled: Boolean, disabledPorts: Set<String>) {
		config.update { current -> current.copy(enabled = enabled, disabledPorts = disabledPorts) }
	}

	/**
	 * Watches the ports while their list is on screen, whether or not input is on.
	 *
	 * @param Boolean listing Whether the list is showing.
	 */
	fun setListing(listing: Boolean) {
		config.update { current -> current.copy(listing = listing) }
	}

	/**
	 * Stops listening permanently, closes every open port, and cancels polling.
	 */
	fun close() {
		val toClose =
			synchronized(lock) {
				closed = true
				openInputs.values.toList().also { openInputs.clear() }
			}

		loop.cancel()
		toClose.forEach { input -> closeQuietly(input) }
	}

	/**
	 * Refreshes ports: closes removed, unwanted, or stale open ports, opens wanted ones, and updates [ports].
	 *
	 * @param MidiInputConfig current The active service configuration.
	 */
	private suspend fun poll(current: MidiInputConfig) {
		val midiAccess = access ?: makeAccess() ?: return
		val listed = listPorts(midiAccess)
		val wanted = if (current.enabled) listed.filter { port -> nameOf(port) !in current.disabledPorts }.map { port -> port.id }.toSet() else emptySet()
		val counts = listed.groupingBy { port -> nameOf(port) }.eachCount()
		val slept = lastPolledAt?.let { polledAt -> clock.now() - polledAt > MIDI_SLEEP_GAP } == true
		val toClose =
			synchronized(lock) {
				openInputs
					.filter { (portId, input) ->
						val name = nameOf(input.details)

						portId !in wanted || slept || counts[name] != listedCounts[name]
					}.keys
					.mapNotNull { portId -> openInputs.remove(portId) }
			}
		toClose.forEach { input -> closeQuietly(input) }
		listedCounts = counts

		mutablePorts.value =
			listed.map { port ->
				val state =
					when {
						port.id !in wanted -> MidiPortState.Idle
						synchronized(lock) { port.id in openInputs } -> MidiPortState.Listening
						open(midiAccess, port) -> MidiPortState.Listening
						else -> MidiPortState.Busy
					}

				MidiPortStatus(nameOf(port), state)
			}
		lastPolledAt = clock.now()
	}

	/**
	 * Makes the platform's access, keeping it for later polls.
	 *
	 * @return MidiAccess? The access, or null when the platform's MIDI could not start.
	 */
	private fun makeAccess(): MidiAccess? =
		try {
			accessFactory().also { made -> access = made }
		} catch (failure: Exception) {
			null
		}

	/**
	 * The input ports the platform lists now.
	 *
	 * @param MidiAccess midiAccess The platform's access.
	 * @return List<MidiPortDetails> The ports, or none when listing them failed.
	 */
	private fun listPorts(midiAccess: MidiAccess): List<MidiPortDetails> =
		try {
			midiAccess.inputs.toList()
		} catch (failure: Exception) {
			emptyList()
		}

	/**
	 * Opens one port and starts publishing what it sends.
	 *
	 * @param MidiAccess      midiAccess The platform's access.
	 * @param MidiPortDetails port       The port to open.
	 * @return Boolean True when opened; false if the platform refused (e.g. busy).
	 */
	private suspend fun open(midiAccess: MidiAccess, port: MidiPortDetails): Boolean {
		val input =
			try {
				midiAccess.openInput(port.id)
			} catch (cancellation: CancellationException) {
				throw cancellation
			} catch (failure: Exception) {
				return false
			}

		input.setMessageReceivedListener { data, start, length, _ -> publish(decodeMidi1(data, start, length)) }

		val kept =
			synchronized(lock) {
				if (!closed) {
					openInputs[port.id] = input
				}

				!closed
			}

		if (!kept) {
			closeQuietly(input)
		}

		return kept
	}

	/**
	 * Publishes the events one delivery decoded to.  Runs on the platform's MIDI thread.
	 *
	 * @param List<MidiEvent> decoded The events, in the order they were sent.
	 */
	private fun publish(decoded: List<MidiEvent>) {
		for (event in decoded) {
			mutableLastEvent.value = event
			mutableEvents.tryEmit(event)
		}
	}

	/** Closes every open port and forgets it. */
	private fun closeOpenInputs() {
		val toClose = synchronized(lock) { openInputs.values.toList().also { openInputs.clear() } }

		toClose.forEach { input -> closeQuietly(input) }
	}
}

/**
 * The name a port is shown and stored by.
 *
 * @param MidiPortDetails port The port.
 * @return String Its name, or its id where the platform gives it none.
 */
private fun nameOf(port: MidiPortDetails): String = port.name ?: port.id

/**
 * Closes a port, ignoring platform errors (e.g. after a device disconnect).
 *
 * @param MidiInput input The port.
 */
private fun closeQuietly(input: MidiInput) {
	try {
		input.close()
	} catch (failure: Exception) {
		// A port that cannot be closed is gone already; there is nothing left to hand back.
	}
}