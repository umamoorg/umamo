package org.umamo.interop.skinning

import org.umamo.runtime.model.DrawableId
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * How glue groups meshes into chains and orders a chain's meshes, for both detectors.
 */
class GluedMeshesTest {
	private val first = DrawableId("First")
	private val second = DrawableId("Second")
	private val third = DrawableId("Third")
	private val apart = DrawableId("Apart")
	private val other = DrawableId("Other")

	@Test
	fun gluesThatShareAMeshAreOneGroup() {
		val glues = listOf(second to third, apart to other, first to second)

		assertEquals(listOf(listOf(second to third, first to second), listOf(apart to other)), gluedGroups(glues) { glue -> glue })
	}

	/** Along one run of glues the meshes come out root first, whatever order the glues are listed in. */
	@Test
	fun aGluesMeshAComesBeforeItsMeshB() {
		assertEquals(listOf(first, second, third), meshesInGlueOrder(listOf(second to third, first to second)))
		assertEquals(listOf(first, third, second), meshesInGlueOrder(listOf(first to third, first to second)), "two glues from one mesh keep the order they name the others in")
		assertEquals(listOf(third, first, second), meshesInGlueOrder(listOf(third to second, first to second)), "two glues onto one mesh")
	}

	/** Glues that run in a ring have no first mesh, and each mesh is still listed once. */
	@Test
	fun aRingOfGluesListsEachMeshOnce() {
		assertEquals(listOf(first, second, third), meshesInGlueOrder(listOf(first to second, second to third, third to first)))
	}
}