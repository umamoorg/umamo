package org.umamo.ui.action

/** What drives a command. */
enum class CommandInput {
	/** A press runs it once: a key chord, a MIDI button, a menu row, the palette. */
	Press,

	/**
	 * A continuous control (knob or slider) sending position, delta, and end events ([ControllerInput]).
	 * Bound only to continuous MIDI controls.
	 */
	Value,
}

/** What a [CommandInput.Value] command runs with. */
sealed interface ControllerInput {
	/**
	 * The control moved.
	 *
	 * @property Float position Where it stands, from 0 at its lowest to 1 at its highest, with its center on 0.5.
	 */
	data class Move(val position: Float) : ControllerInput

	/**
	 * The control turned by an amount, without saying where it stands: an endless encoder.
	 *
	 * @property Float amount How far, as a share of the driven range, positive upward.
	 */
	data class Nudge(val amount: Float) : ControllerInput

	/** The control came to rest: the gesture its moves made is over. */
	data object End : ControllerInput
}