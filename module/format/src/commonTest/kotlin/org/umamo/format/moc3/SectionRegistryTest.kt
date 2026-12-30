package org.umamo.format.moc3

import org.umamo.format.moc3.encode.MocEncoder
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.format.moc3.moc.Section
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Structural invariants of the [Section] registry, independent of any corpus file.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §section map</a>
 */
class SectionRegistryTest {
	/**
	 * No two sections may claim the same table slot in the same version.
	 */
	@Test
	fun noTwoSectionsShareAnIndexInAnyVersion() {
		for (version in MocVersion.entries) {
			val owners = HashMap<Int, Section>()

			for (section in Section.entries) {
				val index = section.indexIn(version)

				if (index < 0) {
					continue
				}

				val existing = owners.put(index, section)
				assertEquals(null, existing, "${version.label}: index $index claimed by both $existing and $section")
			}
		}
	}

	/**
	 * Every slot defined by [MocEncoder.sectionCount] is modeled for every version, with no gaps.
	 */
	@Test
	fun everyTableSlotIsModeledForEveryVersion() {
		for (version in MocVersion.entries) {
			val modeled = Section.entries.map { it.indexIn(version) }.filter { it >= 0 }.toSet()
			val expected = (0 until MocEncoder.sectionCount(version)).toSet()
			assertEquals(
				emptySet(),
				expected - modeled,
				"${version.label}: unmodeled table slots",
			)
			assertEquals(
				emptySet(),
				modeled - expected,
				"${version.label}: sections claim slots past the version's table",
			)
		}
	}

	/**
	 * A section keeps the same index in every version after it is introduced.
	 */
	@Test
	fun sectionIndicesNeverMoveOnceIntroduced() {
		val versions = MocVersion.entries.sortedBy { it.byteValue }

		for (section in Section.entries) {
			var introduced = -1

			for (version in versions) {
				val index = section.indexIn(version)

				if (index < 0) {
					// Absent after being present would mean the format removed a section.
					assertTrue(introduced < 0, "$section disappears again at ${version.label}")

					continue
				}

				if (introduced < 0) {
					introduced = index
				}

				assertEquals(introduced, index, "$section moves from $introduced to $index at ${version.label}")
			}
		}
	}
}