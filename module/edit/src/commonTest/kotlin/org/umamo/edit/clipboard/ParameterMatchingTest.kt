package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.parameter.withParameterDeleted
import org.umamo.edit.parameter.withParameterRange
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.ParameterLink
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins which parameters objects from another document are keyed on, what happens to their keys where the two ranges
 * differ, and where an added parameter goes in the panel.
 */
class ParameterMatchingTest {
	private val rig = ClipboardTestRig
	private val model = rig.model()

	/** Every part, drawable, and deformer of the rig, which together are keyed by every kind of track. */
	private val everything: List<SelectionTarget> =
		model.parts.map { part -> SelectionTarget.Part(part.id) } +
			model.drawables.map { drawable -> SelectionTarget.Drawable(drawable.id) } +
			model.deformers.map { deformer -> SelectionTarget.Deformer(deformer.id) }

	private val arm = SelectionTarget.Drawable(rig.arm)

	/** The parameters the rig's objects are keyed on. */
	private val keyed = model.parameters.map { parameter -> parameter.id } - rig.unused

	/** A document with no objects, holding the rig's parameters without the panel's groups and links. */
	private val empty =
		PuppetModel(parameters = model.parameters, parts = emptyList(), deformers = emptyList(), drawables = emptyList(), rootChildren = emptyList(), rootPartId = null)

	private fun PuppetModel.copyOf(targets: List<SelectionTarget>): ObjectCopy = assertNotNull(objectCopyOf(targets))

	private fun PuppetModel.pasted(
		objects: ObjectCopy,
		rule: MatchingParameters = MatchingParameters.UseDocuments,
		opened: PuppetModel = this,
		claimed: Set<ParameterId> = emptySet(),
	): PastedObjects = withObjectsPasted(objects, PasteLanding.WhereCopiedFrom, CopiedFrom.AnotherDocument(opened, rig.artOf(objects), claimed, rule)) { _, unwrapped, _ -> unwrapped }

	private fun PuppetModel.withRanges(minimum: Float, maximum: Float): PuppetModel =
		parameters.fold(this) { model, parameter -> model.withParameterRange(parameter.id, minimum, parameter.default.coerceIn(minimum, maximum), maximum) }

	private fun PuppetModel.parameter(id: ParameterId): Parameter = parameters.single { parameter -> parameter.id == id }

	private fun PastedObjects.copyOfArm(): Drawable = model.drawables.single { drawable -> drawable.id == drawableCopies.getValue(rig.arm) }

	/** The keys this model's objects have on each parameter. */
	private fun PuppetModel.keysByParameter(): Map<ParameterId, List<Float>> = buildMap { forEachKeyedParameter { id, keys -> put(id, keys.toList()) } }

	// The same parameter in both.

	@Test
	fun aParameterBothHaveIsThisDocumentsOwn() {
		val document = empty.copy(parameters = model.parameters.map { parameter -> parameter.copy(name = "own ${parameter.name}", default = 1f, note = "") })
		val pasted = document.pasted(model.copyOf(everything))

		assertEquals(document.parameters, pasted.model.parameters)
		assertEquals(emptyMap(), pasted.addedParameters)
		assertEquals(keyed, pasted.matchedParameters.map { matched -> matched.used.id })

		for (matched in pasted.matchedParameters) {
			assertSame(model.parameters.single { parameter -> parameter.id == matched.copied.id }, matched.copied)
			assertSame(document.parameters.single { parameter -> parameter.id == matched.used.id }, matched.used)
			assertTrue(!matched.gotEndKeys && matched.keysPastRange.isEmpty(), "the ranges are the same")
		}

		assertEquals(model.keysByParameter(), pasted.model.keysByParameter())
	}

	// Ranges that differ.

	/** Each kind of track is keyed on a parameter of its own, so one that was missed is named by its parameter. */
	@Test
	fun aWiderRangeGivesEveryTrackKeysAtItsEnds() {
		val pasted = empty.withRanges(-1f, 2f).pasted(model.copyOf(everything))
		val blendShapes = mapOf(rig.armBlend to listOf(0f), rig.bodyBlend to listOf(0f, 1f), rig.armLimit to emptyList())

		assertEquals(keyed.associateWith { id -> blendShapes[id] ?: listOf(-1f, 0f, 1f, 2f) }, pasted.model.keysByParameter())
		assertEquals((keyed - blendShapes.keys).toSet(), pasted.matchedParameters.filter { matched -> matched.gotEndKeys }.mapTo(HashSet()) { matched -> matched.used.id })
	}

	@Test
	fun anEndKeyHoldsTheNearestForm() {
		val pasted = empty.withRanges(-1f, 2f).pasted(model.copyOf(everything))
		val grid = assertNotNull(pasted.copyOfArm().geometryGrid)
		val forms = grid.cells.sortedBy { cell -> cell.coordinate.single() }.map { cell -> cell.form.positionDeltas.toList() }

		assertEquals(listOf(List(6) { 0f }, List(6) { 0f }, List(6) { 1f }, List(6) { 1f }), forms)

		val lattice = assertNotNull((pasted.model.deformerById.getValue(rig.warp) as Deformer.Warp).geometryGrid)
		assertEquals(listOf(0f, 0f, 1f, 1f), lattice.cells.sortedBy { cell -> cell.coordinate.single() }.map { cell -> cell.form.controlPoints.first() })
	}

	/** The arm with its shape keyed only from [first] to [last] of the range 0 to 1, so it is hidden outside those. */
	private fun armKeyedBetween(first: Float, last: Float): PuppetModel {
		val grid = KeyformGrid(listOf(KeyformAxis(rig.armGeometry, floatArrayOf(first, last))), List(2) { keyIndex -> KeyformCell(intArrayOf(keyIndex), MeshDeltaForm(FloatArray(6))) })

		return model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == rig.arm) drawable.copy(geometryGrid = grid) else drawable })
	}

	@Test
	fun anObjectHiddenAtOneEndOnPurposeStaysHiddenThere() {
		val wide = empty.withRanges(-1f, 2f)

		assertEquals(listOf(0.5f, 1f, 2f), wide.pasted(armKeyedBetween(0.5f, 1f).copyOf(listOf(arm))).model.keysByParameter()[rig.armGeometry])
		assertEquals(listOf(-1f, 0f, 0.5f), wide.pasted(armKeyedBetween(0f, 0.5f).copyOf(listOf(arm))).model.keysByParameter()[rig.armGeometry])

		val neither = wide.pasted(armKeyedBetween(0.25f, 0.5f).copyOf(listOf(arm)))

		assertEquals(listOf(0.25f, 0.5f), neither.model.keysByParameter()[rig.armGeometry])
		assertTrue(!neither.matchedParameters.single { matched -> matched.used.id == rig.armGeometry }.gotEndKeys)
	}

	@Test
	fun aNarrowerRangeKeepsTheKeysOutsideItAndNamesThem() {
		val pasted = empty.withRanges(0f, 0.5f).pasted(model.copyOf(everything))

		assertEquals(model.keysByParameter(), pasted.model.keysByParameter())

		val pastRange = pasted.matchedParameters.associate { matched -> matched.used.id to matched.keysPastRange }

		assertEquals(keyed.associateWith { id -> if (id == rig.armBlend || id == rig.armLimit) emptyList() else listOf(1f) }, pastRange)
		assertTrue(pasted.matchedParameters.none { matched -> matched.gotEndKeys })
	}

	/** A range that goes past one end and stops short of the other gets a key at the first alone. */
	@Test
	fun aRangeThatIsMovedAlongGetsAKeyOnlyAtTheEndItGoesPast() {
		val pasted = empty.withRanges(0.5f, 2f).pasted(model.copyOf(listOf(arm)))
		val matched = pasted.matchedParameters.single { matched -> matched.used.id == rig.armGeometry }

		assertEquals(listOf(0f, 1f, 2f), pasted.model.keysByParameter()[rig.armGeometry])
		assertTrue(matched.gotEndKeys)
		assertEquals(listOf(0f), matched.keysPastRange)
	}

	// Parameters that are added.

	@Test
	fun aParameterThisDocumentLacksIsAddedAsItWas() {
		val document = empty.copy(parameters = listOf(model.parameter(rig.unused)))
		val pasted = document.pasted(model.copyOf(everything))

		assertEquals(document.parameters + model.parameters.filter { parameter -> parameter.id in keyed }, pasted.model.parameters)
		assertEquals(keyed.associateWith { id -> id }, pasted.addedParameters)
		assertEquals(emptyList(), pasted.matchedParameters)
		assertEquals(model.keysByParameter(), pasted.model.keysByParameter())
	}

	@Test
	fun anAddedParameterWhoseNameIsTakenIsNumbered() {
		val document = empty.copy(parameters = listOf(model.parameter(rig.unused).copy(name = "ArmOpacity")))
		val pasted = document.pasted(model.copyOf(listOf(arm)))

		assertEquals("ArmOpacity.001", pasted.model.parameter(rig.armOpacity).name)
	}

	/** Where the opened file had it, the id means what it did there, unlike that of a drawable or a deformer. */
	@Test
	fun aParameterComesBackUnderAnIdTheOpenedFileHad() {
		val pasted = empty.withParameterDeleted(rig.armGeometry).pasted(model.copyOf(listOf(arm)), opened = empty)

		assertEquals(mapOf(rig.armGeometry to rig.armGeometry), pasted.addedParameters)
	}

	@Test
	fun aParameterOfAnotherKindIsNotTheSameOne() {
		val document = empty.copy(parameters = empty.parameters.map { parameter -> if (parameter.id == rig.armBlend) parameter.copy(kind = ParameterKind.NORMAL) else parameter })
		val pasted = document.pasted(model.copyOf(listOf(arm)))
		val added = ParameterId("ArmBlend_001")

		assertEquals(mapOf(rig.armBlend to added), pasted.addedParameters)
		assertEquals(model.parameter(rig.armBlend).copy(id = added, name = "ArmBlend.001"), pasted.model.parameter(added))
		assertEquals(added, pasted.copyOfArm().blendShapes.single().parameterId)
		assertTrue(rig.armBlend !in pasted.matchedParameters.map { matched -> matched.used.id })
	}

	/** Every kind of track has to follow its parameter to the new id, a blend shape's limit included. */
	@Test
	fun addedAsNewEverythingIsKeyedOnTheNewOnes() {
		val pasted = empty.withRanges(-1f, 2f).pasted(model.copyOf(everything), MatchingParameters.AddAsNew)
		val renamed = keyed.associateWith { id -> ParameterId("${id.raw}_001") }

		assertEquals(renamed, pasted.addedParameters)
		assertEquals(emptyList(), pasted.matchedParameters)
		assertEquals(model.keysByParameter().mapKeys { (id, _) -> renamed.getValue(id) }, pasted.model.keysByParameter())
		assertEquals(keyed.map { id -> model.parameter(id).copy(id = renamed.getValue(id), name = "${id.raw}.001") }, pasted.model.parameters.drop(empty.parameters.size))
	}

	@Test
	fun aNewIdIsNeitherOneTheOpenedFileHadNorOneThatIsClaimed() {
		val opened = empty.copy(parameters = empty.parameters + model.parameter(rig.armGeometry).copy(id = ParameterId("ArmGeometry_001")))
		val pasted = empty.pasted(model.copyOf(listOf(arm)), MatchingParameters.AddAsNew, opened, claimed = setOf(ParameterId("ArmGeometry_002")))

		assertEquals(ParameterId("ArmGeometry_003"), pasted.addedParameters.getValue(rig.armGeometry))
	}

	/** The arm's parents are not pasted, so neither are the parameters only they are keyed on. */
	@Test
	fun aParameterOnlyAnUncopiedParentUsedIsNeitherAddedNorListed() {
		val none = empty.copy(parameters = emptyList()).pasted(model.copyOf(listOf(arm)))
		val expected = setOf(rig.armGeometry, rig.armOpacity, rig.armBlend, rig.armLimit)

		assertEquals(expected, none.addedParameters.keys)
		assertEquals(expected, none.model.parameters.mapTo(HashSet()) { parameter -> parameter.id })
		assertEquals(expected, empty.pasted(model.copyOf(listOf(arm))).matchedParameters.mapTo(HashSet()) { matched -> matched.used.id })
	}

	/** A parameter only an uncopied parent used counts for nothing, also when an object of this document's is keyed on it. */
	@Test
	fun onlyWhatThePastedObjectsAreKeyedOnIsListed() {
		val ownKeys = mapOf("a drawable" to rig.armGeometry, "a part" to rig.bodyOrder, "a deformer" to rig.upperPivot, "a glue" to rig.glueIntensity)

		for ((owner, id) in ownKeys) {
			val lattice = rig.keyed(id, WarpLatticeForm(FloatArray(8)), WarpLatticeForm(FloatArray(8)))
			val other = model.copy(deformers = model.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == rig.warp) deformer.copy(geometryGrid = lattice) else deformer })
			val hand = other.copyOf(listOf(SelectionTarget.Drawable(rig.hand)))

			assertTrue(id in hand.model.parameters.map { parameter -> parameter.id })
			assertEquals(emptyList(), model.pasted(hand).matchedParameters, "$owner of this document is keyed on ${id.raw}, and the pasted hand is not")
		}
	}

	/** It is what makes the choice worth offering, so it is the same whichever was chosen. */
	@Test
	fun aParameterInBothIsReportedUnderEitherChoice() {
		val copied = model.copyOf(listOf(arm))
		val armParameters = setOf(rig.armGeometry, rig.armOpacity, rig.armBlend, rig.armLimit)
		val ofTheArm = empty.copy(parameters = listOf(model.parameter(rig.armOpacity)))
		val documents =
			mapOf(
				"the arm's opacity parameter" to (ofTheArm to true),
				"no parameter" to (empty.copy(parameters = emptyList()) to false),
				"one by that id of another kind" to (ofTheArm.copy(parameters = listOf(model.parameter(rig.armOpacity).copy(kind = ParameterKind.BLEND_SHAPE))) to false),
				"only ones the arm's uncopied parents are keyed on" to (empty.copy(parameters = model.parameters.filter { parameter -> parameter.id !in armParameters }) to false),
			)

		for ((has, expected) in documents) {
			for (rule in MatchingParameters.entries) {
				assertEquals(expected.second, expected.first.pasted(copied, rule).hasMatchingParameters, "a document with $has, $rule")
			}
		}

		assertTrue(!model.withObjectsPasted(copied, PasteLanding.WhereCopiedFrom) { _, unwrapped, _ -> unwrapped }.hasMatchingParameters, "the document it was copied in")
	}

	// The Parameters panel.

	private fun leaf(id: ParameterId) = ParameterNode.Param(id)

	private fun group(id: String, name: String, vararg children: ParameterNode) = ParameterNode.Group(ParameterGroupId(id), name, initiallyOpen = false, children = children.toList())

	private val armLeaves = listOf(leaf(rig.armBlend), leaf(rig.armLimit))

	/** This document's parameter that is in no group of its own. */
	private val own = Parameter(ParameterId("Own"), "Own", 0f, 1f, 0f)

	@Test
	fun addedParametersGoIntoTheGroupOfTheSameName() {
		val document = empty.copy(parameters = listOf(own), parameterTree = listOf(group("outer", "Outer", group("inner", "arm", leaf(own.id))), group("second", "arm")))
		val pasted = document.pasted(model.copyOf(listOf(arm)))

		assertEquals(
			listOf(group("outer", "Outer", group("inner", "arm", leaf(own.id), leaf(rig.armGeometry), leaf(rig.armOpacity))), group("second", "arm")) + armLeaves,
			pasted.model.parameterTree,
		)
	}

	@Test
	fun withNoGroupOfThatNameTheyGetANewOneAtTheEnd() {
		val taken = group("ParamGroup", "Face", leaf(own.id))
		val pasted = empty.copy(parameters = listOf(own), parameterTree = listOf(taken)).pasted(model.copyOf(listOf(arm)))

		assertEquals(
			listOf(taken, group("ParamGroup2", "arm", leaf(rig.armGeometry), leaf(rig.armOpacity)).copy(initiallyOpen = true)) + armLeaves,
			pasted.model.parameterTree,
		)
	}

	@Test
	fun onlyTheNearestGroupCounts() {
		val nested = model.copy(parameterTree = listOf(group("outer", "Outer", group("inner", "Inner", leaf(rig.armGeometry)), leaf(rig.armOpacity))) + model.parameterTree.drop(1))
		val pasted = empty.copy(parameters = listOf(own), parameterTree = listOf(group("mine", "Outer"), leaf(own.id))).pasted(nested.copyOf(listOf(arm)))

		assertEquals(
			listOf(group("mine", "Outer", leaf(rig.armOpacity)), leaf(own.id), group("ParamGroup", "Inner", leaf(rig.armGeometry)).copy(initiallyOpen = true)) + armLeaves,
			pasted.model.parameterTree,
		)
	}

	/** Without groups the panel shows the plain list, which goes on only as long as nothing brings a group. */
	@Test
	fun aPanelWithNoGroupsIsListedOnceAGroupIsAdded() {
		val ungrouped = model.copy(parameterTree = emptyList())
		val document = empty.copy(parameters = listOf(own))

		assertEquals(emptyList(), document.pasted(ungrouped.copyOf(listOf(arm))).model.parameterTree)
		assertEquals(leaf(own.id), document.pasted(model.copyOf(listOf(arm))).model.parameterTree.first())
	}

	@Test
	fun aLinkIsKeptWhenBothItsParametersWereAdded() {
		val document = empty.copy(parameters = listOf(own))

		assertEquals(listOf(ParameterLink(rig.armGeometry, rig.armOpacity)), document.pasted(model.copyOf(listOf(arm))).model.parameterLinks)
		assertEquals(
			listOf(ParameterLink(ParameterId("ArmGeometry_001"), ParameterId("ArmOpacity_001"))),
			empty.pasted(model.copyOf(listOf(arm)), MatchingParameters.AddAsNew).model.parameterLinks,
		)
		assertEquals(emptyList(), empty.withParameterDeleted(rig.armOpacity).pasted(model.copyOf(listOf(arm))).model.parameterLinks, "one of the two is this document's")
	}

	/** Held to the arm's opacity track so that the test says which channel it means. */
	@Test
	fun aTrackThatIsExtendedKeepsItsChannel() {
		val opacity = assertNotNull(empty.withRanges(-1f, 2f).pasted(model.copyOf(listOf(arm))).copyOfArm().channelGrids[FormChannel.OPACITY])

		assertEquals(listOf(-1f, 0f, 1f, 2f), opacity.axes.single().keys.toList())
	}
}