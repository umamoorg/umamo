package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.change.ParameterChange
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.action.controlIsDistinctFromPrimary
import org.umamo.ui.transform.relaxFollowedShape
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/*
 * Shared brush-stroke targets covering meshes, rest lattices, and posed lattices.  Each target places two owners within
 * reach of its press (one under nine units away, the other twelve) and gives each owner a default form with distinct
 * proportions so every Relax method produces a distinct effect.
 */

/** Modifier key that inverts a brush stroke on the current platform. */
internal val primaryKey: Key = if (controlIsDistinctFromPrimary()) Key.MetaLeft else Key.CtrlLeft

/** Vertical offset applied to the middle row of the test lattices. */
private const val MIDDLE_ROW_BEND = 3f

/** Meshes, lattices at rest, and posed lattices. */
internal val EVERY_BRUSHED_OWNERS =
	listOf(
		BrushedOwners(
			name = "meshes",
			press = rigScreenOf(28f, 0f),
			session = { gizmoEditSession(editing = listOf(RIG_QUAD, RIG_OTHER), model = unevenDefaultsModel()) },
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

/** Builds [BrushMesh] instances for [captured] with all vertices unlocked. */
internal fun brushMeshesOf(captured: EditGeometryCapture): List<BrushMesh> =
	captured.geometries.map { owner -> BrushMesh(owner.worldPosed, owner.topology) { relaxFollowedShape(captured.model, owner.worldGeometry, captured.stage, textures = null) } }

/** Builds a [ViewportBrushCapture] for [captured] with all vertices unlocked. */
internal fun brushCaptureOf(captured: EditGeometryCapture): ViewportBrushCapture = ViewportBrushCapture(captured, textures = null) { null }

/** Returns the gizmo rig with non-uniform default forms on the quad and triangle. */
private fun unevenDefaultsModel(): PuppetModel {
	val rig = gizmoRigModel()
	val defaults = mapOf(RIG_QUAD to floatArrayOf(0f, 0f, 30f, 0f, 20f, 20f, 0f, 8f), RIG_OTHER to floatArrayOf(40f, 0f, 45f, 0f, 40f, 20f))

	return rig.copy(
		drawables =
			rig.drawables.map { drawable ->
				val mesh = assertNotNull(drawable.mesh)
				val default = defaults[drawable.id] ?: return@map drawable
				drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, mesh.looseEdges, default))
			},
	)
}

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
 * Returns the lattice rig with 2x2 body and guide warps whose middle rows are bent so interior points differ from their
 * neighbor average.
 */
private fun bentLatticeModel(): PuppetModel {
	val rig = latticeRigModel()

	return rig.copy(
		deformers =
			rig.deformers.map { deformer ->
				val warp = (deformer as? Deformer.Warp)?.takeIf { warp -> warp.id == LATTICE_RIG_BODY || warp.id == LATTICE_RIG_GUIDE } ?: return@map deformer
				val grid = assertNotNull(warp.geometryGrid)
				val cells = grid.cells.map { cell -> KeyformCell(cell.coordinate, WarpLatticeForm(latticeOver(cell.form.controlPoints, bend = MIDDLE_ROW_BEND))) }
				val default = WarpLatticeForm(latticeOver(grid.cells.first().form.controlPoints, middleColumn = 0.7f, middleRow = 0.35f))
				warp.copy(rows = 2, columns = 2, geometryGrid = KeyformGrid(grid.axes, cells), defaultLattice = default)
			},
	)
}

/**
 * Builds the nine control points of a 2x2 lattice spanning [corners], placing the middle column and row at
 * [middleColumn] and [middleRow] and offsetting the middle row vertically by [bend].
 */
private fun latticeOver(corners: FloatArray, middleColumn: Float = 0.5f, middleRow: Float = 0.5f, bend: Float = 0f): FloatArray =
	FloatArray(18) { slot ->
		val column = slot / 2 % 3
		val row = slot / 2 / 3

		if (slot % 2 == 0) {
			corners[0] + (corners[2] - corners[0]) * floatArrayOf(0f, middleColumn, 1f)[column]
		} else {
			corners[1] + (corners[5] - corners[1]) * floatArrayOf(0f, middleRow, 1f)[row] + if (row == 1) bend else 0f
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