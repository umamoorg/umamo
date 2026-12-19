package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.toggleSelectable
import org.umamo.render.pick.PickCandidate
import org.umamo.ui.viewport.StubPuppetViewportService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins what the whole-object picks keep of what is under the pointer ([viewportSelectionAnchors],
 * [viewportTopmostTarget], [clickableDeformerUnder], [selectableDeformerUnder]): every kind in Object mode, a
 * deformer ahead of the art; the bones alone while bones are posed, a lattice and the art passed over; and what
 * cannot be selected never.
 */
class BonePickRulesTest {
	private val areaId = "area"
	private val point = Offset(200f, 150f)
	private val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
	private val head = SelectionTarget.Deformer(LATTICE_RIG_HEAD)
	private val art = SelectionTarget.Drawable(LATTICE_RIG_ART)

	/**
	 * A stub answering every pick with a lattice, then the bone, over the art, and every region with all three.
	 *
	 * @return StubPuppetViewportService The stub.
	 */
	private fun service(): StubPuppetViewportService {
		val stub = StubPuppetViewportService()
		stub.deformerStackByArea[areaId] = listOf(LATTICE_RIG_HEAD, LATTICE_RIG_TURN)
		stub.stackByArea[areaId] = listOf(PickCandidate(LATTICE_RIG_ART, 0f, 0f))
		stub.deformerCentersByArea[areaId] = mapOf(LATTICE_RIG_HEAD to floatArrayOf(1f, 2f), LATTICE_RIG_TURN to floatArrayOf(3f, 4f))
		stub.centroids[LATTICE_RIG_ART] = floatArrayOf(5f, 6f)

		return stub
	}

	/**
	 * The lattice rig with its bone selected, in Pose mode, where bones are posed and no lattice is.
	 *
	 * @return EditorSession The session.
	 */
	private fun bonePosingSession(): EditorSession {
		val session = latticeRigSession(listOf(turn))
		session.setMode(EditorMode.Pose)
		assertTrue(session.meshSelection.value.owners.isEmpty())

		return session
	}

	@Test
	fun objectModeTakesEveryKindADeformerAheadOfTheArt() {
		val session = latticeRigSession()
		val stub = service()

		assertEquals(listOf<SelectionTarget>(head, turn, art), viewportSelectionAnchors(stub, areaId, session).keys.toList(), "the deformers first")
		assertEquals(head, viewportTopmostTarget(stub, areaId, point, session), "the best deformer under the pointer")
		assertEquals(LATTICE_RIG_HEAD, clickableDeformerUnder(stub, areaId, point, session))

		stub.deformerStackByArea[areaId] = emptyList()
		assertEquals(art, viewportTopmostTarget(stub, areaId, point, session), "with no deformer there, the art")
	}

	@Test
	fun whileBonesArePosedOnlyBonesAreTaken() {
		val session = bonePosingSession()
		val stub = service()

		assertEquals(listOf<SelectionTarget>(turn), viewportSelectionAnchors(stub, areaId, session).keys.toList(), "a region takes neither the lattice nor the art")
		assertEquals(turn, viewportTopmostTarget(stub, areaId, point, session), "the lattice above the bone is passed over")
		assertEquals(LATTICE_RIG_TURN, clickableDeformerUnder(stub, areaId, point, session))

		stub.deformerStackByArea[areaId] = listOf(LATTICE_RIG_HEAD)
		assertNull(viewportTopmostTarget(stub, areaId, point, session), "a lattice and art alone are an empty click")
		assertNull(clickableDeformerUnder(stub, areaId, point, session))
	}

	@Test
	fun whatAltQTakesIsAnySelectableDeformerWhateverTheMode() {
		val session = bonePosingSession()
		val stub = service()

		assertEquals(LATTICE_RIG_HEAD, selectableDeformerUnder(stub, areaId, point, session.model.value), "the lattice a click passes over is what the switch opens")
	}

	@Test
	fun aLockedBoneIsPassedOverByEveryRule() {
		val session = latticeRigSession()
		session.toggleSelectable(turn)
		val stub = service()
		stub.deformerStackByArea[areaId] = listOf(LATTICE_RIG_TURN, LATTICE_RIG_HEAD)

		assertEquals(LATTICE_RIG_HEAD, clickableDeformerUnder(stub, areaId, point, session))
		assertEquals(LATTICE_RIG_HEAD, selectableDeformerUnder(stub, areaId, point, session.model.value))

		session.setSelection(Selection(setOf(turn), turn))
		session.setMode(EditorMode.Pose)
		assertNull(clickableDeformerUnder(stub, areaId, point, session), "locked, the only bone there is not a click's to take")
	}

	@Test
	fun theAltStackListsDeformersBestFirstThenTheArt() {
		val stack = viewportPickStack(service(), areaId, point).map { candidate -> candidate.target }

		assertEquals(listOf(head, turn, art), stack)
	}
}