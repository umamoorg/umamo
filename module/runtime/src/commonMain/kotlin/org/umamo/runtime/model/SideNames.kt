package org.umamo.runtime.model

/*
 * Which side a name says it is on, and the same name for the other side.
 *
 * The rule is Blender's for flipping a bone's name (BLI_string_flip_side_name), with the Japanese characters added.
 * A trailing ".NNN" number is set aside first, so it stays at the end.  What is left marks a side by the first of
 * these it matches:
 *   - its last letter is l, r, L, or R, set off by ".", "_", "-", or a space: arm.L, hand_r;
 *   - its first letter is one of those, with one of those separators after it: L_arm, r-hand;
 *   - it starts or ends with the word left or right, in any case: LeftArm, armRIGHT;
 *   - it starts or ends with 左 or 右: 左腕, 腕右.
 * A mark needs something to mark: ".L", "left", and "左" on their own mark no side.
 */

/** The characters that set a side letter off from the rest of a name. */
private const val SIDE_SEPARATORS = "._- "

/** The side words, right first: a name holding both is read by its right. */
private val SIDE_WORDS = listOf("right" to Side.Right, "left" to Side.Left)

/** The Japanese side characters. */
private const val LEFT_CHARACTER = '左'
private const val RIGHT_CHARACTER = '右'

/** A side of the character: its own left or its own right. */
enum class Side {
	Left,
	Right,
	;

	/** The other side. */
	val opposite: Side get() = if (this == Left) Right else Left
}

/** The ways a name marks its side, in the order they are tried. */
enum class SideMarkForm {
	/** A last letter l / r / L / R after a separator: arm.L. */
	TrailingLetter,

	/** A first letter l / r / L / R before a separator: L_arm. */
	LeadingLetter,

	/** The word left or right at the very start or end: LeftArm. */
	Word,

	/** 左 or 右 at the very start or end: 左腕. */
	Character,
}

/**
 * The side mark found in a name.
 *
 * @property Side         side   The side it marks.
 * @property SideMarkForm form   How the name marks it.
 * @property Int          start  Where the mark starts in the name.
 * @property Int          length How many characters the mark is.
 */
class SideMark internal constructor(val side: Side, val form: SideMarkForm, internal val start: Int, internal val length: Int)

/**
 * The side mark in [name], or null when it marks no side.
 *
 * @param String name A display name or an id.
 * @return SideMark? The mark.
 */
fun sideMarkOf(name: String): SideMark? {
	val stem = unsuffixed(name)

	if (stem.length >= 3 && stem[stem.length - 2] in SIDE_SEPARATORS) {
		sideOfLetter(stem.last())?.let { side -> return SideMark(side, SideMarkForm.TrailingLetter, stem.lastIndex, 1) }
	}

	if (stem.length >= 3 && stem[1] in SIDE_SEPARATORS) {
		sideOfLetter(stem.first())?.let { side -> return SideMark(side, SideMarkForm.LeadingLetter, 0, 1) }
	}

	for ((word, side) in SIDE_WORDS) {
		if (stem.length <= word.length) {
			continue
		}

		if (stem.startsWith(word, ignoreCase = true)) {
			return SideMark(side, SideMarkForm.Word, 0, word.length)
		}

		if (stem.endsWith(word, ignoreCase = true)) {
			return SideMark(side, SideMarkForm.Word, stem.length - word.length, word.length)
		}
	}

	if (stem.length > 1) {
		sideOfCharacter(stem.first())?.let { side -> return SideMark(side, SideMarkForm.Character, 0, 1) }
		sideOfCharacter(stem.last())?.let { side -> return SideMark(side, SideMarkForm.Character, stem.lastIndex, 1) }
	}

	return null
}

/**
 * The side [name] says it is on.
 *
 * @param String name A display name or an id.
 * @return Side? The side, or null when the name marks none.
 */
fun sideOf(name: String): Side? = sideMarkOf(name)?.side

/**
 * [name] for the other side: its mark swapped in the mark's own style (arm.L -> arm.R, LEFTarm -> RIGHTarm,
 * 左腕 -> 右腕), with a trailing number left where it is.
 *
 * @param String name A display name or an id.
 * @return String The other side's name, or [name] itself when it marks no side.
 */
fun flippedSideName(name: String): String {
	val mark = sideMarkOf(name) ?: return name
	val marked = name.substring(mark.start, mark.start + mark.length)
	val flipped =
		when (mark.form) {
			SideMarkForm.TrailingLetter, SideMarkForm.LeadingLetter -> flippedLetter(marked.single()).toString()
			SideMarkForm.Word -> flippedWord(marked, mark.side.opposite)
			SideMarkForm.Character -> (if (mark.side == Side.Left) RIGHT_CHARACTER else LEFT_CHARACTER).toString()
		}

	return name.substring(0, mark.start) + flipped + name.substring(mark.start + mark.length)
}

/**
 * [name] marked for [side]: unchanged when it already says so, flipped when it says the other side, and with ".L"
 * or ".R" added at the end when it marks none.
 *
 * @param String name A display name.
 * @param Side   side The side the name should say.
 * @return String The name for that side.
 */
fun sidedName(name: String, side: Side): String =
	when (sideOf(name)) {
		side -> name
		null -> name + if (side == Side.Left) ".L" else ".R"
		else -> flippedSideName(name)
	}

/**
 * The side a single side letter stands for.
 *
 * @param Char letter A character.
 * @return Side? The side, or null when the character is not one of l, r, L, and R.
 */
private fun sideOfLetter(letter: Char): Side? =
	when (letter) {
		'l', 'L' -> Side.Left
		'r', 'R' -> Side.Right
		else -> null
	}

/**
 * The side a Japanese side character stands for.
 *
 * @param Char character A character.
 * @return Side? The side, or null when the character is neither 左 nor 右.
 */
private fun sideOfCharacter(character: Char): Side? =
	when (character) {
		LEFT_CHARACTER -> Side.Left
		RIGHT_CHARACTER -> Side.Right
		else -> null
	}

/**
 * A side letter's opposite, in the same case.
 *
 * @param Char letter One of l, r, L, and R.
 * @return Char The other side's letter.
 */
private fun flippedLetter(letter: Char): Char =
	when (letter) {
		'l' -> 'r'
		'r' -> 'l'
		'L' -> 'R'
		else -> 'L'
	}

/**
 * The word for [side] written the way [marked] is: all lower case when it starts in lower case, all capitals when
 * its second letter is a capital, and capitalized otherwise.
 *
 * @param String marked The side word as the name has it.
 * @param Side   side   The side to write.
 * @return String That side's word.
 */
private fun flippedWord(marked: String, side: Side): String {
	val word = if (side == Side.Left) "left" else "right"

	return when {
		marked[0].isLowerCase() -> word
		marked[1].isUpperCase() -> word.uppercase()
		else -> word.replaceFirstChar { first -> first.uppercaseChar() }
	}
}