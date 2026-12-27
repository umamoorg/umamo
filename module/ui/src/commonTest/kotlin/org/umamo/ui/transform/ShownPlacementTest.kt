package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_GUIDE
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_HEAD
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_HELD_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_PARAMETER
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TIP
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigModel
import org.umamo.ui.viewport.viewport2d.latticeRigModelWithBoneChain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what the Transform rows measure at: an item sits where the forms shown in place of its deformers' keys put
 * it, an unkeyed pose the session holds and a gesture's preview alike; a pose held over an item stops the rows
 * writing it, where a gesture's preview and a warp's own held lattice do not; and the session's own placement is
 * the rest pose with no forms while Edit mode pins the pose.
 *
 * The rig's root bone has its pivot on the world origin; its art is a quad over x 0..5, centered on 2.5.  The body
 * warp spans world x 0..40 with the head warp inside it, both centered on 20.
 */
class ShownPlacementTest {
	/** The root bone's pivot 8 to the right of its keys, with their turn and size. */
	private val moved = DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(8f, 0f, 0f, 1f)))

	/** The body warp's lattice 10 to the right of its keys. */
	private val shifted = DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_BODY to WarpLatticeForm(floatArrayOf(10f, 0f, 50f, 0f, 10f, 40f, 50f, 40f))))

	@Test
	fun aHeldFormMovesWhatIsUnderItAndStopsTheRowsWritingIt() {
		val model = latticeRigModelWithBoneChain()
		val keyed = assertNotNull(drawableWorldTransform(model, ShownPlacement(emptyMap()), LATTICE_RIG_HELD_ART, EditorMode.Object))
		assertEquals(2.5f, keyed.bounds.centerX, 1e-4f, "precondition: where the keys put the art")
		assertTrue(keyed.editable)

		val held = ShownPlacement(emptyMap(), heldForms = moved)
		val posed = assertNotNull(drawableWorldTransform(model, held, LATTICE_RIG_HELD_ART, EditorMode.Object))
		assertEquals(10.5f, posed.bounds.centerX, 1e-4f, "the art sits where the unkeyed pose puts it")
		assertFalse(posed.editable, "and a write through that pose is refused")
		assertTrue(assertNotNull(drawableWorldTransform(model, held, LATTICE_RIG_ART, EditorMode.Object)).editable, "art under no deformer is not posed by it")
	}

	@Test
	fun aGesturesPreviewMovesTheNumbersAndStopsNoWrite() {
		val model = latticeRigModelWithBoneChain()
		val previewing = ShownPlacement(emptyMap(), previewForms = moved)
		val shown = assertNotNull(drawableWorldTransform(model, previewing, LATTICE_RIG_HELD_ART, EditorMode.Object))

		assertEquals(10.5f, shown.bounds.centerX, 1e-4f, "the art follows the drag")
		assertTrue(shown.editable, "the preview is the write in progress, not a pose held over the art")
		assertFalse(previewing.posesUnder(model, LATTICE_RIG_TURN))
	}

	@Test
	fun aGesturesFormWinsOverAHeldOne() {
		val dragged = DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(3f, 0f, 0f, 1f)))
		val shown = ShownPlacement(emptyMap(), heldForms = moved, previewForms = dragged)

		assertEquals(3f, shown.forms.pivots.getValue(LATTICE_RIG_TURN).originX)
		assertEquals(8f, shown.heldForms.pivots.getValue(LATTICE_RIG_TURN).originX, "the held form is kept as it is")
	}

	@Test
	fun whatRidesAPosedBoneIsPosedAndWhatSitsBesideItIsNot() {
		val model = latticeRigModelWithBoneChain()
		val held = ShownPlacement(emptyMap(), heldForms = moved)

		assertTrue(held.posesUnder(model, LATTICE_RIG_TURN))
		assertTrue(held.posesUnder(model, LATTICE_RIG_TIP), "the bone on its tail rides it")
		assertFalse(held.posesUnder(model, LATTICE_RIG_BODY), "a warp beside it does not")
		assertFalse(held.posesUnder(model, null), "nor does anything under no deformer")
	}

	@Test
	fun aWarpsOwnHeldLatticeLeavesItsRowsWritableAndOneAboveItDoesNot() {
		val model = latticeRigModel()
		val held = ShownPlacement(emptyMap(), heldForms = shifted)
		val body = assertNotNull(warpWorldTransform(model, held, LATTICE_RIG_BODY, EditorMode.Object))
		assertEquals(30f, body.bounds.centerX, 1e-4f, "the warp shows its unkeyed lattice")
		assertTrue(body.editable, "a write moves its keys and gives the pose up")

		val head = assertNotNull(warpWorldTransform(model, held, LATTICE_RIG_HEAD, EditorMode.Object))
		assertEquals(30f, head.bounds.centerX, 1e-3f, "the warp inside it rides the pose")
		assertFalse(head.editable, "and is posed by it")
		assertTrue(assertNotNull(warpWorldTransform(model, held, LATTICE_RIG_GUIDE, EditorMode.Object)).editable, "a warp beside it is not")
	}

	@Test
	fun aPartsBoundsFollowTheFormsOverWhatItHolds() {
		val rig = latticeRigModelWithBoneChain()
		val limb = PartId("limb")
		val model = rig.copy(parts = rig.parts + Part(limb, "Limb", listOf(OrgChild.Drawable(LATTICE_RIG_HELD_ART))))

		assertEquals(2.5f, assertNotNull(partWorldBounds(model, ShownPlacement(emptyMap()), limb)).centerX, 1e-4f, "precondition: where the keys put it")
		assertEquals(10.5f, assertNotNull(partWorldBounds(model, ShownPlacement(emptyMap(), heldForms = moved), limb)).centerX, 1e-4f)
	}

	@Test
	fun aRowWriteIsRefusedThroughAHeldPoseAndLandsWithoutOne() {
		val session = EditorSession(latticeRigModelWithBoneChain())
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Grab), moved)
		val before = session.model.value

		assertNull(session.setDrawableWorldCenter(LATTICE_RIG_HELD_ART, 50f, 50f))
		assertNull(session.previewDrawableWorldCenter(LATTICE_RIG_HELD_ART, 50f, 50f))
		assertSame(before, session.model.value, "nothing is written through the unkeyed pose")
		assertNotNull(session.setDrawableWorldCenter(LATTICE_RIG_ART, 50f, 50f), "art under no deformer still moves")
		assertNotNull(EditorSession(latticeRigModelWithBoneChain()).setDrawableWorldCenter(LATTICE_RIG_HELD_ART, 50f, 50f), "and with no pose held the art under the bone does")
	}

	@Test
	fun aWarpsRowWriteGivesItsOwnHeldLatticeUp() {
		val session = EditorSession(latticeRigModel())
		session.commitPendingDeformerForms(DeformerChange.PoseLattice(listOf(LATTICE_RIG_BODY), ElementEditKind.Grab), shifted)
		assertEquals(30f, assertNotNull(warpWorldTransform(session.model.value, session.shownPlacement(), LATTICE_RIG_BODY, session.mode.value)).bounds.centerX, 1e-4f, "precondition: the row shows the held lattice")

		assertNotNull(session.setWarpWorldCenter(LATTICE_RIG_BODY, 100f, -20f))

		assertTrue(session.pendingDeformerForms.value.isEmpty, "the keys the pose stood in for have moved")
		assertEquals(100f, assertNotNull(warpWorldTransform(session.model.value, session.shownPlacement(), LATTICE_RIG_BODY, session.mode.value)).bounds.centerX, 1e-3f, "and the row shows what was typed")
	}

	/**
	 * A scrub of a warp's row shows the moved lattice in place of the warp's keys, so it shows over an unkeyed lattice
	 * the warp holds itself, exactly where the commit lands once the move has given that lattice up.
	 */
	@Test
	fun aWarpsRowScrubShowsOverTheLatticeItHolds() {
		val session = EditorSession(latticeRigModel())
		session.commitPendingDeformerForms(DeformerChange.PoseLattice(listOf(LATTICE_RIG_BODY), ElementEditKind.Grab), shifted)

		val moved = assertNotNull(session.previewWarpWorldCenter(LATTICE_RIG_BODY, 100f, -20f))
		val scrubbed = ShownPlacement(emptyMap(), heldForms = session.pendingDeformerForms.value, previewForms = moved)
		val shownBounds = assertNotNull(warpWorldTransform(session.model.value, scrubbed, LATTICE_RIG_BODY, EditorMode.Object)).bounds
		assertEquals(100f, shownBounds.centerX, 1e-3f, "the scrub's frame lies over the held lattice")
		assertEquals(-20f, shownBounds.centerY, 1e-3f)

		val resized = assertNotNull(session.previewWarpWorldSize(LATTICE_RIG_BODY, 80f, 20f))
		val resizedBounds = assertNotNull(warpWorldTransform(session.model.value, ShownPlacement(emptyMap(), heldForms = session.pendingDeformerForms.value, previewForms = resized), LATTICE_RIG_BODY, EditorMode.Object)).bounds
		assertEquals(80f, resizedBounds.width, 1e-3f)
		assertEquals(20f, resizedBounds.height, 1e-3f)

		assertNull(session.previewWarpWorldCenter(LATTICE_RIG_BODY, 20f, -20f), "where its keys already put it, there is nothing to show")
		assertFalse(session.pendingDeformerForms.value.isEmpty, "and a preview writes nothing")
	}

	@Test
	fun theSessionsPlacementIsRestWithNoFormsWhileEditModePinsThePose() {
		val session = EditorSession(latticeRigModelWithBoneChain(), initialPose = mapOf(LATTICE_RIG_PARAMETER to 1f))
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Grab), moved)
		assertEquals(1f, session.shownPlacement().pose[LATTICE_RIG_PARAMETER])
		assertEquals(moved, session.shownPlacement().heldForms)

		val art = SelectionTarget.Drawable(LATTICE_RIG_ART)
		session.setSelection(Selection(setOf(art), art))
		session.setMode(EditorMode.Edit)
		assertEquals(EditorMode.Edit, session.mode.value)

		assertEquals(0f, session.shownPlacement().pose[LATTICE_RIG_PARAMETER], "Edit mode shows the rig at rest")
		assertTrue(session.shownPlacement().heldForms.isEmpty, "with no unkeyed pose over it")
	}
}