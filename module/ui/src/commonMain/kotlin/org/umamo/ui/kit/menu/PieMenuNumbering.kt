package org.umamo.ui.kit.menu

/**
 * Which digit picks each choice of a pie menu.  A choice shows its digit, and pressing the digit picks it.
 *
 * @property String    key    The name the numbering is stored under.
 * @property List<Int> digits The digit of each slot, in slot order: clockwise from West (W, NW, N, NE, E, SE, S, SW).
 */
enum class PieMenuNumbering(val key: String, private val digits: List<Int>) {
	/** Counts up in slot order, so a pie of three uses 1, 2, and 3. */
	Sequential("sequential", listOf(1, 2, 3, 4, 5, 6, 7, 8)),

	/** Gives each slot the digit that lies in its direction on a number pad, leaving 5 for the center. */
	Cardinal("cardinal", listOf(4, 7, 8, 9, 6, 3, 2, 1)),
	;

	/**
	 * The digit that picks a slot.
	 *
	 * @param Int slotIndex The slot, from 0.
	 * @return Int The digit, 1 to 9.
	 */
	fun digitAt(slotIndex: Int): Int = digits[slotIndex]

	/**
	 * The slot a digit picks, whether or not the open pie fills it.
	 *
	 * @param Int digit The digit pressed.
	 * @return Int The slot, or -1 when no slot has that digit.
	 */
	fun slotOf(digit: Int): Int = digits.indexOf(digit)
}