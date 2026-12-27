package org.umamo.ui.input.midi

import dev.atsushieno.ktmidi.MidiChannelStatus

/** A 7-bit value's center, the value a centered knob or a detented slider sends. */
private const val CENTER_7_BIT = 64

/** The largest 7-bit value. */
private const val MAX_7_BIT = 127

/** A pitch bend's center, where the wheel rests. */
private const val CENTER_14_BIT = 8192

/** The largest 14-bit value. */
private const val MAX_14_BIT = 16383

/** The first status byte of the system messages: everything from here up carries no channel. */
private const val SYSTEM_STATUS = 0xF0

/** The status byte that opens a System Exclusive message. */
private const val SYSTEM_EXCLUSIVE = 0xF0

/** The status byte that closes a System Exclusive message. */
private const val END_OF_EXCLUSIVE = 0xF7

/** The first System Real Time status byte; each is a single byte and may fall between any two others. */
private const val FIRST_REAL_TIME = 0xF8

/**
 * What one MIDI message says about a control: where it now stands, and whether it is held.
 *
 * @property MidiControl control  The control the message came from.
 * @property Int         value    The raw value: a controller value or a note's velocity, 0 to 127, or a pitch bend,
 *   0 to 16383.  A note released reads 0.
 * @property Float       position The value from 0 at the control's lowest to 1 at its highest, with its center on
 *   exactly 0.5: CC 64, or a bend of 8192.  So a knob turned to its middle reads as the middle, though 128 values
 *   have no middle one.  A note reads 1 while held and 0 released.
 * @property Boolean     held     Whether the control is down, read as a button: a note between its Note On and its
 *   Note Off, or a controller at 64 or above.  A pitch bend is never held.
 */
data class MidiEvent(val control: MidiControl, val value: Int, val position: Float, val held: Boolean)

/**
 * Reads the channel messages in a run of MIDI 1.0 bytes as control events, in the order they were sent.
 *
 * Running status is followed within the run.  System Exclusive, System Common, and System Real Time messages,
 * Program Change, both kinds of aftertouch, and the channel mode messages (controllers 120 to 127) name no
 * control and are skipped, as is a message the run ends inside.
 *
 * @param ByteArray data   The bytes a port delivered.
 * @param Int       start  The index of the first byte to read.
 * @param Int       length How many bytes to read.
 * @return List<MidiEvent> The control events, possibly none.
 */
fun decodeMidi1(data: ByteArray, start: Int, length: Int): List<MidiEvent> {
	val events = ArrayList<MidiEvent>(1)
	val end = (start + length).coerceAtMost(data.size)
	var index = start.coerceAtLeast(0)
	var runningStatus = 0

	while (index < end) {
		val byte = data[index].toInt() and 0xFF

		// MIDI 1.0 Detailed Specification, System Real Time Messages: one byte each, sent between or inside other
		// messages, and they leave running status as it was.
		if (byte >= FIRST_REAL_TIME) {
			index++

			continue
		}

		// MIDI 1.0 Detailed Specification, System Exclusive: F0, data bytes, F7.  It cancels running status, as
		// every System Common message does.
		if (byte == SYSTEM_EXCLUSIVE) {
			index = skipExclusive(data, index + 1, end)
			runningStatus = 0

			continue
		}

		if (byte >= SYSTEM_STATUS) {
			index += 1 + systemCommonDataLength(byte)
			runningStatus = 0

			continue
		}

		val status: Int

		if ((byte and 0x80) != 0) {
			status = byte
			runningStatus = byte
			index++
		} else if (runningStatus != 0) {
			// MIDI 1.0 Detailed Specification, Running Status: a data byte where a status was due repeats the
			// last channel status.
			status = runningStatus
		} else {
			// A data byte with no status before it in this run: nothing says what it belongs to.
			index++

			continue
		}

		val dataLength = channelDataLength(status)

		if (index + dataLength > end) {
			break
		}

		val interrupted = (index until index + dataLength).firstOrNull { dataIndex -> (data[dataIndex].toInt() and 0x80) != 0 }

		if (interrupted != null) {
			// A status byte inside a message ends it unread; the new message starts there.
			index = interrupted

			continue
		}

		val first = data[index].toInt()
		val second = if (dataLength == 2) data[index + 1].toInt() else 0
		index += dataLength
		channelEventOf(status, first, second)?.let { event -> events.add(event) }
	}

	return events
}

/**
 * Where the byte after a System Exclusive message is.
 *
 * @param ByteArray data  The bytes being read.
 * @param Int       index The index just past the F0 that opened the message.
 * @param Int       end   The index just past the last byte to read.
 * @return Int The index just past its F7, or [end] when the run stops first.
 */
private fun skipExclusive(data: ByteArray, index: Int, end: Int): Int {
	var cursor = index

	while (cursor < end && (data[cursor].toInt() and 0xFF) != END_OF_EXCLUSIVE) {
		cursor++
	}

	return (cursor + 1).coerceAtMost(end)
}

/**
 * How many data bytes follow a System Common status.
 *
 * @param Int status The status byte, F1 to F7.
 * @return Int The data byte count.
 */
private fun systemCommonDataLength(status: Int): Int =
	// MIDI 1.0 Detailed Specification, System Common Messages: F1 MIDI Time Code Quarter Frame and F3 Song Select
	// carry one data byte, F2 Song Position Pointer two, and F6 Tune Request and F7 End of Exclusive none.
	when (status) {
		0xF1, 0xF3 -> 1
		0xF2 -> 2
		else -> 0
	}

/**
 * How many data bytes follow a channel status.
 *
 * @param Int status The status byte, 80 to EF.
 * @return Int The data byte count.
 */
private fun channelDataLength(status: Int): Int =
	// MIDI 1.0 Detailed Specification, Channel Voice Messages: Program Change (Cn) and Channel Pressure (Dn) carry
	// one data byte, every other channel message two.
	when (status and 0xF0) {
		MidiChannelStatus.PROGRAM, MidiChannelStatus.CAF -> 1
		else -> 2
	}

/**
 * The control event a channel message makes, if it names a control.
 *
 * @param Int status The status byte.
 * @param Int first  The first data byte.
 * @param Int second The second data byte, or 0 for a one-byte message.
 * @return MidiEvent? The event, or null for a message that names no control.
 */
private fun channelEventOf(status: Int, first: Int, second: Int): MidiEvent? {
	val channel = status and 0x0F

	// MIDI 1.0 Detailed Specification, Channel Voice Messages.
	return when (status and 0xF0) {
		// 9n kk vv, Note On; a velocity of 0 is a Note Off.
		MidiChannelStatus.NOTE_ON -> {
			noteEvent(channel, first, second)
		}

		// 8n kk vv, Note Off; its release velocity says nothing a control needs.
		MidiChannelStatus.NOTE_OFF -> {
			noteEvent(channel, first, 0)
		}

		// Bn cc vv, Control Change.  Controllers 120 to 127 are the channel mode messages, and a
		// switch controller reads 0 to 63 as off and 64 to 127 as on.
		MidiChannelStatus.CC -> {
			if (first > MIDI_CONTROLLER_MAX) {
				null
			} else {
				MidiEvent(MidiControl.ControlChange(channel, first), second, centeredPosition(second, CENTER_7_BIT, MAX_7_BIT), second >= CENTER_7_BIT)
			}
		}

		// En ll mm, Pitch Bend Change: a 14-bit value, least significant 7 bits first, centered on 2000H.
		MidiChannelStatus.PITCH_BEND -> {
			val bend = first or (second shl 7)
			MidiEvent(MidiControl.PitchBend(channel), bend, centeredPosition(bend, CENTER_14_BIT, MAX_14_BIT), held = false)
		}

		else -> {
			null
		}
	}
}

/**
 * The event a note sends: held while its velocity is above 0.
 *
 * @param Int channel  The channel, 0 to 15.
 * @param Int note     The note number.
 * @param Int velocity The velocity, 0 for a release.
 * @return MidiEvent The event.
 */
private fun noteEvent(channel: Int, note: Int, velocity: Int): MidiEvent {
	val held = velocity > 0

	return MidiEvent(MidiControl.Note(channel, note), velocity, if (held) 1f else 0f, held)
}

/**
 * A value as a position from 0 to 1 with [center] on exactly 0.5, linear on each side of it.
 *
 * @param Int value   The raw value, 0 to [maximum].
 * @param Int center  The value that reads as the middle.
 * @param Int maximum The largest value.
 * @return Float The position.
 */
private fun centeredPosition(value: Int, center: Int, maximum: Int): Float =
	if (value <= center) {
		value.toFloat() / (2 * center)
	} else {
		0.5f + (value - center).toFloat() / (2 * (maximum - center))
	}