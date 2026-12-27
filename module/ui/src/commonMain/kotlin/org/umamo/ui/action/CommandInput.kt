package org.umamo.ui.action

/** What drives a command. */
enum class CommandInput {
	/** A press runs it once: a key chord, a MIDI button, a menu row, the palette. */
	Press,

	/**
	 * A knob or a slider drives it: it runs with each position or turn the control reports and once more when the
	 * control comes to rest ([ControllerInput]).  Only a continuous MIDI control binds to it, and the keybindings page
	 * lists it for that, though it needs its argument.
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