package org.umamo.edit

import org.umamo.edit.change.PartChange
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests session-side adjustable operation handling: base capture, in-place rerun/amend, clearing
 * on other commits or restores, stale amend rejection, no-op records, and session row memory.
 */
class AdjustableOperationTest {
	private val partId = PartId("a")
	private val widthKey = "width"

	private fun model(name: String): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = listOf(Part(partId, name, children = emptyList())),
			deformers = emptyList(),
			drawables = emptyList(),
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
		)

	private fun PuppetModel.renamed(name: String): PuppetModel = copy(parts = parts.map { part -> part.copy(name = name) })

	private fun liveName(session: EditorSession): String = session.model.value.parts.first().name

	private fun parameters(width: Int): List<OperatorParameter> = listOf(OperatorParameter.IntParameter(widthKey, "op.width", width, 0, 100))

	/**
	 * Runs a test operation that renames the part to "w<width>" and registers it as adjustable,
	 * rerunning from the base snapshot.
	 *
	 * @param EditorSession session Session to run in.
	 * @param Int           width   Operation setting.
	 * @return AdjustableOperation The live record.
	 */
	private fun runOperation(session: EditorSession, width: Int): AdjustableOperation {
		session.mutate(PartChange.Rename(partId, "w$width")) { current -> current.renamed("w$width") }
		val committed = session.model.value

		return assertNotNull(
			session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, committed, areaId = "area-1", parameters = parameters(width)) { record ->
				val newWidth = record.parameters.intValue(widthKey, -1)
				session.amendLastCommit(record, record.baseSnapshot.model.renamed("w$newWidth"))
			},
			"a registration right after the commit succeeds",
		)
	}

	@Test
	fun aRegistrationCapturesTheBaseAndTheCommittedChange() {
		val session = EditorSession(model("seed"))

		val record = runOperation(session, 1)

		assertEquals("seed", record.baseSnapshot.model.parts.first().name, "the base is the state the operation ran from")
		assertEquals("change.part.rename", record.change.labelKey)
		assertEquals("area-1", record.areaId)
		assertSame(record, session.adjustableOperation.value)
	}

	@Test
	fun anAdjustmentRerunsFromTheBaseAndRewritesTheStepInPlace() {
		val session = EditorSession(model("seed"))
		runOperation(session, 1)
		val stepsBefore = session.historyView.value.steps.size

		session.adjustLastOperation(parameters(7))

		assertEquals("w7", liveName(session), "the rerun landed")
		assertEquals(stepsBefore, session.historyView.value.steps.size, "the stack did not grow")
		assertFalse(session.canRedo.value)
		assertEquals(parameters(7), assertNotNull(session.adjustableOperation.value).parameters, "the record shows the new settings")
		session.undo()
		assertEquals("seed", liveName(session), "one undo returns to the base")
		assertFalse(session.canUndo.value)
		session.redo()
		assertEquals("w7", liveName(session), "redo returns the adjusted result")
	}

	@Test
	fun anyOtherPushClearsTheRecord() {
		val session = EditorSession(model("seed"))
		runOperation(session, 1)

		session.mutate(PartChange.Rename(partId, "other")) { current -> current.renamed("other") }

		assertNull(session.adjustableOperation.value, "another commit ends the adjustable operation")
	}

	@Test
	fun aRestoreClearsTheRecordAndAStaleAmendIsRefused() {
		val session = EditorSession(model("seed"))
		val record = runOperation(session, 1)

		session.undo()

		assertNull(session.adjustableOperation.value, "undo ends the adjustable operation")
		assertFalse(session.amendLastCommit(record, model("stale")), "a rerun completing after the clear is dropped")
		assertEquals("seed", liveName(session), "nothing was published")
		session.adjustLastOperation(parameters(9))
		assertEquals("seed", liveName(session), "adjusting with no record is a no-op")
	}

	@Test
	fun anAmendedStepDirtiesASavedDocument() {
		val session = EditorSession(model("seed"))
		runOperation(session, 1)
		session.markSaved()
		assertFalse(session.dirty.value)

		session.adjustLastOperation(parameters(2))

		assertTrue(session.dirty.value, "the adjusted result is unsaved content")
	}

	@Test
	fun anAdjustmentNamesTheSettingItSetEvenAtItsOldValue() {
		val session = EditorSession(model("seed"))
		val seen = ArrayList<String?>()
		session.mutate(PartChange.Rename(partId, "w1")) { current -> current.renamed("w1") }
		val record = assertNotNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, null, parameters(1)) { rerunWith -> seen.add(rerunWith.adjustedKey) })
		assertNull(record.adjustedKey, "a fresh record names no setting")

		session.adjustLastOperation(parameters(1), adjustedKey = widthKey)

		val live = assertNotNull(session.adjustableOperation.value)
		assertEquals(widthKey, live.adjustedKey, "setting the value it already had still names it")
		assertEquals(widthKey, assertNotNull(session.reviseAdjustableParameters(live, parameters(5))).adjustedKey, "a revision keeps the named setting")
		session.adjustLastOperation(parameters(2))
		assertEquals(listOf(widthKey, null), seen, "both adjustments reran; an adjustment that names nothing names nothing")
	}

	@Test
	fun aRevisionRewritesTheRowsWithoutARerunAndKeepsTheRecordLive() {
		val session = EditorSession(model("seed"))
		var reruns = 0
		session.mutate(PartChange.Rename(partId, "w1")) { current -> current.renamed("w1") }
		val record = assertNotNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, null, parameters(1)) { reruns++ })

		val revised = assertNotNull(session.reviseAdjustableParameters(record, parameters(7)))

		assertEquals(0, reruns, "a revision never reruns the operation")
		assertEquals(7, session.adjustableOperation.value!!.parameters.intValue(widthKey, -1))
		assertTrue(session.amendLastCommit(revised, record.baseSnapshot.model.renamed("w7")), "the revised record still lands")
		assertEquals("w7", liveName(session))
		session.mutate(PartChange.Rename(partId, "other")) { current -> current.renamed("other") }
		assertNull(session.reviseAdjustableParameters(revised, parameters(3)), "a record another push cleared is refused")
	}

	@Test
	fun onlyARunForTheSettingsOnShowIsTheLatestAdjustment() {
		val session = EditorSession(model("seed"))
		session.mutate(PartChange.Rename(partId, "w1")) { current -> current.renamed("w1") }
		val first = assertNotNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, null, parameters(1)) {})
		assertTrue(session.isLatestAdjustment(first))

		session.adjustLastOperation(parameters(2))
		val older = assertNotNull(session.adjustableOperation.value)
		session.adjustLastOperation(parameters(3))
		val newer = assertNotNull(session.adjustableOperation.value)

		assertFalse(session.isLatestAdjustment(older), "the strip shows other settings by now")
		assertTrue(session.isLatestAdjustment(newer))
		session.undo()
		assertFalse(session.isLatestAdjustment(newer), "undo ends the adjustable operation")
	}

	@Test
	fun aRegistrationIsRefusedWithoutACommitOrAgainstAnotherModel() {
		val fresh = EditorSession(model("seed"))
		assertNull(fresh.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, fresh.model.value, null, parameters(1)) {}, "nothing was pushed")

		val session = EditorSession(model("seed"))
		session.mutate(PartChange.Rename(partId, "w1")) { current -> current.renamed("w1") }
		assertNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, model("elsewhere"), null, parameters(1)) {}, "the live model is not the one claimed")
		assertNotNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, null, parameters(1)) {}, "the right model registers")
		assertNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, null, parameters(1)) {}, "a second registration for the same push is refused")
	}

	/**
	 * Runs the test operation at width 0 (no change), registering it without a history step.
	 *
	 * @param EditorSession session Session to run in.
	 * @return AdjustableOperation The live record.
	 */
	private fun runOperationThatChangesNothing(session: EditorSession): AdjustableOperation {
		val change = PartChange.Rename(partId, "w0")
		session.mutate(change) { current -> current }

		return session.registerAdjustableOperationWithNoStep(AdjustableOperationKind.MergeVertices, change, areaId = "area-1", parameters = parameters(0)) { record ->
			val newWidth = record.parameters.intValue(widthKey, -1)
			val base = record.baseSnapshot.model
			session.amendLastCommit(record, if (newWidth == 0) base else base.renamed("w$newWidth"))
		}
	}

	@Test
	fun anOperationThatChangedNothingShowsItsRowsWithNoStep() {
		val session = EditorSession(model("seed"))

		val record = runOperationThatChangesNothing(session)

		assertSame(record, session.adjustableOperation.value)
		assertEquals("change.part.rename", record.change.labelKey, "the strip is titled as the operation")
		assertEquals("area-1", record.areaId)
		assertEquals("seed", record.baseSnapshot.model.parts.first().name)
		assertEquals(1, session.historyView.value.steps.size, "nothing was recorded")
		assertFalse(session.canUndo.value)
		assertFalse(session.dirty.value)

		session.adjustLastOperation(parameters(0))

		assertEquals(1, session.historyView.value.steps.size, "an adjustment that still changes nothing records nothing")
		assertNotNull(session.adjustableOperation.value, "and the rows stay")
	}

	@Test
	fun theFirstAdjustmentThatChangesTheModelRecordsTheStepAndLaterOnesRewriteIt() {
		val session = EditorSession(model("seed"))
		runOperationThatChangesNothing(session)

		session.adjustLastOperation(parameters(4))

		assertEquals("w4", liveName(session))
		assertEquals(2, session.historyView.value.steps.size, "the operation's step is recorded now")
		assertEquals("change.part.rename", session.historyView.value.steps.last().labelKey)
		assertEquals(parameters(4), assertNotNull(session.adjustableOperation.value).parameters, "and its record stays on the strip")
		assertTrue(session.dirty.value)
		assertNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, null, parameters(1)) {}, "the step is that operation's, and nothing else registers against it")

		session.adjustLastOperation(parameters(6))

		assertEquals("w6", liveName(session))
		assertEquals(2, session.historyView.value.steps.size, "a later adjustment rewrites that step")
		assertEquals(parameters(6), assertNotNull(session.adjustableOperation.value).parameters)
		session.undo()
		assertEquals("seed", liveName(session), "one undo takes the whole operation back")
		assertNull(session.adjustableOperation.value)
	}

	/** An element selection handed over with the model lands in the operation's step, whether or not it had one before. */
	@Test
	fun anAdjustmentLandsTheElementSelectionItIsGiven() {
		val renumbered = MeshSelection.editingDrawables(listOf(DrawableId("mesh")))

		for (startedWithAStep in listOf(true, false)) {
			val session = EditorSession(model("seed"))
			val record = if (startedWithAStep) runOperation(session, 1) else runOperationThatChangesNothing(session)
			val before = session.meshSelection.value

			assertTrue(session.amendLastCommit(record, record.baseSnapshot.model.renamed("w9"), renumbered))

			assertEquals("w9", liveName(session))
			assertEquals(renumbered, session.meshSelection.value, "started with a step: $startedWithAStep")
			session.undo()
			assertEquals(before, session.meshSelection.value)
			session.redo()
			assertEquals(renumbered, session.meshSelection.value, "and the step holds it")
		}
	}

	@Test
	fun aRecordWithNoStepEndsAsAnyOtherAndNeverRewritesAnotherStep() {
		val session = EditorSession(model("seed"))
		session.mutate(PartChange.Rename(partId, "earlier")) { current -> current.renamed("earlier") }
		val record = runOperationThatChangesNothing(session)

		assertNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, null, parameters(1)) {}, "the earlier step can no longer take the strip")
		assertSame(record, session.adjustableOperation.value)
		assertTrue(session.amendLastPendingDeformerForms(record, DeformerFormOverrides.Empty), "forms that pose nothing land as nothing")
		assertEquals(2, session.historyView.value.steps.size)
		assertEquals("earlier", liveName(session))

		session.mutate(PartChange.Rename(partId, "other")) { current -> current.renamed("other") }

		assertNull(session.adjustableOperation.value, "another commit ends it")
		assertFalse(session.amendLastCommit(record, model("stale")), "and a rerun completing after that is dropped")
		assertEquals("other", liveName(session))

		val undone = EditorSession(model("seed"))
		undone.mutate(PartChange.Rename(partId, "earlier")) { current -> current.renamed("earlier") }
		runOperationThatChangesNothing(undone)
		undone.undo()

		assertNull(undone.adjustableOperation.value, "undo ends it too")
		assertEquals("seed", liveName(undone), "and takes back the step before it, the newest there is")
	}

	private val heightKey = "height"

	/**
	 * Two settings, the second worked out by the operation until the rigger sets it.
	 *
	 * @param Int width  The first.
	 * @param Int height The second.
	 * @return List<OperatorParameter> The rows.
	 */
	private fun sizeRows(width: Int, height: Int): List<OperatorParameter> = parameters(width) + OperatorParameter.IntParameter(heightKey, "op.height", height, 0, 100)

	/**
	 * Runs an operation with two settings, one that a height of 0 refuses.
	 *
	 * @param EditorSession           session The session to run in.
	 * @param AdjustableOperationKind kind    The operation it runs as.
	 */
	private fun runSizedOperation(session: EditorSession, kind: AdjustableOperationKind) {
		session.mutate(PartChange.Rename(partId, "1x5")) { current -> current.renamed("1x5") }
		session.registerAdjustableOperation(kind, session.model.value, areaId = null, parameters = sizeRows(1, 5)) { record ->
			val height = record.parameters.intValue(heightKey, -1)

			if (height > 0) {
				session.amendLastCommit(record, record.baseSnapshot.model.renamed("${record.parameters.intValue(widthKey, -1)}x$height"))
			}
		}
	}

	@Test
	fun theSessionKeepsTheRowsTheRiggerSetAndNoOthers() {
		val session = EditorSession(model("seed"))
		runSizedOperation(session, AdjustableOperationKind.AddWarp)
		assertEquals(emptyList(), session.adjustedRows(AdjustableOperationKind.AddWarp), "running it sets nothing")

		session.adjustLastOperation(sizeRows(7, 5), adjustedKey = widthKey)
		assertEquals(parameters(7), session.adjustedRows(AdjustableOperationKind.AddWarp), "the height was the operation's own, and it works out the next one afresh")

		session.adjustLastOperation(sizeRows(1, 5), adjustedKey = widthKey)
		assertEquals(parameters(1), session.adjustedRows(AdjustableOperationKind.AddWarp), "a row set back to where it started was still set")

		session.undo()
		assertEquals(parameters(1), session.adjustedRows(AdjustableOperationKind.AddWarp), "undo takes the operation back, not how the rigger set it")

		runSizedOperation(session, AdjustableOperationKind.AddWarp)
		session.adjustLastOperation(sizeRows(1, 9), adjustedKey = heightKey)
		assertEquals(sizeRows(1, 9), session.adjustedRows(AdjustableOperationKind.AddWarp), "a row set in a later run joins the ones kept")
		assertEquals(emptyList(), session.adjustedRows(AdjustableOperationKind.AddBone), "each operation has its own")
	}

	@Test
	fun anAdjustmentThatDoesNotLandIsNotKept() {
		val session = EditorSession(model("seed"))
		runSizedOperation(session, AdjustableOperationKind.AddWarp)

		session.adjustLastOperation(sizeRows(1, 0), adjustedKey = heightKey)

		assertEquals("1x5", liveName(session), "the operation refuses it")
		assertEquals(emptyList(), session.adjustedRows(AdjustableOperationKind.AddWarp))
	}

	@Test
	fun theSessionKeepsNothingForAnOperationThatKeepsItsOwnRowsOrNone() {
		for (kind in AdjustableOperationKind.entries.filter { kind -> kind.memory != RowMemory.Session }) {
			val session = EditorSession(model("seed"))
			runSizedOperation(session, kind)

			session.adjustLastOperation(sizeRows(7, 5), adjustedKey = widthKey)

			assertEquals("7x5", liveName(session))
			assertEquals(emptyList(), session.adjustedRows(kind), "$kind")
		}
	}

	@Test
	fun anOperationWithNoStepKeepsItsRowsToo() {
		val session = EditorSession(model("seed"))
		val change = PartChange.Rename(partId, "w0")
		session.registerAdjustableOperationWithNoStep(AdjustableOperationKind.LevelsWeights, change, areaId = null, parameters = parameters(0)) { record ->
			val base = record.baseSnapshot.model
			val width = record.parameters.intValue(widthKey, -1)
			session.amendLastCommit(record, if (width < 5) base else base.renamed("w$width"))
		}

		session.adjustLastOperation(parameters(3), adjustedKey = widthKey)
		assertEquals("seed", liveName(session), "it still changes nothing")
		assertEquals(parameters(3), session.adjustedRows(AdjustableOperationKind.LevelsWeights))

		session.adjustLastOperation(parameters(6), adjustedKey = widthKey)
		assertEquals("w6", liveName(session), "it records its step")
		assertEquals(parameters(6), session.adjustedRows(AdjustableOperationKind.LevelsWeights))
	}
}