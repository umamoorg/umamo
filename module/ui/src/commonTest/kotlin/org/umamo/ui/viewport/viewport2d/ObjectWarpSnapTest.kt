package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SnapKind
import org.umamo.edit.change.DeformerChange
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Object-mode Shift+S over warps: a warp snaps as a whole by its lattice's centroid, the warp inside it
 * following, as one "Move Objects" step, and the cursor snaps read a warp's centroid like a drawable's.  A selected
 * warp inside a selected warp is sent to a target of its own, and only Keep Offset leaves it to be carried.
 *
 * The lattice rig's body warp spans world x 0..40 and z -40..0, so its centroid is (20, -20).
 */
class ObjectWarpSnapTest {
	/**
	 * A warp's rest lattice in world space.
	 *
	 * @param PuppetModel model  The model.
	 * @param DeformerId  warpId The warp.
	 * @return FloatArray The world points.
	 */
	private fun restWorld(model: PuppetModel, warpId: DeformerId): FloatArray = assertNotNull(warpLatticeAt(model, emptyMap(), warpId)).world

	/**
	 * The mean of a lattice's points.
	 *
	 * @param FloatArray world The world points.
	 * @return Pair<Float, Float> The centroid.
	 */
	private fun centroid(world: FloatArray): Pair<Float, Float> {
		val count = world.size / 2

		return (0 until count).sumOf { pointIndex -> world[pointIndex * 2].toDouble() }.toFloat() / count to
			(0 until count).sumOf { pointIndex -> world[pointIndex * 2 + 1].toDouble() }.toFloat() / count
	}

	@Test
	fun aWarpSnapsToTheCursorAsAWhole() {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		val headBefore = restWorld(session.model.value, LATTICE_RIG_HEAD)
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		val (centerX, centerZ) = centroid(restWorld(session.model.value, LATTICE_RIG_BODY))
		assertEquals(100f, centerX, 1e-3f, "the lattice's centroid is on the cursor")
		assertEquals(-100f, centerZ, 1e-3f)
		assertEquals(headBefore[0] + 80f, restWorld(session.model.value, LATTICE_RIG_HEAD)[0], 1e-3f, "the warp inside followed")
		assertEquals("change.object.move", session.historyView.value.steps.last().labelKey)
	}

	@Test
	fun theCursorSnapsReadAWarpsCentroid() {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))

		handleObjectSnapRequest(session, SnapKind.CursorToSelected, 1f)

		val cursor = assertNotNull(session.cursor2d.value)
		assertEquals(20f, cursor.worldX, 1e-3f)
		assertEquals(-20f, cursor.worldZ, 1e-3f)
	}

	/** Object mode draws a warp's pending lattice, so the cursor snaps read the lattice as drawn, not as keyed. */
	@Test
	fun theCursorSnapsReadAPendingLatticeAsTheViewportDrawsIt() {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		val shifted = WarpLatticeForm(floatArrayOf(10f, 0f, 50f, 0f, 10f, 40f, 50f, 40f))
		session.commitPendingDeformerForms(DeformerChange.PoseLattice(listOf(LATTICE_RIG_BODY), ElementEditKind.Grab), DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_BODY to shifted)))

		handleObjectSnapRequest(session, SnapKind.CursorToSelected, 1f)

		val cursor = assertNotNull(session.cursor2d.value)
		assertEquals(30f, cursor.worldX, 1e-3f, "the pending lattice sits 10 to the right of the keyed one")
		assertEquals(-20f, cursor.worldZ, 1e-3f)
	}

	/**
	 * A selection snap moves the warp's keys, so the keyed warp is what lands on the target.  A lattice held unkeyed at
	 * the defaults stood in for keys that have now moved, and is dropped.
	 */
	@Test
	fun aWarpHoldingAnUnkeyedLatticeStillLandsOnTheCursor() {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		val shifted = WarpLatticeForm(floatArrayOf(10f, 0f, 50f, 0f, 10f, 40f, 50f, 40f))
		session.commitPendingDeformerForms(DeformerChange.PoseLattice(listOf(LATTICE_RIG_BODY), ElementEditKind.Grab), DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_BODY to shifted)))
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		assertTrue(session.pendingDeformerForms.value.isEmpty, "the held lattice went with the keys it stood in for")
		val (centerX, centerZ) = centroid(restWorld(session.model.value, LATTICE_RIG_BODY))
		assertEquals(100f, centerX, 1e-3f, "and the warp is on the cursor")
		assertEquals(-100f, centerZ, 1e-3f)
	}

	private val body = SelectionTarget.Deformer(LATTICE_RIG_BODY)
	private val head = SelectionTarget.Deformer(LATTICE_RIG_HEAD)

	private fun assertCentroidAt(expected: Pair<Float, Float>, model: PuppetModel, warpId: DeformerId, message: String) {
		val (centerX, centerZ) = centroid(restWorld(model, warpId))
		assertEquals(expected.first, centerX, 1e-3f, "$message: $warpId's centroid x")
		assertEquals(expected.second, centerZ, 1e-3f, "$message: $warpId's centroid z")
	}

	/**
	 * A session whose inner warp has been moved off the outer warp's center, to (29, -14): it starts centered there,
	 * where being carried and being sent would look the same.
	 *
	 * @return EditorSession The session, in Object mode with the inner warp selected.
	 */
	private fun sessionWithTheInnerWarpOffCenter(): EditorSession {
		val session = latticeRigSession(listOf(head))
		session.setCursor2d(29f, -14f)
		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)
		assertCentroidAt(29f to -14f, session.model.value, LATTICE_RIG_HEAD, "the fixture's inner warp, moved off the center")

		return session
	}

	/** Cursor to Selected reads every selected item, a warp inside a selected warp included. */
	@Test
	fun cursorToSelectedReadsAWarpInsideASelectedWarpToo() {
		val session = sessionWithTheInnerWarpOffCenter()
		session.setSelection(Selection(setOf(body, head), body))

		handleObjectSnapRequest(session, SnapKind.CursorToSelected, 1f)

		val cursor = assertNotNull(session.cursor2d.value)
		assertEquals(24.5f, cursor.worldX, 1e-3f, "halfway between the outer warp's center at 20 and the inner one's at 29")
		assertEquals(-17f, cursor.worldZ, 1e-3f, "and between -20 and -14")
	}

	/** A selected warp inside a selected warp is sent to the cursor as the outer one is: both centroids land on it. */
	@Test
	fun aWarpInsideASelectedWarpLandsOnTheCursorToo() {
		val session = sessionWithTheInnerWarpOffCenter()
		session.setSelection(Selection(setOf(body, head), head))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		assertCentroidAt(100f to -100f, session.model.value, LATTICE_RIG_BODY, "to the cursor")
		assertCentroidAt(100f to -100f, session.model.value, LATTICE_RIG_HEAD, "to the cursor")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "in one undo step")
		assertEquals("change.object.move", session.historyView.value.steps.last().labelKey)

		session.undo()
		assertSame(before, session.model.value)
	}

	/** Every other selected item comes to the active one's center, an item inside the active one included, and the active one stays. */
	@Test
	fun aWarpInsideTheActiveWarpComesToItsCenter() {
		val session = sessionWithTheInnerWarpOffCenter()
		val bodyBefore = session.model.value.deformerById[LATTICE_RIG_BODY]
		session.setSelection(Selection(setOf(head, body), body))

		handleObjectSnapRequest(session, SnapKind.SelectionToActive, 1f)

		assertCentroidAt(20f to -20f, session.model.value, LATTICE_RIG_HEAD, "the inner warp comes to the active outer one")
		assertSame(bodyBefore, session.model.value.deformerById[LATTICE_RIG_BODY], "which is not written")
	}

	/** Keep Offset moves the selection as one piece: the outer warp is written, and the warp inside it is carried. */
	@Test
	fun keepOffsetCarriesTheWarpInsideASelectedWarp() {
		val session = latticeRigSession(listOf(body, head))
		val headBefore = session.model.value.deformerById[LATTICE_RIG_HEAD]
		val headWorldBefore = centroid(restWorld(session.model.value, LATTICE_RIG_HEAD))
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursorOffset, 1f)

		assertCentroidAt(100f to -100f, session.model.value, LATTICE_RIG_BODY, "the warp that moves on its own goes to the cursor")
		assertCentroidAt((headWorldBefore.first + 80f) to (headWorldBefore.second - 80f), session.model.value, LATTICE_RIG_HEAD, "and the warp inside keeps its offset")
		assertSame(headBefore, session.model.value.deformerById[LATTICE_RIG_HEAD], "without being written")
	}

	/**
	 * Art sent to a target of its own is written through everything above it, so an unkeyed pose on an unselected
	 * warp between it and the selected warp refuses the snap.  Keep Offset writes the outer warp alone and carries the
	 * art, pose and all, so it still runs.
	 */
	@Test
	fun artUnderAnUnselectedWarpsUnkeyedPoseRefusesASnapThatWouldWriteIt() {
		val inner = DrawableId("inner")
		val innerArt =
			Drawable(
				id = inner,
				name = "inner",
				parentDeformerId = LATTICE_RIG_HEAD,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh(FloatArray(8), floatArrayOf(0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f), FloatArray(8), intArrayOf(0, 1, 2, 0, 2, 3)),
				geometryGrid = null,
			)
		val rig = latticeRigModel()
		val session = EditorSession(rig.copy(drawables = rig.drawables + innerArt, rootChildren = rig.rootChildren + OrgChild.Drawable(inner)))
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(inner), body), body))
		val shifted = WarpLatticeForm(floatArrayOf(0.3f, 0.25f, 0.8f, 0.25f, 0.3f, 0.75f, 0.8f, 0.75f))
		session.commitPendingDeformerForms(DeformerChange.PoseLattice(listOf(LATTICE_RIG_HEAD), ElementEditKind.Grab), DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_HEAD to shifted)))
		val modelBefore = session.model.value
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		assertSame(modelBefore, session.model.value, "nothing is written through the unkeyed pose")
		assertEquals("notice.transform.underUnkeyedPose", session.notice.value?.messageKey)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursorOffset, 1f)

		assertTrue(modelBefore.deformerById[LATTICE_RIG_BODY] !== session.model.value.deformerById[LATTICE_RIG_BODY], "Keep Offset moves the outer warp")
		assertSame(modelBefore.drawables.single { drawable -> drawable.id == inner }, session.model.value.drawables.single { drawable -> drawable.id == inner }, "and leaves the art as it was, carried")
	}
}