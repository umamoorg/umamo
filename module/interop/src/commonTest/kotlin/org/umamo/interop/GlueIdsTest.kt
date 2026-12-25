package org.umamo.interop

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import kotlin.test.Test
import kotlin.test.assertEquals

/** The ids an export writes glues under: a glue's own, or one made from its two meshes that no other glue holds. */
class GlueIdsTest {
	private val meshA = DrawableId("ArtMesh1")
	private val meshB = DrawableId("ArtMesh2")

	/**
	 * A glue between two meshes with no pairs.
	 *
	 * @param DrawableId first  The glue's mesh A.
	 * @param DrawableId second The glue's mesh B.
	 * @param String?    id     The glue's own id, or null for none.
	 * @return Glue The glue.
	 */
	private fun glue(first: DrawableId, second: DrawableId, id: String? = null): Glue = Glue(first, second, emptyList(), id = id)

	@Test
	fun aGlueKeepsItsOwnId() {
		assertEquals(listOf("Glue_0_1_", "Seam"), writtenGlueIds(listOf(glue(meshA, meshB, "Glue_0_1_"), glue(meshB, meshA, "Seam"))))
	}

	@Test
	fun aGlueWithNoneIsNamedAfterItsMeshesInOrder() {
		assertEquals(listOf("Glue__ArtMesh1__ArtMesh2", "Glue__ArtMesh2__ArtMesh1"), writtenGlueIds(listOf(glue(meshA, meshB), glue(meshB, meshA))))
	}

	@Test
	fun aRepeatedIdIsNumberedFromTwo() {
		assertEquals(
			listOf("Glue__ArtMesh1__ArtMesh2", "Glue__ArtMesh1__ArtMesh22", "Glue__ArtMesh1__ArtMesh23"),
			writtenGlueIds(listOf(glue(meshA, meshB), glue(meshA, meshB), glue(meshA, meshB))),
		)
	}

	/** A glue later in the list that carries the made id as its own keeps it, and the one with none gives way. */
	@Test
	fun anOwnIdOutranksAMadeOneWhereverItStands() {
		assertEquals(
			listOf("Glue__ArtMesh1__ArtMesh22", "Glue__ArtMesh1__ArtMesh2"),
			writtenGlueIds(listOf(glue(meshA, meshB), glue(meshB, meshA, "Glue__ArtMesh1__ArtMesh2"))),
		)
	}

	@Test
	fun anIdTheFileAlreadyHoldsIsNotMadeAgain() {
		assertEquals(listOf("Glue__ArtMesh1__ArtMesh22"), writtenGlueIds(listOf(glue(meshA, meshB)), heldIds = listOf("Glue__ArtMesh1__ArtMesh2")))
	}

	@Test
	fun aNameIsTheIdWithoutATrailingUnderscore() {
		assertEquals("Glue_0_1", glueNameOf("Glue_0_1_"))
		assertEquals("Glue_0_1_2", glueNameOf("Glue_0_1_2"))
		assertEquals("Glue__ArtMesh1__ArtMesh2", glueNameOf("Glue__ArtMesh1__ArtMesh2"))
		assertEquals("_", glueNameOf("_"))
	}

	@Test
	fun theFirstFreeIdIsTheBaseWhereNothingHoldsIt() {
		val held = setOf("Glue_0_1_", "Glue_0_1_2", "Glue_0_1_3")
		assertEquals("Glue_0_1_4", firstFreeGlueId("Glue_0_1_") { candidate -> candidate in held })
		assertEquals("Glue_1_2_", firstFreeGlueId("Glue_1_2_") { candidate -> candidate in held })
	}
}