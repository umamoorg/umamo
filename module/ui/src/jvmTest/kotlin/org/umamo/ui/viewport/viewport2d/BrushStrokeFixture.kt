package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ParameterChange
import org.umamo.render.eval.warpLatticeAt
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/*
 * What a brush stroke can be made over, for the cases that hold for every kind of owner: meshes, lattices at rest, and
 * posed lattices.  Each kind has two owners in reach of its press, the nearer one eight units away and the other twelve.
 */

/** Meshes, lattices at rest, and posed lattices. */
internal val EVERY_BRUSHED_OWNERS =
	listOf(
		BrushedOwners(
			name = "meshes",
			press = rigScreenOf(28f, 0f),
			session = { gizmoEditSession(editing = listOf(RIG_QUAD, RIG_OTHER)) },
			points = { session -> rigPositionsOf(session, RIG_QUAD) + rigPositionsOf(session, RIG_OTHER) },
		),
		BrushedOwners("lattices at rest", rigScreenOf(48f, 0f), { twoWarpSession(EditorMode.Edit) }, ::twoWarpPointsOf),
		BrushedOwners("posed lattices", rigScreenOf(48f, 0f), { twoWarpSession(EditorMode.Pose) }, ::twoWarpPointsOf),
	)

/** One kind of owner a stroke is made over. */
internal class BrushedOwners(
	/** The kind's name, for a failure's message. */
	val name: String,
	/** Where a stroke is pressed. */
	val press: Offset,
	/** Makes a fresh session editing both owners. */
	val session: () -> EditorSession,
	/** Both owners' points where the session edits them. */
	val points: (EditorSession) -> List<Float>,
)

/** A session over the body and the guide warp's lattices, at a pose between keys in Pose mode. */
private fun twoWarpSession(mode: EditorMode): EditorSession {
	val targets = listOf(SelectionTarget.Deformer(LATTICE_RIG_GUIDE), SelectionTarget.Deformer(LATTICE_RIG_BODY))
	val session = latticeRigSession()
	session.setSelection(Selection(targets.toSet(), targets.last()))

	if (mode == EditorMode.Pose) {
		session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), session.pose.value + (LATTICE_RIG_PARAMETER to 0.5f))
	}

	session.setMode(mode)
	assertEquals(2, session.meshSelection.value.owners.size, "fixture: both lattices are edited in $mode mode")

	return session
}

/** Both warps' points in world space, where the session edits them. */
private fun twoWarpPointsOf(session: EditorSession): List<Float> =
	listOf(LATTICE_RIG_BODY, LATTICE_RIG_GUIDE).flatMap { deformerId ->
		val lattice =
			when (session.mode.value) {
				EditorMode.Pose -> warpLatticeAt(session.model.value, session.pose.value, deformerId, session.pendingDeformerForms.value)
				else -> warpLatticeAt(session.model.value, emptyMap(), deformerId)
			}
		assertNotNull(lattice).world.toList()
	}