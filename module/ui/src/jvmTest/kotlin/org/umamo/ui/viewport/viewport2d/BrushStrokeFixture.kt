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
 * What a brush stroke can be made over, for the cases that hold for every kind of owner: meshes, lattices at rest, and
 * posed lattices.  Each kind has two owners in reach of its press, the nearer one less than nine units away and the other
 * twelve.  Every owner's default form has other proportions than the owner, so that each of Relax's methods does something
 * of its own.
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

/** What a brush takes for the [captured] owners, every point free to move. */
internal fun brushMeshesOf(captured: EditGeometryCapture): List<BrushMesh> =
	captured.geometries.map { owner -> BrushMesh(owner.worldPosed, owner.topology) { relaxFollowedShape(captured.model, owner.worldGeometry, captured.stage, textures = null) } }

/** What a stroke over the [captured] owners is pressed over, every point free to move. */
internal fun brushCaptureOf(captured: EditGeometryCapture): ViewportBrushCapture = ViewportBrushCapture(captured, textures = null) { null }

/** The gizmo rig with the quad's and the triangle's default forms uneven. */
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
				val cells = grid.cells.map { cell -> KeyformCell(cell.coordinate, WarpLatticeForm(latticeOver(cell.form.controlPoints, bend = MIDDLE_ROW_BEND))) }
				val default = WarpLatticeForm(latticeOver(grid.cells.first().form.controlPoints, middleColumn = 0.7f, middleRow = 0.35f))
				warp.copy(rows = 2, columns = 2, geometryGrid = KeyformGrid(grid.axes, cells), defaultLattice = default)
			},
	)
}

/**
 * The nine points of a two by two lattice over the upright rectangle [corners] spans, with its middle column and row at
 * [middleColumn] and [middleRow] of the way across and its middle row a further [bend] down.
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