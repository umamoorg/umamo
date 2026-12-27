package org.umamo.edit.weight

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A bind through the session: what it acts on, its one step over every drawable, its rows on the strip, and what it says
 * it could not do.
 */
class BoneBindEditsTest {
	private val chain = setOf(LIMB_FIRST, LIMB_SECOND, LIMB_THIRD)
	private val sleeve = DrawableId("sleeve")
	private val bare = DrawableId("bare")

	/**
	 * The limb, a sleeve of the same shape beside it, and a drawable with no mesh.
	 *
	 * @param SkinBinding? skin The limb's skin.
	 * @return PuppetModel The puppet.
	 */
	private fun puppet(skin: SkinBinding? = null): PuppetModel {
		val limb = limbPuppet(skin)
		val drawables = listOf(limb.drawables.single(), limb.drawables.single().copy(id = sleeve, name = sleeve.raw, skin = null), Drawable(bare, bare.raw, LIMB_HEAD, BlendMode.Normal, emptyList(), null, null))

		return limb.copy(drawables = drawables, rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) })
	}

	/**
	 * Binds the limb and the sleeve.
	 *
	 * @param BindMethod method   How the weights are worked out.
	 * @param Set        chosen   The deformers.
	 * @param Function   reported Called with what could not be done.
	 * @return Boolean True when a step was recorded.
	 */
	private fun EditorSession.bindBoth(method: BindMethod = BindMethod.Automatic, chosen: Set<DeformerId> = chain, reported: (List<BindFindings>) -> Unit = {}): Boolean =
		bindToBones(listOf(limbToBind(), BindDrawable(sleeve, LIMB_POSITIONS, placesOf = ::limbPlaces)), chosen, method, ::limbEnvelope, areaId = "area", reported = reported)

	/**
	 * Works out the weights of the limb and the sleeve again.
	 *
	 * @param IntArray? vertices The limb's vertices to weight, or null for all of them.
	 * @return Boolean True when a step was recorded.
	 */
	private fun EditorSession.weightBothAgain(vertices: IntArray? = null): Boolean =
		runAutomaticWeights(listOf(limbToBind(vertices = vertices), BindDrawable(sleeve, LIMB_POSITIONS, placesOf = ::limbPlaces)), ::limbEnvelope, areaId = "area")

	/**
	 * A skin that gives every vertex of the limb the same weight in the first two bones' groups.
	 *
	 * @param Float weight The weight in each.
	 * @return SkinBinding The skin.
	 */
	private fun evenSkin(weight: Float): SkinBinding = SkinBinding(listOf(LIMB_FIRST, LIMB_SECOND).map { boneId -> SkinInfluence(boneId, LIMB_VERTICES, FloatArray(LIMB_VERTEX_COUNT) { weight }, limbPlaces(boneId).rests) })

	/**
	 * Holds the limb's weights in one session to another's.
	 *
	 * @param EditorSession expected The one.
	 * @param EditorSession actual   The other.
	 * @param String        label    What the case is.
	 */
	private fun assertSameWeights(expected: EditorSession, actual: EditorSession, label: String) {
		LIMB_VERTICES.forEach { vertexIndex -> assertEquals(assertNotNull(expected.skinOf(LIMB)).weightsAt(vertexIndex), assertNotNull(actual.skinOf(LIMB)).weightsAt(vertexIndex), "$label, vertex $vertexIndex") }
	}

	/**
	 * A drawable's skin as the session has it.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @return SkinBinding? The skin.
	 */
	private fun EditorSession.skinOf(drawableId: DrawableId): SkinBinding? = model.value.drawables.first { drawable -> drawable.id == drawableId }.skin

	/**
	 * How many steps the session's history holds.
	 *
	 * @return Int The count.
	 */
	private fun EditorSession.steps(): Int = historyView.value.steps.size

	@Test
	fun aBindIsOneStepOverEveryDrawableAndItsRowsRunItAgain() {
		val session = EditorSession(puppet())
		val before = session.steps()

		assertTrue(session.bindBoth())
		assertEquals(before + 1, session.steps())
		assertEquals("change.weight.bind", session.historyView.value.steps.last().labelKey)

		val record = assertNotNull(session.adjustableOperation.value)

		assertEquals(AdjustableOperationKind.BindToBones, record.kind)
		assertEquals(bindParameters(BindMethod.Automatic, WEIGHT_LIMIT_DEFAULT), record.parameters)

		for (drawableId in listOf(LIMB, sleeve)) {
			assertEquals(chain, assertNotNull(session.skinOf(drawableId)).influences.map { influence -> influence.deformerId }.toSet())
		}

		session.adjustLastOperation(bindParameters(BindMethod.Automatic, 1))

		assertTrue(LIMB_VERTICES.all { vertexIndex -> assertNotNull(session.skinOf(sleeve)).weightsAt(vertexIndex).size == 1 }, "at a limit of 1 each vertex is on one bone")

		session.adjustLastOperation(bindParameters(BindMethod.EmptyGroups, 1))

		assertTrue(assertNotNull(session.skinOf(LIMB)).influences.all { influence -> influence.memberCount == 0 }, "the method is worked out again from before the bind")
		assertEquals(before + 1, session.steps())

		session.undo()

		assertNull(session.skinOf(LIMB))
		assertNull(session.skinOf(sleeve))
	}

	@Test
	fun theNextBindKeepsTheLimitAndNotTheMethod() {
		val session = EditorSession(puppet())
		session.bindBoth()
		session.adjustLastOperation(bindParameters(BindMethod.Envelope, 3))
		session.bindBoth(chosen = setOf(LIMB_SECOND))

		assertEquals(bindParameters(BindMethod.Automatic, 3), assertNotNull(session.adjustableOperation.value).parameters)
	}

	@Test
	fun aLockedGroupStaysOnItsOwnDrawable() {
		val whole = EditorSession(puppet()).also { session -> session.bindBoth() }.skinOf(LIMB)
		val session = EditorSession(puppet(whole))
		session.setVertexGroupLocked(LIMB, LIMB_SECOND, true)
		session.bindBoth(BindMethod.Envelope)

		assertSame(assertNotNull(whole).influenceOf(LIMB_SECOND), assertNotNull(session.skinOf(LIMB)).influenceOf(LIMB_SECOND))

		session.unlockAllVertexGroups(LIMB)
		session.adjustLastOperation(bindParameters(BindMethod.Envelope, 1))

		assertSame(whole.influenceOf(LIMB_SECOND), assertNotNull(session.skinOf(LIMB)).influenceOf(LIMB_SECOND), "a changed row runs with the locks of the first run")
	}

	@Test
	fun whatCouldNotBeDoneIsReportedAfterEachRun() {
		val session = EditorSession(puppet())
		val reports = ArrayList<List<BindFindings>>()
		session.bindBoth(chosen = setOf(LIMB_FIRST, LIMB_LOOSE_WARP)) { findings -> reports.add(findings) }

		assertEquals(listOf(LIMB, sleeve), reports.single().map { finding -> finding.drawableId })
		assertTrue(reports.single().all { finding -> finding.warpsWithNoBone == listOf(LIMB_LOOSE_WARP) })

		session.adjustLastOperation(bindParameters(BindMethod.EmptyGroups, 2))

		assertEquals(2, reports.size)
		assertTrue(reports.last().all { finding -> finding.warpsWithNoBone.isEmpty() }, "asked for an empty group, the warp got what it was to get")
	}

	@Test
	fun aBindThatChangesNothingRecordsNothingAndShowsItsRows() {
		val session = EditorSession(puppet())
		session.bindBoth()
		val before = session.steps()

		assertFalse(session.bindBoth())
		assertEquals(before, session.steps())
		assertEquals(AdjustableOperationKind.BindToBones, assertNotNull(session.adjustableOperation.value).kind)
	}

	/** Bones whose envelopes hold no vertex change nothing, on a drawable with groups and on one with none. */
	@Test
	fun aBindThatReachesNoVertexRecordsNothing() {
		for (method in listOf(null, BindMethod.Automatic)) {
			val session = EditorSession(puppet())
			method?.let { first -> session.bindBoth(first) }
			val before = session.steps()
			val model = session.model.value

			assertFalse(session.bindBoth(BindMethod.Envelope, setOf(LIMB_FAR)), "after $method")
			assertEquals(before, session.steps(), "after $method")
			assertSame(model, session.model.value, "after $method")
		}
	}

	@Test
	fun automaticWeightsOfAFreshBindAreTheOnesItGave() {
		val session = EditorSession(puppet())
		session.bindBoth()
		val before = session.steps()

		assertFalse(session.weightBothAgain())
		assertEquals(before, session.steps())

		val record = assertNotNull(session.adjustableOperation.value)

		assertEquals(AdjustableOperationKind.AutomaticWeights, record.kind)
		assertEquals("change.weight.automatic", record.change.labelKey)
		assertEquals(automaticWeightsParameters(WeightSubset.AllGroups, WEIGHT_LIMIT_DEFAULT), record.parameters)
	}

	@Test
	fun automaticWeightsWorkOutTheGroupsTheDrawableHas() {
		val start = puppet(evenSkin(0.5f))
		val session = EditorSession(start)
		session.setActiveVertexGroup(LIMB, VertexGroupRef.OfDeformer(LIMB_SECOND))
		val before = session.steps()

		assertTrue(session.weightBothAgain())
		assertSameWeights(EditorSession(start).also { bound -> bound.bindBoth(chosen = setOf(LIMB_FIRST, LIMB_SECOND)) }, session, "all groups")
		assertNull(session.skinOf(sleeve), "a drawable with no group gets none")

		session.adjustLastOperation(automaticWeightsParameters(WeightSubset.ActiveGroup, WEIGHT_LIMIT_DEFAULT))

		assertSameWeights(EditorSession(start).also { bound -> bound.bindBoth(chosen = setOf(LIMB_SECOND)) }, session, "the active group")
		assertEquals(before + 1, session.steps(), "one step, whichever row it ran under last")

		session.undo()

		assertSame(start, session.model.value)
	}

	/** A drawable the bones carry whole stays off its parent, and one part way there is shared out between them. */
	@Test
	fun theParentTakesPartWhileItCarriesSomeOfTheDrawable() {
		val nearTheHead = limbVertex(1, row = 2)

		for ((weight, share) in listOf(0.5f to 0f, 0.25f to 1f)) {
			val start = puppet(evenSkin(weight))
			val session = EditorSession(start)
			session.weightBothAgain()

			val chosen = setOfNotNull(LIMB_FIRST, LIMB_SECOND, LIMB_HEAD.takeIf { share > 0f })
			assertSameWeights(EditorSession(start).also { bound -> bound.bindBoth(chosen = chosen) }, session, "at $weight in each group")
			assertEquals(share > 0f, assertNotNull(session.skinOf(LIMB)).parentWeightAt(nearTheHead) > 0.5f)
		}
	}

	@Test
	fun automaticWeightsOfTheParentsShareGiveTheParentWhatIsNearestToIt() {
		val start = puppet(evenSkin(0.5f))
		val session = EditorSession(start)
		session.setActiveVertexGroup(LIMB, VertexGroupRef.ParentShare)
		session.weightBothAgain()
		session.adjustLastOperation(automaticWeightsParameters(WeightSubset.ActiveGroup, WEIGHT_LIMIT_DEFAULT))

		assertSameWeights(EditorSession(start).also { bound -> bound.bindBoth(chosen = setOf(LIMB_HEAD)) }, session, "the parent alone")
		assertTrue(assertNotNull(session.skinOf(LIMB)).parentWeightAt(limbVertex(1, row = 2)) > 0.5f)
	}

	@Test
	fun automaticWeightsLeaveTheOtherVerticesAndTheLockedGroups() {
		val start = evenSkin(0.5f)
		val session = EditorSession(puppet(start))
		session.weightBothAgain(intArrayOf(limbVertex(1)))

		val weighted = assertNotNull(session.skinOf(LIMB))
		assertEquals(LIMB_FIRST, weighted.weightsAt(limbVertex(1)).maxBy { entry -> entry.weight }.deformerId)
		assertTrue(LIMB_VERTICES.filter { vertexIndex -> vertexIndex != limbVertex(1) }.all { vertexIndex -> weighted.weightsAt(vertexIndex) == start.weightsAt(vertexIndex) })

		val locked = EditorSession(puppet(start))
		locked.setVertexGroupLocked(LIMB, LIMB_SECOND, true)
		locked.weightBothAgain()

		assertSame(start.influenceOf(LIMB_SECOND), assertNotNull(locked.skinOf(LIMB)).influenceOf(LIMB_SECOND))
	}

	@Test
	fun aBindActsOnTheSelectedDrawablesAndDeformersInObjectMode() {
		val session = EditorSession(puppet())

		/**
		 * Selects some things, the last one active, and reads what a bind would act on.
		 *
		 * @param SelectionTarget targets The things.
		 * @return BindTargets? The targets.
		 */
		fun targetsOf(vararg targets: SelectionTarget): BindTargets? {
			session.setSelection(Selection(targets.toSet(), targets.last()))

			return session.bindTargets()
		}

		val limb = SelectionTarget.Drawable(LIMB)
		val second = SelectionTarget.Deformer(LIMB_SECOND)
		val both = assertNotNull(targetsOf(second, SelectionTarget.Deformer(LIMB_WARP), SelectionTarget.Deformer(LIMB_FIRST), SelectionTarget.Drawable(sleeve), SelectionTarget.Drawable(bare), limb), "whichever is active")

		assertEquals(listOf(LIMB, sleeve), both.drawableIds)
		assertEquals(listOf(LIMB_FIRST, LIMB_SECOND, LIMB_WARP), both.deformerIds.toList())
		assertEquals(listOf(bare), both.withoutMesh)
		assertTrue(both.hasBone, "a bone is among them")
		assertFalse(assertNotNull(targetsOf(limb, SelectionTarget.Deformer(LIMB_WARP))).hasBone, "a warp is no bone")

		val nothingToWeight = assertNotNull(targetsOf(SelectionTarget.Drawable(bare), second))

		assertTrue(nothingToWeight.drawableIds.isEmpty())
		assertEquals(listOf(bare), nothingToWeight.withoutMesh)
		assertNull(targetsOf(limb), "with no deformer there is nothing to bind to")
		assertNull(targetsOf(second), "and with no drawable nothing to bind")

		assertNotNull(targetsOf(limb, second))
		session.setMode(EditorMode.Pose)
		assertNull(session.bindTargets())
	}
}