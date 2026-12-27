package org.umamo.ui.transform

import org.umamo.runtime.model.DeformerId
import org.umamo.ui.transform.StructureTestRig.arm
import org.umamo.ui.transform.StructureTestRig.assertStayed
import org.umamo.ui.transform.StructureTestRig.cage
import org.umamo.ui.transform.StructureTestRig.cuff
import org.umamo.ui.transform.StructureTestRig.deformer
import org.umamo.ui.transform.StructureTestRig.hand
import org.umamo.ui.transform.StructureTestRig.sessionSelecting
import org.umamo.ui.transform.StructureTestRig.spin
import org.umamo.ui.transform.StructureTestRig.swung
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Pins the Outliner's drop and its row delete over bones, the paths a warp already took: a bone re-nested into a warp,
 * a warp into a bone, a bone into a bone, and a bone out to the root each rest where they rested with everything they
 * carry, and a deleted bone leaves its art, its bone, and its warp in place under the parent it had.
 */
class BoneStructureTest {
	/**
	 * Re-nests [moved] under [newParent] as an Outliner drop does, and asserts [names] rest where they rested.
	 *
	 * @param DeformerId   moved     The deformer dropped.
	 * @param DeformerId?  newParent The deformer it is dropped into, or null for the root.
	 * @param List<String> names     What must not move.
	 */
	private fun assertDropKeepsInPlace(moved: DeformerId, newParent: DeformerId?, names: List<String>) {
		val session = sessionSelecting(deformer(moved))
		val before = session.model.value

		session.moveDeformerKeepingRest(moved, newParent, beforeId = null)

		assertEquals(newParent, session.model.value.deformerById[moved]?.parent, "$moved is under $newParent")
		assertNull(session.notice.value, "everything could be kept in place: ${session.notice.value?.messageKey}")
		assertStayed(before, session.model.value, names)
		assertEquals("change.deformer.move", session.historyView.value.steps.last().labelKey)
	}

	@Test
	fun aBoneDroppedIntoAWarpRestsWhereItDidWithWhatItCarries() {
		assertDropKeepsInPlace(arm, cage, listOf("arm", "sleeve", "hand", "palm", "cuff", "lace"))
	}

	@Test
	fun aWarpDroppedIntoABoneRestsWhereItDidWithWhatItCarries() {
		assertDropKeepsInPlace(cage, arm, listOf("cage", "caged", "spin", "spun"))
	}

	@Test
	fun aBoneDroppedIntoABoneRestsWhereItDidWithWhatItCarries() {
		assertDropKeepsInPlace(spin, hand, listOf("spin", "spun"))
	}

	@Test
	fun aBoneDroppedOutToTheRootRestsWhereItDidWithWhatItCarries() {
		assertDropKeepsInPlace(hand, null, listOf("hand", "palm"))
		assertDropKeepsInPlace(spin, null, listOf("spin", "spun"))
	}

	/** A keyed bone taken out of the warp it was keyed in keeps its keyed motion where the warp does not bend it. */
	@Test
	fun aKeyedBoneKeepsItsPlaceAtItsOtherKeyToo() {
		val session = sessionSelecting(deformer(spin))
		val before = session.model.value

		session.moveDeformerKeepingRest(spin, null, beforeId = null)

		assertStayed(before, session.model.value, listOf("spin", "spun"), swung)
	}

	@Test
	fun aBoneDeletedFromItsOutlinerRowLeavesItsArtItsBoneAndItsWarpInPlace() {
		val session = sessionSelecting(deformer(arm))
		val before = session.model.value

		session.deleteTargetKeepingRest(deformer(arm), cascade = false)

		val after = session.model.value
		assertNull(after.deformerById[arm])
		assertNull(after.deformerById[hand]?.parent)
		assertNull(after.deformerById[cuff]?.parent)
		assertNull(session.notice.value, "everything could be kept in place: ${session.notice.value?.messageKey}")
		assertStayed(before, after, listOf("sleeve", "hand", "palm", "cuff", "lace"))
		assertEquals("change.deformer.delete", session.historyView.value.steps.last().labelKey)
	}
}