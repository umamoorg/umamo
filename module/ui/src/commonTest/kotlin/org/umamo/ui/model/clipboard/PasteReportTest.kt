package org.umamo.ui.model.clipboard

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.CopiedFrom
import org.umamo.edit.clipboard.MatchingParameters
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.interop.art.SourceArtImportNotice
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.storage.LogLevel
import org.umamo.storage.UmamoLog
import org.umamo.ui.transform.StructureTestRig
import org.umamo.ui.transform.StructureTestRig.arm
import org.umamo.ui.transform.StructureTestRig.cage
import org.umamo.ui.transform.StructureTestRig.deformer
import org.umamo.ui.transform.StructureTestRig.drawable
import org.umamo.ui.transform.StructureTestRig.partId
import org.umamo.ui.transform.StructureTestRig.spin
import org.umamo.ui.transform.commitPaste
import org.umamo.ui.transform.deleteSelectionKeepingRest
import org.umamo.ui.transform.preparedPaste
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Pins what a paste of objects says: which notice, and what the log names. */
class PasteReportTest {
	private val rig = StructureTestRig.model()
	private val smile = Parameter(ParameterId("Smile"), "Smile", 0f, 1f, 0f)
	private val tooLarge = SourceArtImportNotice.LayerLargerThanPage("Background")
	private val notPacked = SourceArtImportNotice.LayerNotPacked("Sleeve", "its art is damaged")

	/** The rig with a second parameter that its left drawable is keyed on, and that drawable clipped by the right one. */
	private val there =
		rig.copy(
			parameters = rig.parameters + smile,
			drawables = rig.drawables.map { drawable -> if (drawable.id == DrawableId("left")) keyedOn(drawable, smile.id).copy(maskedBy = listOf(DrawableId("right"))) else drawable },
		)

	private fun keyedOn(drawable: Drawable, parameter: ParameterId): Drawable =
		drawable.copy(geometryGrid = KeyformGrid(listOf(KeyformAxis(parameter, floatArrayOf(0f, 1f))), listOf(0, 1).map { key -> KeyformCell(intArrayOf(key), MeshDeltaForm(FloatArray(6) { key * 3f })) }))

	/** A document with [parameters] and nothing drawn, on the rig's canvas. */
	private fun documentWith(vararg parameters: Parameter): PuppetModel =
		rig.copy(parameters = parameters.toList(), parts = emptyList(), deformers = emptyList(), drawables = emptyList(), rootChildren = emptyList())

	/** What was said: the notice, and the log lines by their level, in order. */
	private class Said(val messageKey: String, val arguments: List<String>, val lines: List<Pair<LogLevel, String>>) {
		val notice get() = messageKey to arguments
		val warnings get() = lines.filter { (level, _) -> level == LogLevel.Warn }.map { (_, line) -> line }
		val findings get() = lines.filter { (level, _) -> level == LogLevel.Info }.map { (_, line) -> line }
	}

	/** Pastes [copied] of [source] into this session's document and reports it. */
	private fun EditorSession.pasteAndSay(
		source: PuppetModel,
		copied: List<SelectionTarget>,
		packNotices: List<SourceArtImportNotice> = emptyList(),
		matching: MatchingParameters? = MatchingParameters.UseDocuments,
	): Said {
		val from = matching?.let { rule -> CopiedFrom.AnotherDocument(baselineModel, matchingParameters = rule) } ?: CopiedFrom.ThisDocument
		val prepared = preparedPaste(assertNotNull(source.objectCopyOf(copied)), emptyMap(), from = from)
		commitPaste(prepared)
		val lastBefore = UmamoLog.entries.value.lastOrNull()
		reportObjectsPasted(this, prepared, model.value, packNotices)
		val said = UmamoLog.entries.value.takeLastWhile { entry -> entry !== lastBefore }.filter { entry -> entry.message.startsWith("paste: ") }
		val notice = assertNotNull(notice.value)

		return Said(notice.messageKey, notice.arguments, said.map { entry -> entry.level to entry.message.removePrefix("paste: ") })
	}

	@Test
	fun objectsWithNothingToLookAtAreCounted() {
		val said = EditorSession(documentWith()).pasteAndSay(there, listOf(drawable("right"), deformer(cage)))

		assertEquals("notice.clipboard.pasted" to listOf("2"), said.notice)
		assertEquals(emptyList(), said.warnings)
		assertEquals(listOf("0 part(s), 1 drawable(s), and 1 deformer(s) from another puppet", "1 parameter(s) added: 'P'"), said.findings)
	}

	@Test
	fun anEmptyDocumentSaysThatItTookTheCanvas() {
		val said = EditorSession(documentWith().copy(canvasWidth = 64f)).pasteAndSay(there, listOf(deformer(arm)))

		assertEquals("this puppet was empty, so it takes the canvas and world origin of the other one: 1000.0 x 800.0 with the origin at ${rig.worldOriginX}, ${rig.worldOriginZ}", said.findings[1])
		assertEquals("notice.clipboard.pasted" to listOf("1"), said.notice)
	}

	/** Nothing about what stayed the same is worth a line in the document the objects are from. */
	@Test
	fun aPasteIntoTheSameDocumentLogsOnlyWhatWasLost() {
		assertEquals(emptyList(), EditorSession(there).pasteAndSay(there, listOf(drawable("left"), drawable("right")), matching = null).lines)

		val session = EditorSession(there)
		session.setSelection(Selection(setOf(drawable("right")), drawable("right")))
		session.deleteSelectionKeepingRest()
		val said = session.pasteAndSay(there, listOf(drawable("left")), matching = null)

		assertEquals("notice.clipboard.pastedWithoutLinks" to listOf("1", "1"), said.notice)
		assertEquals(listOf(LogLevel.Warn to "drawable 'left_001' is no longer clipped by drawable 'right', which is not in the document"), said.lines)
	}

	@Test
	fun aLinkToSomethingThatWasNotCopiedIsSaidAsThat() {
		val said = EditorSession(rig).pasteAndSay(there, listOf(drawable("left")))

		assertEquals("notice.clipboard.pastedWithoutUncopied" to listOf("1", "1"), said.notice)
		assertEquals(listOf("drawable 'left_001' is no longer clipped by drawable 'right', which was not copied"), said.warnings, "the document has a 'right' of its own")
	}

	@Test
	fun layersThatArePackedNowhereAreCounted() {
		val said = EditorSession(documentWith()).pasteAndSay(there, listOf(drawable("right")), packNotices = listOf(tooLarge, tooLarge))

		assertEquals("notice.clipboard.pastedTooLarge" to listOf("1", "2"), said.notice)
		assertEquals(2, said.warnings.size)
		assertTrue(said.warnings.all { line -> "Background" in line })
	}

	/** One notice is shown at a time, so with several kinds of finding it counts all of them. */
	@Test
	fun findingsOfSeveralKindsAreCountedTogether() {
		val mixed = EditorSession(documentWith()).pasteAndSay(there, listOf(drawable("left")), packNotices = listOf(tooLarge))
		assertEquals("notice.clipboard.pastedNotes" to listOf("1", "2"), mixed.notice)
		assertEquals(2, mixed.warnings.size)

		val another = EditorSession(documentWith()).pasteAndSay(there, listOf(drawable("right")), packNotices = listOf(notPacked))
		assertEquals("notice.clipboard.pastedNotes" to listOf("1", "1"), another.notice)
	}

	@Test
	fun matchedParametersAreNamedWithWhatDiffers() {
		val narrow = there.parameters.first().copy(max = 0.5f, default = 0.25f)
		val same = EditorSession(documentWith(*there.parameters.toTypedArray())).pasteAndSay(there, listOf(drawable("left"), drawable("right")))
		assertEquals(listOf("0 part(s), 2 drawable(s), and 0 deformer(s) from another puppet", "2 parameter(s) this puppet has too, so its own are used: 'P', 'Smile'"), same.findings)
		assertEquals("notice.clipboard.pasted" to listOf("2"), same.notice)

		val other = EditorSession(documentWith(narrow, smile.copy(max = 2f))).pasteAndSay(there, listOf(drawable("left"), drawable("right")))
		assertEquals(
			listOf(
				"parameter 'P' is this puppet's own, which goes from -1.0 to 0.5 with the default 0.25, where the copied one goes from -1.0 to 1.0 with the default 0.0",
				"parameter 'Smile' is this puppet's own, which goes from 0.0 to 2.0 with the default 0.0, where the copied one goes from 0.0 to 1.0 with the default 0.0, so keys were added where its range goes further",
			),
			other.findings.drop(1),
		)
		assertEquals(listOf("the keys at 1.0 on parameter 'P' are outside its range of -1.0 to 0.5"), other.warnings)
		assertEquals("notice.clipboard.pastedNotes" to listOf("2", "1"), other.notice)
	}

	@Test
	fun everythingWithAnotherIdOrNameIsNamed() {
		val session = EditorSession(there)
		val said = session.pasteAndSay(there, listOf(SelectionTarget.Part(partId), deformer(cage), deformer(spin)), matching = MatchingParameters.AddAsNew)

		assertEquals(
			listOf(
				"1 part(s), 7 drawable(s), and 2 deformer(s) from another puppet",
				"2 parameter(s) added: 'P' as 'P_001', 'Smile' as 'Smile_001'",
				"1 part(s) with another id or name here: 'body' (body) is 'body_001' (body.001)",
				"7 drawable(s) with another id or name here: " + there.drawables.joinToString { drawable -> "'${drawable.id.raw}' (${drawable.name}) is '${drawable.id.raw}_001' (${drawable.name}.001)" },
				"2 deformer(s) with another id or name here: 'cage' (cage) is 'cage_001' (cage.001), 'spin' (spin) is 'spin_001' (spin.001)",
				"3 object(s) taken out of a parent that was not copied: 'sleeve_001' (was in 'arm'), 'palm_001' (was in 'hand'), 'lace_001' (was in 'cuff')",
			),
			said.findings,
		)
	}

	/** A whole puppet has hundreds of these, and each has to be found in the log. */
	@Test
	fun aLongListIsSeveralLines() {
		val parameters = (1..45).map { number -> Parameter(ParameterId("P$number"), "P$number", 0f, 1f, 0f) }
		val left = there.drawables.single { drawable -> drawable.id == DrawableId("left") }
		val many = there.copy(parameters = parameters, drawables = parameters.map { parameter -> keyedOn(left, parameter.id).copy(id = DrawableId(parameter.name), maskedBy = emptyList()) }, deformers = emptyList(), parts = emptyList(), rootChildren = emptyList())

		val lines = EditorSession(documentWith()).pasteAndSay(many, parameters.map { parameter -> drawable(parameter.name) }).findings.filter { line -> "added" in line }

		assertEquals(listOf("45 parameter(s) added: 'P1'", "parameter(s) added, continued: 'P21'", "parameter(s) added, continued: 'P41'"), lines.map { line -> line.substringBefore(",'").substringBefore(", 'P") })
		assertEquals(parameters.map { parameter -> "'${parameter.name}'" }, lines.flatMap { line -> line.substringAfter(": ").split(", ") })
	}

	/** A name can be taken where the id is free. */
	@Test
	fun anObjectThatKeptOnlyItsIdIsNamed() {
		val bone = rig.deformers.filterIsInstance<Deformer.Rotation>().first { deformer -> deformer.id == arm }
		val session = EditorSession(documentWith().copy(deformers = listOf(bone.copy(id = DeformerId("own")))))

		assertEquals(
			"1 deformer(s) with another id or name here: 'arm' (arm) is 'arm' (arm.001)",
			session.pasteAndSay(there, listOf(deformer(arm))).findings.last(),
		)
	}

	@Test
	fun aFeatureTheRuntimeLacksIsNamedOnce() {
		val session = EditorSession(documentWith().copy(runtimeTarget = RuntimeTarget.Cubism30))
		val first = session.pasteAndSay(there, listOf(deformer(cage)))
		assertEquals("notice.clipboard.pastedNotes" to listOf("1", "1"), first.notice)
		assertEquals(listOf("the pasted objects use WarpQuadTransform, which this puppet's runtime target, Cubism 3.0, does not have"), first.warnings)

		assertEquals("notice.clipboard.pasted" to listOf("1"), session.pasteAndSay(there, listOf(deformer(cage))).notice, "the document has such a warp now")
	}

	/** The rigger is editing the bones and would look for the new one among them. */
	@Test
	fun aBoneThatDoesNotJoinTheOnesBeingEditedIsNamed() {
		val swinging = KeyformGrid(listOf(KeyformAxis(ParameterId("P"), floatArrayOf(0f, 1f))), listOf(0, 1).map { key -> KeyformCell(intArrayOf(key), RotationPivotForm(700f, 200f, key * 20f, 1f)) })
		val source = rig.copy(deformers = rig.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == arm) deformer.copy(geometryGrid = swinging) else deformer })
		val outOfReach = rig.copy(parameters = rig.parameters.map { parameter -> parameter.copy(default = -1f) })

		fun sessionOverTheArm(): EditorSession = EditorSession(outOfReach).apply { setSelection(Selection(setOf(deformer(arm)), deformer(arm))) }

		val edited = sessionOverTheArm().apply { setMode(EditorMode.Edit) }.pasteAndSay(source, listOf(deformer(arm)))
		assertEquals("notice.clipboard.pastedNotes" to listOf("1", "1"), edited.notice)
		assertEquals(listOf("bone 'arm_001' is not drawn at the default pose, so it cannot be edited"), edited.warnings)

		assertEquals(emptyList(), sessionOverTheArm().pasteAndSay(source, listOf(deformer(arm))).warnings, "in Object mode there is nothing to join")
	}

	/** Nothing can be placed in a warp whose points are all one point, so the paste says whose art moved. */
	@Test
	fun artThatCannotBeKeptIsNamedInPlaceOfTheCount() {
		val flat = DeformerId("flat")
		val lattice = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(FloatArray(8) { 400f }))))
		val insideFlat = rig.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == cage) deformer.copy(parent = flat) else deformer }
		val source = rig.copy(deformers = listOf(Deformer.Warp(flat, "flat", null, partId, 1, 1, true, lattice)) + insideFlat)
		val session = EditorSession(source)
		session.setSelection(Selection(setOf(drawable("caged"), deformer(cage)), deformer(cage)))
		session.deleteSelectionKeepingRest()

		val said = session.pasteAndSay(source, listOf(drawable("caged")), matching = null)

		assertEquals(flat, session.model.value.drawables.single { drawable -> drawable.id == DrawableId("caged") }.parentDeformerId)
		assertEquals("notice.reparent.placeNotKept" to listOf("caged"), said.notice)
	}
}