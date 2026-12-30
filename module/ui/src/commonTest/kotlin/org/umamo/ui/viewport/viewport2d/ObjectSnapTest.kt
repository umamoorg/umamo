package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.SnapKind
import org.umamo.edit.change.MeshChange
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.commitObjectPositions
import org.umamo.runtime.model.meshOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Tests Object-mode grid snapping ([handleObjectSnapRequest]) using the executing area's grid step.
 * The rig quad spans world x 0..20 and z -20..0 (centroid (10, -10)); local y is negated world z.
 */
class ObjectSnapTest {
	/** With a 25-unit step the centroid rounds to the origin, and every vertex moves by the same (-10, +10). */
	@Test
	fun selectionToGridRoundsTheCentroidToTheAreasStep() {
		val session = gizmoObjectSession()

		handleObjectSnapRequest(session, SnapKind.SelectionToGrid, gridStep = 25f)

		assertEquals(listOf(-10f, -10f, 10f, -10f, 10f, 10f, -10f, 10f), rigPositionsOf(session, RIG_QUAD))
	}

	/** A finer step lands the centroid on the nearest 8-unit intersection, (8, -8), a (-2, +2) move. */
	@Test
	fun aFinerStepRoundsToItsNearestIntersection() {
		val session = gizmoObjectSession()

		handleObjectSnapRequest(session, SnapKind.SelectionToGrid, gridStep = 8f)

		assertEquals(listOf(-2f, -2f, 18f, -2f, 18f, 18f, -2f, 18f), rigPositionsOf(session, RIG_QUAD))
	}

	/** A snap moves the whole object, so its default form goes with it. */
	@Test
	fun theDefaultFormSnapsWithTheObject() {
		val session = gizmoObjectSession()
		val mesh = assertNotNull(session.model.value.meshOf(RIG_QUAD))
		val stretched = MeshRestPositions(mesh.positions, mesh.localPositions, defaultPositions = floatArrayOf(0f, 0f, 40f, 0f, 40f, 30f, 0f, 30f))
		session.commitObjectPositions(MeshChange.TransformObjects(listOf(RIG_QUAD), MeshOperatorKind.Grab), mapOf(RIG_QUAD to stretched))

		handleObjectSnapRequest(session, SnapKind.SelectionToGrid, gridStep = 25f)

		assertEquals(listOf(-10f, -10f, 30f, -10f, 30f, 20f, -10f, 20f), assertNotNull(session.model.value.meshOf(RIG_QUAD)).defaultPositions.toList())
	}
}