package org.umamo.runtime.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Pins the side rule: the four ways a name marks its side and the order they are tried in, the flip written in the
 * mark's own style with a trailing number left at the end, the names that mark no side, and the name a side is given
 * when it has none.
 */
class SideNamesTest {
	/** Each name beside its flip.  Every pair flips both ways, and the two names mark opposite sides. */
	private val pairs =
		listOf(
			// A last letter after each separator, in each case.
			"arm.L" to "arm.R",
			"arm_l" to "arm_r",
			"arm-L" to "arm-R",
			"arm L" to "arm R",
			// A first letter before each separator.
			"L.arm" to "R.arm",
			"l_arm" to "r_arm",
			"L-arm" to "R-arm",
			"L arm" to "R arm",
			// The word at the start or the end, written as it was.
			"LeftArm" to "RightArm",
			"leftArm" to "rightArm",
			"LEFTarm" to "RIGHTarm",
			"ArmLeft" to "ArmRight",
			"armleft" to "armright",
			"ArmLEFT" to "ArmRIGHT",
			// 左 and 右 at the start or the end.
			"左腕" to "右腕",
			"腕左" to "腕右",
			"腕_左" to "腕_右",
			// A trailing number stays at the end.
			"arm.L.001" to "arm.R.001",
			"L_arm.012" to "R_arm.012",
			"LeftArm.003" to "RightArm.003",
			"左腕.001" to "右腕.001",
			// A number before the mark is part of the name.
			"arm.001.L" to "arm.001.R",
		)

	@Test
	fun everyMarkedNameFlipsToItsPairAndBack() {
		for ((left, right) in pairs) {
			assertEquals(right, flippedSideName(left), left)
			assertEquals(left, flippedSideName(right), right)
			assertEquals(Side.Left, sideOf(left), left)
			assertEquals(Side.Right, sideOf(right), right)
		}
	}

	@Test
	fun eachFormIsReportedAsItself() {
		assertEquals(SideMarkForm.TrailingLetter, sideMarkOf("arm.L")?.form)
		assertEquals(SideMarkForm.LeadingLetter, sideMarkOf("L_arm")?.form)
		assertEquals(SideMarkForm.Word, sideMarkOf("ArmRight")?.form)
		assertEquals(SideMarkForm.Character, sideMarkOf("右腕")?.form)
	}

	/** A name that could be read two ways is read by the first form that matches, and only that mark flips. */
	@Test
	fun theFirstFormThatMatchesIsTheOneRead() {
		assertEquals("L.arm.L", flippedSideName("L.arm.R"), "the last letter is tried before the first")
		assertEquals("L_arm", flippedSideName("R_arm"))
		assertEquals("leftToLeft", flippedSideName("leftToRight"), "right is looked for before left")
		assertEquals("LeftToLeft.002", flippedSideName("RightToLeft.002"), "and at the start before the end")
		assertEquals("左腕.R", flippedSideName("左腕.L"), "a letter is tried before a character")
		assertEquals("右から左", flippedSideName("左から左"), "and the start before the end")
		assertEquals("BrightArmLeft", flippedSideName("BrightArmRight"), "a word inside the name does not hide the one at its end")
	}

	@Test
	fun aNameWithoutAMarkIsLeftAlone() {
		val unmarked =
			listOf(
				// Nothing to mark.
				"",
				"L",
				".L",
				"L.",
				"left",
				"Right",
				"左",
				// A letter with no separator beside it.
				"ArmL",
				"EyeLOpen",
				"Lower",
				"arm.La",
				// A mark in the middle.
				"Eye_L_Open",
				"EyeLeftOpen",
				"前髪左1",
				// A number that is not a trailing ".NNN" hides the mark.
				"arm.L1",
				"arm.L_001",
				// Other letters after a separator.
				"arm.M",
				"arm.001",
			)

		for (name in unmarked) {
			assertNull(sideMarkOf(name), "\"$name\" marks no side")
			assertEquals(name, flippedSideName(name), "\"$name\" is left as it is")
		}
	}

	/** The word rule has no separator, so a word that only ends in left or right is read as a side. */
	@Test
	fun aWordEndingInASideWordIsReadAsOne() {
		assertEquals("Bleft", flippedSideName("Bright"))
		assertEquals("Cright", flippedSideName("Cleft"))
	}

	@Test
	fun aNameIsGivenTheSideItShouldSay() {
		assertEquals("arm.L", sidedName("arm.L", Side.Left), "already right is unchanged")
		assertEquals("arm.L", sidedName("arm.R", Side.Left), "the other side is flipped, in its own style")
		assertEquals("右腕", sidedName("左腕", Side.Right))
		assertEquals("RightArm.001", sidedName("LeftArm.001", Side.Right))
		assertEquals("arm.L", sidedName("arm", Side.Left), "a name with no side takes the letter")
		assertEquals("arm.R", sidedName("arm", Side.Right))
		assertEquals("Bone.001.L", sidedName("Bone.001", Side.Left), "after its number, which is part of the name")
		assertEquals("腕.R", sidedName("腕", Side.Right))
	}

	@Test
	fun aNumberedNameGivesItsBase() {
		assertEquals("d", unsuffixed("d.001"))
		assertEquals("d.L", unsuffixed("d.L.12"))
		assertEquals("d.001", unsuffixed("d.001.002"), "one number only")
		assertEquals("d", unsuffixed("d"))
		assertEquals("d.", unsuffixed("d."))
		assertEquals(".001", unsuffixed(".001"), "a name that is nothing but a number keeps it")
		assertEquals("d.1a", unsuffixed("d.1a"))
	}

	@Test
	fun theSidesAreEachOthersOpposite() {
		assertEquals(Side.Right, Side.Left.opposite)
		assertEquals(Side.Left, Side.Right.opposite)
	}
}