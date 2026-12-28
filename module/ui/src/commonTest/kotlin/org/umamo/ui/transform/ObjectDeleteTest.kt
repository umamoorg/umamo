package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.deletionTargets
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.transform.StructureTestRig.arm
import org.umamo.ui.transform.StructureTestRig.assertStayed
import org.umamo.ui.transform.StructureTestRig.cage
import org.umamo.ui.transform.StructureTestRig.cuff
import org.umamo.ui.transform.StructureTestRig.deformer
import org.umamo.ui.transform.StructureTestRig.drawable
import org.umamo.ui.transform.StructureTestRig.hand
import org.umamo.ui.transform.StructureTestRig.partId
import org.umamo.ui.transform.StructureTestRig.sessionSelecting
import org.umamo.ui.transform.StructureTestRig.spin
import org.umamo.ui.transform.StructureTestRig.swung
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Delete over the object selection: every selected drawable goes, every selected warp and bone is unwrapped with
 * what it carried resting where it rested under the parent it falls to, a parent and its child deleted together leave
 * the survivors in place and count only them when one cannot be kept, a selected part is left alone, the step is one,
 * and nothing deleted stays selected - from the command and from an Outliner row's delete alike.  Only Object mode
 * deletes.
 */
class ObjectDeleteTest {
	private val outer = DeformerId("outer")
	private val inner = DeformerId("inner")
	private val nested = DrawableId("nested")

	@Test
	fun aDeletedBoneLeavesItsArtItsBoneAndItsWarpWhereTheyRested() {
		val session = sessionSelecting(deformer(arm))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		assertTrue(session.deleteSelectionKeepingRest())

		val after = session.model.value
		assertNull(after.deformerById[arm], "the bone is gone")
		assertNull(after.deformerById[hand]?.parent, "the bone it carried falls to the root")
		assertNull(after.deformerById[cuff]?.parent, "and so does the warp")
		assertNull(after.drawables.first { candidate -> candidate.id == DrawableId("sleeve") }.parentDeformerId, "and its art")
		assertStayed(before, after, listOf("sleeve", "palm", "lace", "hand", "cuff"))
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.object.delete", session.historyView.value.steps.last().labelKey)
		assertTrue(session.selection.value.isEmpty, "nothing deleted stays selected")
		assertNull(session.notice.value, "everything could be kept in place")

		session.undo()
		assertSame(before, session.model.value, "undo brings the bone back")
		assertEquals(deformer(arm), session.selection.value.active, "selected, as it was")
	}

	/** The bone on a deleted bone is deleted with it: what that one carried is measured through both, and kept. */
	@Test
	fun aParentAndItsChildDeletedTogetherLeaveTheSurvivorsInPlace() {
		val session = sessionSelecting(deformer(hand), deformer(arm))
		val before = session.model.value

		assertTrue(session.deleteSelectionKeepingRest())

		val after = session.model.value
		assertTrue(after.deformerById[arm] == null && after.deformerById[hand] == null)
		assertNull(after.drawables.first { candidate -> candidate.id == DrawableId("palm") }.parentDeformerId, "the art two bones down falls to the root")
		assertStayed(before, after, listOf("sleeve", "palm", "lace", "cuff"))
		assertEquals(1, session.historyView.value.steps.count { step -> step.labelKey == "change.object.delete" }, "as one step")
	}

	/**
	 * The rig with two more warps, one inside the other and neither a rectangle, under [under], and art in the inner
	 * one.
	 *
	 * @param DeformerId?    under The parent of the outer warp, or null for the root.
	 * @param List<Deformer> ahead Deformers to list before the two.
	 * @return PuppetModel The model.
	 */
	private fun rigWithNestedWarps(under: DeformerId?, ahead: List<Deformer> = emptyList()): PuppetModel {
		val rig = StructureTestRig.model()
		val nestedArt =
			Drawable(
				id = nested,
				name = "nested",
				parentDeformerId = inner,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh(FloatArray(6), floatArrayOf(0.5f, 0.05f, 0.9f, 0.5f, 0.1f, 0.6f), FloatArray(6), intArrayOf(0, 1, 2)),
				geometryGrid = null,
			)

		return rig.copy(
			// The outer warp is listed before the inner one, so the list's own order is parent first.
			deformers =
				rig.deformers + ahead +
					Deformer.Warp(outer, "outer", under, partId, 1, 1, true, lattice(floatArrayOf(300f, 600f, 500f, 600f, 300f, 780f, 560f, 790f))) +
					Deformer.Warp(inner, "inner", outer, partId, 1, 1, true, lattice(floatArrayOf(0.3f, 0.2f, 0.8f, 0.3f, 0.2f, 0.7f, 0.7f, 0.8f))),
			drawables = rig.drawables + nestedArt,
			parts = rig.parts.map { part -> part.copy(children = part.children + OrgChild.Drawable(nested)) },
		)
	}

	private fun lattice(corners: FloatArray): KeyformGrid<WarpLatticeForm> = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(corners))))

	/** Two warps deleted together, one inside the other and neither a rectangle: the art in the inner one rests where it did. */
	@Test
	fun artUnderTwoDeletedWarpsRestsWhereItDid() {
		val model = rigWithNestedWarps(under = null)
		val session = EditorSession(model).apply { setSelection(Selection(setOf(deformer(outer), deformer(inner)), deformer(inner))) }
		val rested = assertNotNull(captureDrawableWorld(model, emptyMap(), nested)).world

		assertTrue(session.deleteSelectionKeepingRest())

		val after = session.model.value
		assertTrue(after.deformerById[outer] == null && after.deformerById[inner] == null, "both warps are gone")
		assertNull(after.drawables.first { candidate -> candidate.id == nested }.parentDeformerId, "the art falls to the root")
		assertNull(session.notice.value, "kept in place")
		val rests = assertNotNull(captureDrawableWorld(after, emptyMap(), nested)).world

		for (componentIndex in rested.indices) {
			assertTrue(abs(rested[componentIndex] - rests[componentIndex]) <= 0.01f, "component $componentIndex moved from ${rested[componentIndex]} to ${rests[componentIndex]}")
		}
	}

	/**
	 * Only what stays is re-expressed, so only what stays is counted when something cannot be kept.  The two warps sit
	 * in one whose points are all the same point, which nothing can be placed in: the art that falls to it is named,
	 * alone, and the deleted warp it was in is not counted beside it.
	 */
	@Test
	fun whatCannotBeKeptIsCountedAmongWhatStaysAlone() {
		val flat = DeformerId("flat")
		val model = rigWithNestedWarps(under = flat, ahead = listOf(Deformer.Warp(flat, "flat", null, partId, 1, 1, true, lattice(FloatArray(8) { 400f }))))
		val session = EditorSession(model).apply { setSelection(Selection(setOf(deformer(outer), deformer(inner)), deformer(inner))) }

		assertTrue(session.deleteSelectionKeepingRest())

		assertEquals(flat, session.model.value.drawables.first { candidate -> candidate.id == nested }.parentDeformerId, "the art falls to the warp that is left")
		assertEquals("notice.reparent.placeNotKept", session.notice.value?.messageKey, "one item could not be kept")
		assertEquals(listOf("nested"), session.notice.value?.arguments, "the art, by name")
	}

	@Test
	fun aDeletedWarpLeavesItsKeyedArtAndItsKeyedBoneInPlaceAtEveryPose() {
		val session = sessionSelecting(deformer(cage))
		val before = session.model.value

		assertTrue(session.deleteSelectionKeepingRest())

		val after = session.model.value
		assertNull(after.deformerById[spin]?.parent)
		assertStayed(before, after, listOf("caged", "spun", "spin"))
		assertStayed(before, after, listOf("caged", "spun", "spin"), swung)
	}

	/** A drawable is deleted outright; one that a deleted bone carried goes with the selection, not with the bone. */
	@Test
	fun selectedDrawablesGoAndASelectedPartIsLeftAlone() {
		val session = sessionSelecting(drawable("left"), drawable("sleeve"), SelectionTarget.Part(partId), deformer(arm))
		val before = session.model.value

		assertTrue(session.deleteSelectionKeepingRest())

		val after = session.model.value
		assertTrue(after.drawables.none { candidate -> candidate.id == DrawableId("left") || candidate.id == DrawableId("sleeve") }, "both drawables are gone")
		assertTrue(after.parts.any { part -> part.id == partId }, "the part stays")
		assertFalse(after.parts.first { part -> part.id == partId }.children.any { child -> child == OrgChild.Drawable(DrawableId("left")) }, "without the deleted art in it")
		assertEquals(Selection(setOf(SelectionTarget.Part(partId)), null), session.selection.value, "and stays selected, alone")
		assertStayed(before, after, listOf("palm", "lace", "right"))
	}

	@Test
	fun onlyObjectModeDeletesAndOnlyWhatCanBe() {
		val session = sessionSelecting(deformer(arm))
		session.setMode(EditorMode.Pose)
		assertEquals(EditorMode.Pose, session.mode.value)
		val posed = session.model.value

		assertNull(session.deletionTargets(), "Pose mode has nothing to delete")
		assertFalse(session.deleteSelectionKeepingRest())
		assertSame(posed, session.model.value)

		val partOnly = sessionSelecting(SelectionTarget.Part(partId))
		assertNull(partOnly.deletionTargets(), "a part alone is not what Delete takes")
		assertFalse(partOnly.deleteSelectionKeepingRest())
	}

	/** Unlike the command, an Outliner row's delete takes parts: Delete keeps what is in them, and all of it is one step. */
	@Test
	fun anOutlinerRowsDeleteTakesSeveralObjectsAndUngroupsTheirParts() {
		val targets = arrayOf(SelectionTarget.Part(partId), drawable("left"), deformer(arm))
		val session = sessionSelecting(*targets)
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		session.deleteTargetsKeepingRest(targets.toSet(), cascade = false)

		val after = session.model.value
		assertEquals(emptyList(), after.parts)
		assertEquals(before.drawables.map { candidate -> OrgChild.Drawable(candidate.id) } - OrgChild.Drawable(DrawableId("left")), after.rootChildren, "what the part held is kept, but for what was deleted itself")
		assertNull(after.deformerById[arm])
		assertStayed(before, after, listOf("right", "sleeve", "palm", "lace", "hand", "cuff"))
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.object.delete", session.historyView.value.steps.last().labelKey)
		assertTrue(session.selection.value.isEmpty)

		session.undo()
		assertSame(before, session.model.value)
	}

	/** Delete Hierarchy takes what is in the parts too, and the other objects as Delete does. */
	@Test
	fun anOutlinerRowsDeleteHierarchyTakesWhatThePartsHold() {
		val targets = arrayOf(SelectionTarget.Part(partId), deformer(arm))
		val session = sessionSelecting(*targets)
		val before = session.model.value

		session.deleteTargetsKeepingRest(targets.toSet(), cascade = true)

		val after = session.model.value
		assertEquals(emptyList(), after.parts)
		assertEquals(emptyList(), after.drawables)
		assertEquals(before.deformers.map { candidate -> candidate.id } - arm, after.deformers.map { candidate -> candidate.id }, "a bone goes alone, whatever is on it")
		assertStayed(before, after, listOf("hand", "cuff"))
	}

	/** An Outliner row's delete takes what it deleted out of the selection too, and leaves the rest of it. */
	@Test
	fun anOutlinerRowsDeleteLeavesNothingDeletedSelected() {
		val session = sessionSelecting(drawable("left"), deformer(arm))

		session.deleteTargetKeepingRest(deformer(arm), cascade = false)

		assertEquals(Selection(setOf(drawable("left")), null), session.selection.value, "the deleted bone is no longer selected, or active")

		session.deleteTargetKeepingRest(drawable("left"), cascade = false)
		assertTrue(session.selection.value.isEmpty)
	}
}