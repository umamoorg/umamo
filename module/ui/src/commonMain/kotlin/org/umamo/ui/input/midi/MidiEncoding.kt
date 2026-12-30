package org.umamo.ui.input.midi

/** Bit 6 of a 7-bit value: the sign of a sign-magnitude count, and the top bit of a two's complement one. */
private const val BIT_6 = 0x40

/** The six bits under [BIT_6]: a sign-magnitude count's size. */
private const val LOW_SIX_BITS = 0x3F

/** The value a binary-offset count of zero is sent as. */
private const val BINARY_OFFSET_ZERO = 64

/** How many 7-bit values there are: a two's complement count with bit 6 set is its value less this. */
private const val SEVEN_BIT_VALUES = 128

/**
 * How a control change reports knob movement.  Relative modes are keyed by what one click sends rather than
 * vendor names, which are inconsistent across manuals.
 *
 * @property String wireName Persisted settings value.
 */
enum class MidiEncoding(val wireName: String) {
	/** The value is where the knob stands, 0 to 127. */
	Absolute("absolute"),

	/** Binary offset: 64 plus the count, so 65 is one click right and 63 one click left. */
	BinaryOffset("offset64"),

	/** Two's complement: a signed 7-bit count, so 1 is one click right and 127 one click left. */
	TwosComplement("twosComplement"),

	/** Sign and size with bit 6 set for a right turn: 65 is one click right and 1 one click left. */
	SignBitRight("signBit65Right"),

	/** Sign and size with bit 6 set for a left turn: 1 is one click right and 65 one click left. */
	SignBitLeft("signBit65Left"),
}

/** Whether the mode reports turns rather than a position. */
val MidiEncoding.isRelative: Boolean
	get() = this != MidiEncoding.Absolute

/**
 * The clicks a control change's value reports under this mode.
 *
 * @param Int value The controller value, 0 to 127.
 * @return Int? The signed count, positive to the right, or null for [MidiEncoding.Absolute], whose value is a position.
 */
fun MidiEncoding.clicksOf(value: Int): Int? =
	when (this) {
		MidiEncoding.Absolute -> null
		MidiEncoding.BinaryOffset -> value - BINARY_OFFSET_ZERO
		MidiEncoding.TwosComplement -> if ((value and BIT_6) != 0) value - SEVEN_BIT_VALUES else value
		MidiEncoding.SignBitRight -> if ((value and BIT_6) != 0) value and LOW_SIX_BITS else -(value and LOW_SIX_BITS)
		MidiEncoding.SignBitLeft -> if ((value and BIT_6) != 0) -(value and LOW_SIX_BITS) else value and LOW_SIX_BITS
	}

/**
 * The mode a setting stored, by its [MidiEncoding.wireName].
 *
 * @param String wireName The stored name.
 * @return MidiEncoding? The mode, or null for a name this build does not know.
 */
fun midiEncodingOf(wireName: String): MidiEncoding? = MidiEncoding.entries.firstOrNull { encoding -> encoding.wireName == wireName }