package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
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
import org.umamo.ui.transform.StructureTestRig.spin
import org.umamo.ui.transform.StructureTestRig.swung
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Cut: it takes out what the clipboard now holds and nothing else, leaves in place what a cut deformer carried,
 * and is one step that a paste reverses.
 */
class CutObjectsTest {
	private val trim = PartId("trim")
	private val lining = PartId("lining")
	private val guide = DrawableId("guide")

	/** Copies [targets], selects them, and cuts them, as the command does. */
	private fun EditorSession.cut(vararg targets: SelectionTarget): ObjectCopy {
		setSelection(Selection(targets.toSet(), targets.last()))
		val objects = assertNotNull(model.value.objectCopyOf(targets.toList()))
		cutObjects(objects)

		return objects
	}

	private fun EditorSession.paste(objects: ObjectCopy) {
		commitPaste(preparedPaste(objects, emptyMap()))
	}

	private fun PuppetModel.drawableOf(id: DrawableId): Drawable = drawables.single { drawable -> drawable.id == id }

	private fun EditorSession.lastNotice(): Pair<String, List<String>> = assertNotNull(notice.value).let { notice -> notice.messageKey to notice.arguments }

	/** Asserts the two models hold the same objects in the same places of the parts tree and of the deformer list. */
	private fun assertSameObjects(expected: PuppetModel, actual: PuppetModel) {
		assertEquals(expected.rootChildren, actual.rootChildren)
		assertEquals(expected.parts.associateBy { part -> part.id }, actual.parts.associateBy { part -> part.id })
		assertEquals(expected.deformers.map { deformer -> deformer.withoutGeometry() }, actual.deformers.map { deformer -> deformer.withoutGeometry() })
		assertEquals(expected.drawables.map { drawable -> drawable.id }.toSet(), actual.drawables.map { drawable -> drawable.id }.toSet())

		for (drawable in expected.drawables) {
			val other = actual.drawableOf(drawable.id)
			assertEquals(drawable.copy(mesh = null, geometryGrid = null), other.copy(mesh = null, geometryGrid = null))
			assertContentEquals(drawable.mesh?.localPositions, other.mesh?.localPositions, drawable.name)
			assertContentEquals(drawable.mesh?.positions, other.mesh?.positions, drawable.name)
		}

		for (pose in listOf(emptyMap(), swung)) {
			assertStayed(expected, actual, StructureTestRig.placesAt(expected, pose).keys.toList(), pose)
		}
	}

	private fun Deformer.withoutGeometry(): Deformer =
		when (this) {
			is Deformer.Warp -> copy(geometryGrid = null)
			is Deformer.Rotation -> copy(geometryGrid = null)
		}

	/**
	 * The rig with some of its art in two parts of their own, body > (right, trim > (left, lining > (guide, spun)), ...).
	 * The guide has no mesh.
	 */
	private fun rigWithSubParts(): PuppetModel {
		val rig = StructureTestRig.model()
		val moved = setOf(DrawableId("left"), DrawableId("spun"))
		val kept = rig.parts.single().children.filterNot { child -> child is OrgChild.Drawable && child.id in moved }

		return rig.copy(
			parts =
				listOf(
					rig.parts.single().copy(children = kept.take(1) + OrgChild.Part(trim) + kept.drop(1)),
					Part(trim, "trim", children = listOf(OrgChild.Drawable(DrawableId("left")), OrgChild.Part(lining))),
					Part(lining, "lining", children = listOf(OrgChild.Drawable(guide), OrgChild.Drawable(DrawableId("spun")))),
				),
			drawables = rig.drawables + rig.drawableOf(DrawableId("left")).copy(id = guide, name = "guide", mesh = null),
		)
	}

	// Cut, then Paste.

	@Test
	fun aPasteAfterACutPutsEverythingBack() {
		for (targets in listOf(listOf(drawable("right")), listOf(drawable("caged"), drawable("left")), listOf(drawable("spun"), deformer(spin)), listOf(deformer(cuff), drawable("lace")))) {
			val session = EditorSession(StructureTestRig.model())
			val before = session.model.value
			val objects = session.cut(*targets.toTypedArray())
			assertTrue(targets.none { target -> session.model.value.holds(target) }, "probe: $targets are gone")

			session.paste(objects)
			assertSameObjects(before, session.model.value)
		}
	}

	@Test
	fun aCutObjectIsBackUnderANameItShares() {
		val rig = StructureTestRig.model()
		val session = EditorSession(rig.copy(drawables = rig.drawables.map { drawable -> if (drawable.id == DrawableId("left")) drawable.copy(name = "right") else drawable }))
		val before = session.model.value
		session.paste(session.cut(drawable("left")))

		assertSameObjects(before, session.model.value)
		assertEquals("right", session.model.value.drawableOf(DrawableId("left")).name)
	}

	private fun PuppetModel.holds(target: SelectionTarget): Boolean =
		when (target) {
			is SelectionTarget.Part -> target.id in partById
			is SelectionTarget.Drawable -> drawables.any { drawable -> drawable.id == target.id }
			is SelectionTarget.Deformer -> target.id in deformerById
		}

	@Test
	fun aCutPartTakesItsContentsAndAPastePutsThemBack() {
		val session = EditorSession(rigWithSubParts())
		val before = session.model.value
		val objects = session.cut(SelectionTarget.Part(trim))

		val cut = session.model.value
		assertEquals(listOf(partId), cut.parts.map { part -> part.id })
		assertEquals(before.drawables.map { drawable -> drawable.id } - setOf(DrawableId("left"), guide, DrawableId("spun")), cut.drawables.map { drawable -> drawable.id })
		assertEquals(before.deformers, cut.deformers, "the bone its art was on stays")
		assertEquals("notice.clipboard.cut" to listOf("5"), session.lastNotice(), "two parts and three drawables")

		session.paste(objects)
		assertSameObjects(before, session.model.value)
		assertNull(session.model.value.drawableOf(guide).mesh)
	}

	/** The rig with sub-parts, its bone spin filed in the lining. */
	private fun rigWithAFiledBone(): PuppetModel =
		rigWithSubParts().let { model -> model.copy(deformers = model.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == spin) deformer.copy(partId = lining) else deformer }) }

	@Test
	fun aPartAndABoneFiledInItAreBackTogether() {
		val filed = rigWithAFiledBone()
		val session = EditorSession(filed)
		val objects = session.cut(deformer(spin), SelectionTarget.Part(trim))
		assertNull(session.model.value.deformerById[spin])

		session.paste(objects)
		assertSameObjects(filed, session.model.value)
	}

	// What a cut leaves.

	@Test
	fun whatACutBoneCarriedStaysWhereItRested() {
		val session = EditorSession(StructureTestRig.model())
		val before = session.model.value
		val objects = session.cut(deformer(arm), drawable("sleeve"))

		val cut = session.model.value
		assertNull(cut.deformerById.getValue(hand).parent)
		assertStayed(before, cut, listOf("palm", "lace", "hand", "cuff"))
		assertEquals("notice.clipboard.cut" to listOf("2"), session.lastNotice())

		session.paste(objects)
		val after = session.model.value
		assertNull(after.deformerById.getValue(hand).parent, "the bone comes back without what it carried")
		assertEquals(arm, after.drawableOf(DrawableId("sleeve")).parentDeformerId, "and with what was cut along with it")
		assertStayed(before, after, listOf("sleeve", "palm", "lace", "arm", "hand", "cuff"))
	}

	@Test
	fun artUnderACutWarpStaysWhereItWasAtEveryPose() {
		val session = EditorSession(StructureTestRig.model())
		val before = session.model.value
		session.cut(deformer(cage))

		assertStayed(before, session.model.value, listOf("caged", "spun", "spin"))
		assertStayed(before, session.model.value, listOf("caged", "spun", "spin"), swung)
	}

	/** As when the part is deleted with its contents from its Outliner row. */
	@Test
	fun aBoneFiledInACutPartStaysAndIsInNoPart() {
		val session = EditorSession(rigWithAFiledBone())
		val before = session.model.value
		session.cut(SelectionTarget.Part(trim))

		assertNull(session.model.value.deformerById.getValue(spin).partId)
		assertStayed(before, session.model.value, listOf("spin"), swung)
	}

	/** The clipboard never gets a drawable with no mesh that was selected on its own, so a cut would lose it. */
	@Test
	fun aSelectedDrawableThatIsNotCopiedIsNotCut() {
		val session = EditorSession(rigWithSubParts())
		session.cut(drawable("right"), SelectionTarget.Drawable(guide))

		assertTrue(session.model.value.drawables.none { drawable -> drawable.id == DrawableId("right") })
		assertTrue(session.model.value.drawables.any { drawable -> drawable.id == guide })
		assertEquals(setOf<SelectionTarget>(SelectionTarget.Drawable(guide)), session.selection.value.targets, "and it stays selected")
		assertEquals("notice.clipboard.cut" to listOf("1"), session.lastNotice())
	}

	/** Nothing can be placed in a warp whose points are all one point.  Only the art that stays is named. */
	@Test
	fun artThatCannotStayInPlaceIsNamedInsteadOfTheCount() {
		val flat = DeformerId("flat")
		val rig = StructureTestRig.model()
		val lattice = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(FloatArray(8) { 400f }))))
		val insideFlat = rig.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == cage) deformer.copy(parent = flat) else deformer }
		val inFlat = rig.copy(deformers = listOf(Deformer.Warp(flat, "flat", null, partId, 1, 1, true, lattice)) + insideFlat)

		val leavingArt = EditorSession(inFlat)
		leavingArt.cut(deformer(cage), deformer(spin), drawable("spun"))
		assertEquals("notice.reparent.placeNotKept" to listOf("caged"), leavingArt.lastNotice())

		val takingArt = EditorSession(inFlat)
		takingArt.cut(deformer(cage), deformer(spin), drawable("spun"), drawable("caged"))
		assertEquals("notice.clipboard.cut" to listOf("4"), takingArt.lastNotice(), "what was cut is not something that moved")
	}

	// The step.

	@Test
	fun aCutIsOneStepThatLeavesNothingCutSelected() {
		val session = EditorSession(StructureTestRig.model())
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		session.cut(drawable("left"), deformer(cage), deformer(arm))

		assertEquals(1, session.historyView.value.steps.count { step -> step.labelKey == "change.clipboard.cut" })
		assertEquals("change.clipboard.cut", session.historyView.value.steps.last().labelKey)
		assertTrue(session.historyView.value.steps.size <= stepsBefore + 2, "the selection and the cut")
		assertTrue(session.selection.value.isEmpty)

		session.undo()
		assertSame(before, session.model.value)
		assertEquals(deformer(arm), session.selection.value.active, "selected, as it was")
	}

	@Test
	fun aPasteAfterAnUndoneCutIsASecondOne() {
		val session = EditorSession(StructureTestRig.model())
		val objects = session.cut(drawable("left"))
		session.undo()
		session.paste(objects)

		val children = session.model.value.partById.getValue(partId).children
		assertEquals(listOf<OrgChild>(OrgChild.Drawable(DrawableId("left")), OrgChild.Drawable(DrawableId("left_001"))), children.take(2))
	}
}