package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ParameterChange
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.action.controlIsDistinctFromPrimary
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/*
 * What a brush stroke can be made over, for the cases that hold for every kind of owner: meshes, lattices at rest, and
 * posed lattices.  Each kind has two owners in reach of its press, the nearer one less than nine units away and the other
 * twelve.
 */

/** The key that inverts a stroke on the platform the case runs on. */
internal val primaryKey: Key = if (controlIsDistinctFromPrimary()) Key.MetaLeft else Key.CtrlLeft

/** How far down the middle row of the lattices is bent. */
private const val MIDDLE_ROW_BEND = 3f

/** Meshes, lattices at rest, and posed lattices. */
internal val EVERY_BRUSHED_OWNERS =
	listOf(
		BrushedOwners(
			name = "meshes",
			press = rigScreenOf(28f, 0f),
			session = { gizmoEditSession(editing = listOf(RIG_QUAD, RIG_OTHER)) },
			points = { session -> rigPositionsOf(session, RIG_QUAD) + rigPositionsOf(session, RIG_OTHER) },
		),
		BrushedOwners("lattices at rest", rigScreenOf(48f, -20f), { twoWarpSession(EditorMode.Edit) }, ::twoWarpPointsOf),
		BrushedOwners("posed lattices", rigScreenOf(48f, -20f), { twoWarpSession(EditorMode.Pose) }, ::twoWarpPointsOf),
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
	val session = EditorSession(bentLatticeModel())
	session.setSelection(Selection(targets.toSet(), targets.last()))

	if (mode == EditorMode.Pose) {
		session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), session.pose.value + (LATTICE_RIG_PARAMETER to 0.5f))
	}

	session.setMode(mode)
	assertEquals(2, session.meshSelection.value.owners.size, "fixture: both lattices are edited in $mode mode")

	return session
}

/**
 * The lattice rig with the body and the guide warp two cells each way and their middle rows bent down, so that each has
 * points away from its corners which are not where their neighbors would put them.
 */
private fun bentLatticeModel(): PuppetModel {
	val rig = latticeRigModel()

	return rig.copy(
		deformers =
			rig.deformers.map { deformer ->
				val warp = (deformer as? Deformer.Warp)?.takeIf { warp -> warp.id == LATTICE_RIG_BODY || warp.id == LATTICE_RIG_GUIDE } ?: return@map deformer
				val grid = assertNotNull(warp.geometryGrid)
				val cells = grid.cells.map { cell -> KeyformCell(cell.coordinate, WarpLatticeForm(bentLattice(cell.form.controlPoints))) }
				warp.copy(rows = 2, columns = 2, geometryGrid = KeyformGrid(grid.axes, cells))
			},
	)
}

/** The nine points of a two by two lattice over the upright rectangle [corners] spans, its middle row bent down. */
private fun bentLattice(corners: FloatArray): FloatArray =
	FloatArray(18) { slot ->
		val column = slot / 2 % 3
		val row = slot / 2 / 3

		if (slot % 2 == 0) {
			corners[0] + (corners[2] - corners[0]) * column / 2f
		} else {
			corners[1] + (corners[5] - corners[1]) * row / 2f + if (row == 1) MIDDLE_ROW_BEND else 0f
		}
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