package org.umamo.runtime.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A copy's number: "." before it in a display name, and "_" in an id, which a Cubism file cannot hold a "." in. */
class NumberedNamesTest {
	/** An id as the official editor takes one: letters, digits, and "_" alone, 63 characters or less, no digit first. */
	private val editorId = Regex("[A-Za-z_][A-Za-z0-9_]{0,62}")

	@Test
	fun aNameIsNumberedWithADotAndAnIdWithAnUnderscore() {
		assertEquals("d.001", numberedName("d", 1))
		assertEquals("d_001", numberedId("d", 1))
		assertEquals("d.012", numberedName("d", 12))
		assertEquals("d_1000", numberedId("d", 1000), "a number past three digits is written whole")
	}

	@Test
	fun aNumberedIdIsOneTheOfficialEditorTakes() {
		for (base in listOf("ArtMesh112", "Bone", "D_HAIR_BACK_00", "_10_B_BODY")) {
			assertTrue(editorId.matches(numberedId(base, 1)), "${numberedId(base, 1)} holds only what an id may")
		}

		assertTrue(!editorId.matches(numberedName("ArtMesh112", 1)), "a name's number is not for an id")
	}

	@Test
	fun anIdLosesTheNumberACopyWasGiven() {
		assertEquals("d", unsuffixedId("d_001"))
		assertEquals("d", unsuffixedId(numberedId("d", 1000)), "whatever the number's length")
		assertEquals("d_001", unsuffixedId("d_001_002"), "one number only")
		assertEquals("d", unsuffixedId("d"))
		assertEquals("d_", unsuffixedId("d_"))
		assertEquals("_001", unsuffixedId("_001"), "an id that is nothing but a number keeps it")
		assertEquals("d_01a", unsuffixedId("d_01a"))
	}

	/** An id's own closing number is shorter than a copy's, so a copy of it is numbered after it and names its source. */
	@Test
	fun anIdKeepsAShortNumberOfItsOwn() {
		assertEquals("D_HAIR_BACK_00", unsuffixedId("D_HAIR_BACK_00"))
		assertEquals("ArtMesh112", unsuffixedId("ArtMesh112"))
		assertEquals("Part_3", unsuffixedId("Part_3"))
		assertEquals("d.001", unsuffixedId("d.001"), "a name's number is not an id's")
		assertEquals("d_001", unsuffixed("d_001"), "and an id's is not a name's")
	}
}