package org.umamo.edit.weight

import org.umamo.edit.EditorSession
import org.umamo.edit.OperatorParameter
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.WeightTool
import org.umamo.edit.withParameter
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
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.skinProblems
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The tools that rework weights, run through the session: which group of each drawable they work on, the settings the
 * strip runs them again with, the one step they record, and what they are held by.
 *
 * The rig is two two-triangle meshes under a head bone, the corners v0 to v3 with an edge between every pair but v0 and
 * v3.  The strip has v0 under an upper bone, v3 under a lower one, v1 on both, and v2 left to its parent.  The sleeve has
 * v0 half under the upper bone and a quarter under the lower one.
 */
class WeightToolEditsTest {
	private val head = DeformerId("head")
	private val upper = DeformerId("upper")
	private val lower = DeformerId("lower")
	private val strip = DrawableId("strip")
	private val sleeve = DrawableId("sleeve")
	private val everyVertex = intArrayOf(0, 1, 2, 3)
	private val bothMeshes = listOf(WeightTarget(strip, everyVertex), WeightTarget(sleeve, everyVertex))

	/** The groups a tool asked for a place to join at, in the order it asked. */
	private val restsAsked = ArrayList<Pair<DrawableId, DeformerId>>()

	/**
	 * A place at hand for every vertex that joins, with the request noted.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @param DeformerId deformerId The group's deformer.
	 * @return FloatArray The rests.
	 */
	private fun joinRests(drawableId: DrawableId, deformerId: DeformerId): FloatArray {
		restsAsked.add(drawableId to deformerId)

		return FloatArray(8) { componentIndex -> 500f + componentIndex }
	}

	/**
	 * An influence whose members rest at their own index.
	 *
	 * @param DeformerId deformerId The deformer.
	 * @param IntArray   vertices   The member vertices, ascending.
	 * @param FloatArray weights    One weight per member.
	 * @return SkinInfluence The influence.
	 */
	private fun influence(deformerId: DeformerId, vertices: IntArray, weights: FloatArray): SkinInfluence =
		SkinInfluence(deformerId, vertices, weights, FloatArray(vertices.size * 2) { componentIndex -> vertices[componentIndex / 2].toFloat() })

	/**
	 * One of the rig's meshes.
	 *
	 * @param DrawableId  id   The drawable.
	 * @param SkinBinding skin Its skin.
	 * @return Drawable The drawable.
	 */
	private fun mesh(id: DrawableId, skin: SkinBinding): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = head,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f, 2f, 2f), floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f), intArrayOf(0, 1, 2, 1, 3, 2)),
			geometryGrid = null,
			skin = skin,
		)

	/**
	 * An unkeyed bone.
	 *
	 * @param DeformerId  id     The bone.
	 * @param DeformerId? parent The deformer it hangs from.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, parent: DeformerId?): Deformer.Rotation =
		Deformer.Rotation(id = id, name = id.raw, parent = parent, partId = null, baseAngle = 0f, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, 0f, 0f, 1f)))))

	private val rig =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = listOf(bone(head, null), bone(upper, head), bone(lower, upper)),
			drawables =
				listOf(
					mesh(strip, SkinBinding(listOf(influence(upper, intArrayOf(0, 1), floatArrayOf(1f, 0.5f)), influence(lower, intArrayOf(1, 3), floatArrayOf(0.5f, 1f))))),
					mesh(sleeve, SkinBinding(listOf(influence(upper, intArrayOf(0), floatArrayOf(0.5f)), influence(lower, intArrayOf(0), floatArrayOf(0.25f))))),
				),
			rootChildren = listOf(OrgChild.Drawable(strip), OrgChild.Drawable(sleeve)),
			rootPartId = null,
		)

	/**
	 * Asserts what a vertex's groups hold of it, and that every skin in the session breaks none of a skin's rules.
	 *
	 * @param Map<DeformerId, Float> expected    The weights by deformer.
	 * @param EditorSession          session     The session.
	 * @param DrawableId             drawableId  The drawable.
	 * @param Int                    vertexIndex The vertex.
	 * @param String?                message     What is being checked.
	 */
	private fun assertWeights(expected: Map<DeformerId, Float>, session: EditorSession, drawableId: DrawableId, vertexIndex: Int, message: String? = null) {
		val actual = assertNotNull(session.model.value.drawables.first { drawable -> drawable.id == drawableId }.skin).weightsAt(vertexIndex).associate { entry -> entry.deformerId to entry.weight }

		assertEquals(expected.keys, actual.keys, message)

		for ((deformerId, weight) in expected) {
			assertEquals(weight, actual.getValue(deformerId), 1e-6f, "$message: $deformerId on vertex $vertexIndex of $drawableId")
		}

		for (drawable in session.model.value.drawables) {
			assertEquals(emptyList(), drawable.skinProblems(), drawable.id.raw)
		}
	}

	private fun steps(session: EditorSession): Int = session.historyView.value.steps.size

	@Test
	fun aToolWorksOnEachDrawablesOwnActiveGroupInOneStep() {
		val session = EditorSession(rig)
		session.setAutoNormalize(false)
		session.setActiveVertexGroup(sleeve, VertexGroupRef.OfDeformer(lower))
		val before = steps(session)

		assertTrue(session.runWeightTool(bothMeshes, WeightTool.Levels(gain = 0.5f), areaId = "area", joinRestsOf = ::joinRests))

		assertWeights(mapOf(upper to 0.5f), session, strip, 0, "the strip's active group is its first")
		assertWeights(mapOf(upper to 0.25f, lower to 0.5f), session, strip, 1)
		assertWeights(mapOf(lower to 1f), session, strip, 3, "the other group is not worked on")
		assertWeights(mapOf(upper to 0.5f, lower to 0.125f), session, sleeve, 0, "and the sleeve's is the one made active")
		assertEquals(before + 1, steps(session))
		assertEquals("change.weight.levels", session.historyView.value.steps.last().labelKey)

		val shown = assertNotNull(session.adjustableOperation.value)

		assertEquals("area", shown.areaId)
		assertEquals(weightToolParameters(WeightTool.Levels(gain = 0.5f), WeightSubset.ActiveGroup), shown.parameters)

		session.undo()

		assertSame(rig, session.model.value, "one undo takes it all back")
	}

	/** A changed row, the Subset or a setting, runs the tool again from where it started. */
	@Test
	fun theStripRunsTheToolAgainFromWhereItStarted() {
		val session = EditorSession(rig)
		session.setAutoNormalize(false)
		session.runWeightTool(bothMeshes, WeightTool.Levels(gain = 0.5f), joinRestsOf = ::joinRests)
		val before = steps(session)

		session.adjustLastOperation(weightToolParameters(WeightTool.Levels(gain = 0.5f), WeightSubset.AllGroups))

		assertWeights(mapOf(upper to 0.25f, lower to 0.25f), session, strip, 1, "a half of each, not a half of a half")
		assertWeights(mapOf(lower to 0.5f), session, strip, 3)
		assertWeights(mapOf(upper to 0.25f, lower to 0.125f), session, sleeve, 0)

		session.adjustLastOperation(weightToolParameters(WeightTool.Levels(offset = 0.25f), WeightSubset.ActiveGroup))

		assertWeights(mapOf(upper to 0.75f, lower to 0.25f), session, strip, 1, "the lower bone gives way only as far as the sum has to come down")
		assertWeights(mapOf(lower to 1f), session, strip, 3)
		assertEquals(before, steps(session), "the step was amended in place")
	}

	/** Levels starts at settings that do nothing, so its rows have to show for it to be of any use. */
	@Test
	fun aToolThatChangesNothingShowsItsRowsAndRecordsAStepOnceOneOfThemDoes() {
		val session = EditorSession(rig)
		val before = steps(session)

		assertFalse(session.runWeightTool(bothMeshes, WeightTool.Levels(), joinRestsOf = ::joinRests))
		assertSame(rig, session.model.value)
		assertEquals(before, steps(session))

		val shown = assertNotNull(session.adjustableOperation.value).parameters
		val gain = shown.filterIsInstance<OperatorParameter.FloatParameter>().single { parameter -> parameter.key == WeightParameterKeys.GAIN }
		session.adjustLastOperation(shown.withParameter(WeightParameterKeys.GAIN, gain.copy(value = 0.5f)))

		assertEquals(before + 1, steps(session))
		assertWeights(mapOf(upper to 0.25f, lower to 0.75f), session, strip, 1)
	}

	/** Smooth reads the mesh's own edges, and asks for a place only in the groups vertices are to join. */
	@Test
	fun smoothFollowsTheMeshsEdgesAndSpreadsToTheVerticesBesideTheGroup() {
		val session = EditorSession(rig)

		session.runWeightTool(listOf(WeightTarget(strip, everyVertex)), WeightTool.Smooth(), joinRestsOf = ::joinRests)

		assertWeights(mapOf(upper to 0.625f), session, strip, 0, "v0 has v1's half and v2's nothing beside it")
		assertWeights(mapOf(upper to 0.25f + 0.5f / 3f, lower to 0.75f - 0.5f / 3f), session, strip, 1, "v1 has an edge to each of the others")
		assertWeights(mapOf(upper to 0.25f), session, strip, 2)
		assertWeights(mapOf(upper to 0.125f, lower to 0.875f), session, strip, 3, "v3 has no edge to v0")
		assertEquals(listOf(strip to upper), restsAsked, "the lower bone's group was not worked on")

		restsAsked.clear()
		session.adjustLastOperation(weightToolParameters(WeightTool.Smooth(), WeightSubset.AllGroups))

		assertEquals(setOf(strip to upper, strip to lower), restsAsked.toSet())
		assertEquals(2, restsAsked.size, "once each")
		assertWeights(mapOf(upper to 0.125f, lower to 0.625f), session, strip, 3)
	}

	/** With the parent's share active a tool reworks what the bones leave, and they are scaled around it. */
	@Test
	fun aToolOnTheParentsShareScalesTheBones() {
		val session = EditorSession(rig)
		session.setActiveVertexGroup(sleeve, VertexGroupRef.ParentShare)

		session.runWeightTool(listOf(WeightTarget(sleeve, everyVertex)), WeightTool.Invert(), joinRestsOf = ::joinRests)

		assertWeights(mapOf(upper to 0.5f / 3f, lower to 0.25f / 3f), session, sleeve, 0, "the parent's quarter became three")
		assertEquals(emptyList(), restsAsked, "the parent has no group to join")

		session.adjustLastOperation(weightToolParameters(WeightTool.Invert(), WeightSubset.AllGroups))

		assertEquals(listOf(sleeve to upper, sleeve to lower), restsAsked, "over all groups it is the bones that are inverted, and the other vertices join them")
		assertWeights(mapOf(upper to 0.5f / 1.25f, lower to 0.75f / 1.25f), session, sleeve, 0)
	}

	/** The locks and Auto Normalize are the ones the tool first ran with, so a changed row changes that row alone. */
	@Test
	fun aToolIsHeldByTheLocksAndAutoNormalizeItStartedWith() {
		val session = EditorSession(rig)
		session.setVertexGroupLocked(sleeve, lower, true)

		session.runWeightTool(listOf(WeightTarget(sleeve, everyVertex)), WeightTool.Normalize, WeightSubset.AllGroups, joinRestsOf = ::joinRests)

		assertWeights(mapOf(upper to 0.75f, lower to 0.25f), session, sleeve, 0, "the upper bone's 1 is held to what the locked quarter leaves")

		session.setVertexGroupLocked(sleeve, lower, false)
		session.adjustLastOperation(weightToolParameters(WeightTool.Normalize, WeightSubset.ActiveGroup))

		assertWeights(mapOf(upper to 0.75f, lower to 0.25f), session, sleeve, 0, "unlocking it since does not change what the row runs with")
	}

	@Test
	fun everyToolsRowsReadBackAsTheToolThatShowedThem() {
		val changed =
			listOf(
				WeightTool.Normalize to WeightTool.Normalize,
				WeightTool.Invert(addWeights = false, removeWeights = true) to WeightTool.Invert(addWeights = true, removeWeights = false),
				WeightTool.Clean(limit = 0.25f, keepSingle = true) to WeightTool.Clean(),
				WeightTool.Quantize(steps = 7) to WeightTool.Quantize(),
				WeightTool.Levels(offset = -0.5f, gain = 3f) to WeightTool.Levels(),
				WeightTool.Smooth(factor = 0.75f, iterations = 5, expand = -0.25f) to WeightTool.Smooth(),
			)

		for ((shown, ranFirst) in changed) {
			for (subset in WeightSubset.entries) {
				val rows = weightToolParameters(shown, subset)

				assertEquals(shown, weightToolOf(rows, ranFirst))
				assertEquals(subset, weightSubsetOf(rows, WeightSubset.ActiveGroup))
				assertEquals(rows.size, rows.map { row -> row.key }.distinct().size)
			}

			assertEquals(ranFirst, weightToolOf(emptyList(), ranFirst), "an absent row is what the tool ran with")
		}

		assertEquals(WeightSubset.AllGroups, weightSubsetOf(emptyList(), WeightSubset.AllGroups))
	}
}