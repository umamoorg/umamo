package org.umamo.editor.desktop.midi

import com.sun.jna.Function
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import org.umamo.storage.UmamoLog
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/*
 * CoreMIDI keeps the list of MIDI devices inside each process, and brings it up to date through the run loop of the
 * thread that made the process's first MIDI client.  The JDK makes its client on whichever thread first opens a port,
 * and that thread runs no loop, so its list stays as the first listing found it and a controller plugged in later never
 * appears (JDK-8139153).  So the first client is made here instead, on a thread that does nothing but run its loop.
 */

/** The framework that exports the MIDI calls. */
private const val CORE_MIDI_LIBRARY = "/System/Library/Frameworks/CoreMIDI.framework/CoreMIDI"

/** The framework that exports the strings and the run loop. */
private const val CORE_FOUNDATION_LIBRARY = "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation"

/** kCFStringEncodingUTF8, from CFString.h. */
private const val CF_STRING_ENCODING_UTF8 = 0x08000100

/** How long the first listing waits for the client, which may have to start the system's MIDI server. */
private const val CLIENT_WAIT_SECONDS = 5L

/** How long the thread rests when its loop returns, which it does at once while it has nothing to wait on. */
private const val LOOP_RETRY_MILLIS = 500L

/** The one watch of the process, started when first asked for: only the process's first client is told of changes. */
private val deviceWatch: Unit by lazy { startDeviceWatch() }

/**
 * Keeps the JDK's list of MIDI devices following what is plugged in, on macOS.  Has to come before anything else in the
 * process touches MIDI, and does nothing when called again.
 */
internal fun followCoreMidiDevices() = deviceWatch

/**
 * Starts the thread that makes the first MIDI client and runs its loop, and waits until the client is there.  Where it
 * cannot be made MIDI still works, with the devices found at the first listing.
 */
private fun startDeviceWatch() {
	val clientStatus = CompletableFuture<Int>()

	thread(name = "CoreMIDI device watch", isDaemon = true) {
		try {
			val status = createClient()
			clientStatus.complete(status)

			while (status == 0) {
				Function.getFunction(CORE_FOUNDATION_LIBRARY, "CFRunLoopRun").invokeVoid(emptyArray<Any?>())
				Thread.sleep(LOOP_RETRY_MILLIS)
			}
		} catch (failure: Throwable) {
			// Throwable, since a library or a function that is not there fails with an UnsatisfiedLinkError.
			clientStatus.completeExceptionally(failure)
		}
	}

	try {
		val status = clientStatus.get(CLIENT_WAIT_SECONDS, TimeUnit.SECONDS)

		if (status != 0) {
			UmamoLog.warn("MIDI devices plugged in later will not be listed: CoreMIDI refused a client ($status)")
		}
	} catch (failure: Exception) {
		UmamoLog.warn("MIDI devices plugged in later will not be listed: $failure")
	}
}

/**
 * Makes a MIDI client on the calling thread, which CoreMIDI then keeps the device list current through.  It is never
 * disposed of, and names no callback: the list is read by polling.
 *
 * @return Int The OSStatus, 0 on success.
 */
private fun createClient(): Int {
	val name: Pointer? = Function.getFunction(CORE_FOUNDATION_LIBRARY, "CFStringCreateWithCString").invokePointer(arrayOf<Any?>(null, "Umamo", CF_STRING_ENCODING_UTF8))

	// MIDIClientCreate(CFStringRef name, MIDINotifyProc notifyProc, void *notifyRefCon, MIDIClientRef *outClient), whose
	// MIDIClientRef is a UInt32.
	return Function.getFunction(CORE_MIDI_LIBRARY, "MIDIClientCreate").invokeInt(arrayOf<Any?>(name, null, null, IntByReference()))
}