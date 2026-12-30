package org.umamo.runtime.model

/*
 * Side detection and flipping for names.  A trailing ".NNN" suffix is ignored and preserved.
 * The first matching form wins:
 *   - trailing l, r, L, or R after ".", "_", "-", or space (arm.L, hand_r);
 *   - leading l, r, L, or R before one of those separators (L_arm, r-hand);
 *   - leading or trailing "left" or "right", case-insensitive (LeftArm, armRIGHT);
 *   - leading or trailing 左 or 右 (左腕, 腕右).
 * A mark alone (".L", "left", "左") does not count.
 */

/** The characters that set a side letter off from the rest of a name. */
private const val SIDE_SEPARATORS = "._- "

/** The side words, right first: a name holding both is read by its right. */
private val SIDE_WORDS = listOf("right" to Side.Right, "left" to Side.Left)

/** The Japanese side characters. */
private const val LEFT_CHARACTER = '左'
private const val RIGHT_CHARACTER = '右'

/** A side of the character, either its own left or its own right. */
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
 * Returns [name] with its side mark flipped in the same style (e.g. arm.L -> arm.R, LEFTarm -> RIGHTarm),
 * keeping any trailing number suffix.
 *
 * @param String name A display name or an id.
 * @return String The flipped name, or [name] if it has no side mark.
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
 * Returns [name] marked for [side], flipping an opposite mark or appending ".L"/".R" when none is present.
 *
 * @param String name A display name.
 * @param Side   side The target side.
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
 * Formats [side]'s word to match the casing pattern of [marked] (lowercase, uppercase, or capitalized).
 *
 * @param String marked The original side word.
 * @param Side   side   The target side.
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