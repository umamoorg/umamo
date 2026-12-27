package org.umamo.ui.transform

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.NoticePlacement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.WeightTool
import org.umamo.edit.weight.WeightEditRules
import org.umamo.edit.weight.WeightSubset
import org.umamo.edit.weight.WeightVertex
import org.umamo.edit.weight.addVertexGroup
import org.umamo.edit.weight.limitTotalParameters
import org.umamo.edit.weight.weightEditDrawableId
import org.umamo.edit.weight.weightToolParameters
import org.umamo.edit.weight.weightsAt
import org.umamo.edit.weight.withGroup
import org.umamo.edit.weight.withGroupWeights
import org.umamo.render.eval.parentSpaceAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.skinProblems
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests rest positions when a vertex joins a vertex group on the skin rig: the strip's last vertex belongs only
 * to the lower bone, so assigning it to the upper bone makes it join.  It must stay put at the default pose and
 * follow the weighted sum of its bones when posed.
 */
class VertexGroupRestsTest {
	private val tolerance = 2e-3f
	private val lastVertex = 3
	private val flat = DeformerId("flat")

	/**
	 * A session in Edit mode over the rig's strip with the given vertices selected.
	 *
	 * @param PuppetModel model    The rig.
	 * @param Int         vertices The strip's vertices to select.
	 * @return EditorSession The session.
	 */
	private fun editing(model: PuppetModel, vararg vertices: Int): EditorSession {
		val session = EditorSession(model.copy(rootChildren = model.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }))
		val owner = ElementOwner.Drawable(SkinTestRig.strip)
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to vertices.mapTo(LinkedHashSet<MeshElement>()) { vertexIndex -> MeshElement.Vertex(vertexIndex) })))
		assertEquals(SkinTestRig.strip, session.weightEditDrawableId(), "the session edits the strip")

		return session
	}

	/**
	 * Asserts two interleaved position arrays agree at one vertex.
	 *
	 * @param FloatArray expected    The expected positions.
	 * @param FloatArray actual      The positions to check.
	 * @param Int        vertexIndex The vertex.
	 * @param String     label       What is being compared.
	 */
	private fun assertSamePlace(expected: FloatArray, actual: FloatArray, vertexIndex: Int, label: String) {
		for (component in 0..1) {
			val index = vertexIndex * 2 + component

			assertTrue(abs(expected[index] - actual[index]) <= tolerance, "$label, vertex $vertexIndex component $component: expected ${expected[index]} and was ${actual[index]}")
		}
	}

	/** Every vertex's rest under a deformer is the place the default pose draws it, read back through that deformer. */
	@Test
	fun aRestUnderADeformerIsWhereTheDefaultPoseDrawsTheVertex() {
		val model = SkinTestRig.model()
		val drawn = SkinTestRig.worldOf(model, SkinTestRig.strip, emptyMap())

		for (deformerId in listOf(SkinTestRig.upper, SkinTestRig.lower, SkinTestRig.cage)) {
			val rests = assertNotNull(vertexGroupRestsOf(model, SkinTestRig.strip, deformerId), "$deformerId is drawn at the default pose")
			val throughTheDeformer = assertNotNull(parentSpaceAt(model, deformerId)).localToWorld(rests)

			for (vertexIndex in 0..3) {
				assertSamePlace(drawn, throughTheDeformer, vertexIndex, "through $deformerId")
			}
		}

		assertNull(vertexGroupRestsOf(model, SkinTestRig.strip, DeformerId("absent")))
	}

	/** The joined vertex stands still at the default pose and follows both of its bones by their weights at every other. */
	@Test
	fun aVertexThatJoinsStandsStillAtRestAndFollowsItsBonesWhenTheyTurn() {
		val model = SkinTestRig.model()
		val session = editing(model, lastVertex)
		session.setActiveVertexGroup(SkinTestRig.strip, VertexGroupRef.OfDeformer(SkinTestRig.upper))
		session.setVertexGroupWeight(0.25f)
		val joinRest = assertNotNull(vertexGroupRestsOf(model, SkinTestRig.strip, SkinTestRig.upper)).copyOfRange(lastVertex * 2, lastVertex * 2 + 2)

		session.assignSelectedToVertexGroup("area")

		val edited = session.model.value
		val strip = edited.drawables.single { drawable -> drawable.id == SkinTestRig.strip }
		val weights = assertNotNull(strip.skin).weightsAt(lastVertex).associate { entry -> entry.deformerId to entry.weight }

		assertEquals(mapOf(SkinTestRig.upper to 0.25f, SkinTestRig.lower to 0.75f), weights, "Auto Normalize has the lower bone fill what the upper one leaves")
		assertEquals(emptyList(), strip.skinProblems())
		assertEquals("area", session.adjustableOperation.value?.areaId, "the Assign is on the strip where it was asked to show")

		for (pose in SkinTestRig.poses) {
			val before = SkinTestRig.worldOf(model, SkinTestRig.strip, pose)
			val after = SkinTestRig.worldOf(edited, SkinTestRig.strip, pose)

			for (vertexIndex in 0 until lastVertex) {
				assertSamePlace(before, after, vertexIndex, "a vertex that was not assigned, at $pose")
			}

			// The lower bone's share of the vertex is the lower share drawable's last vertex, as it ever was.
			val underLower = SkinTestRig.worldOf(model, SkinTestRig.lowerShare, pose).copyOfRange(4, 6)
			val underUpper = assertNotNull(parentSpaceAt(edited, SkinTestRig.upper, pose)).localToWorld(joinRest)
			val expected = after.copyOf()
			expected[lastVertex * 2] = 0.25f * underUpper[0] + 0.75f * underLower[0]
			expected[lastVertex * 2 + 1] = 0.25f * underUpper[1] + 0.75f * underLower[1]

			assertSamePlace(expected, after, lastVertex, "the joined vertex at $pose")
		}

		assertSamePlace(SkinTestRig.worldOf(model, SkinTestRig.strip, emptyMap()), SkinTestRig.worldOf(edited, SkinTestRig.strip, emptyMap()), lastVertex, "the joined vertex at the default pose")
		assertTrue(SkinTestRig.poses.any { pose -> movedApart(model, edited, pose) }, "and some pose shows the upper bone's pull, or the test proves nothing")
	}

	/**
	 * Whether the strip's last vertex is drawn somewhere else at [pose] after the edit than before it.
	 *
	 * @param PuppetModel             before The rig before the edit.
	 * @param PuppetModel             after  The rig after it.
	 * @param Map<ParameterId, Float> pose   The pose.
	 * @return Boolean True when the vertex moved by more than the tolerance.
	 */
	private fun movedApart(before: PuppetModel, after: PuppetModel, pose: Map<ParameterId, Float>): Boolean {
		val was = SkinTestRig.worldOf(before, SkinTestRig.strip, pose)
		val now = SkinTestRig.worldOf(after, SkinTestRig.strip, pose)

		return abs(was[lastVertex * 2] - now[lastVertex * 2]) > tolerance * 10 || abs(was[lastVertex * 2 + 1] - now[lastVertex * 2 + 1]) > tolerance * 10
	}

	/** A deformer the default pose does not draw has no space to read a rest back through, so no vertex joins its group. */
	@Test
	fun noVertexJoinsAGroupWhoseDeformerIsNotDrawn() {
		val unshaped = DeformerId("unshaped")
		val rig = SkinTestRig.model()
		val model = rig.copy(deformers = rig.deformers + Deformer.Warp(id = unshaped, name = "Unshaped Warp", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null))

		assertNull(vertexGroupRestsOf(model, SkinTestRig.strip, unshaped))

		val session = editing(model, lastVertex)
		assertTrue(session.addVertexGroup(SkinTestRig.strip, unshaped))
		val withGroup = session.model.value

		session.assignSelectedToVertexGroup(null)

		assertSame(withGroup, session.model.value, "nothing was assigned")
		assertEquals("notice.weights.groupNotDrawn", session.notice.value?.messageKey)
		assertEquals(listOf("Unshaped Warp"), session.notice.value?.arguments, "the notice names the deformer")
		assertEquals(NoticePlacement.NearCursor, session.notice.value?.placement)
	}

	/**
	 * The skin rig with an extra zero-scaled bone whose pivot sits on the strip's last vertex.
	 *
	 * @return PuppetModel The rig.
	 */
	private fun withFlatBone(): PuppetModel {
		val rig = SkinTestRig.model()
		val bone = Deformer.Rotation(id = flat, name = "Flat Bone", parent = null, partId = null, baseAngle = 0f, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(190f, 110f, 0f, 0f)))), length = 60f)

		return rig.copy(deformers = rig.deformers + bone)
	}

	/** A bone scaled to nothing reaches no vertex, the one on its pivot included, so none joins its group, and a notice says why. */
	@Test
	fun noVertexJoinsABoneScaledToNothing() {
		val model = withFlatBone()
		val rests = assertNotNull(vertexGroupRestsOf(model, SkinTestRig.strip, flat), "the default pose draws the bone")

		assertTrue(rests.all { coordinate -> coordinate.isNaN() }, "no vertex has a place under it: ${rests.toList()}")

		val session = editing(model, 0, lastVertex)
		assertTrue(session.addVertexGroup(SkinTestRig.strip, flat))
		val withGroup = session.model.value

		session.assignSelectedToVertexGroup(null)

		assertSame(withGroup, session.model.value, "nothing was assigned")
		assertEquals("notice.weights.groupOutOfReach", session.notice.value?.messageKey)
		assertEquals(listOf("Flat Bone"), session.notice.value?.arguments, "the notice names the deformer")
		assertEquals(NoticePlacement.NearCursor, session.notice.value?.placement)
	}

	/** A tool that would put vertices in a group whose bone cannot reach them leaves them out and says so once. */
	@Test
	fun aToolOverABoneScaledToNothingSaysSoOnce() {
		val session = editing(withFlatBone(), 0, lastVertex)
		assertTrue(session.addVertexGroup(SkinTestRig.strip, flat))
		val withGroup = session.model.value

		session.runWeightToolOnSelection(WeightTool.Invert(), null)

		assertSame(withGroup, session.model.value, "no vertex could join")
		val notice = assertNotNull(session.notice.value)
		assertEquals("notice.weights.groupOutOfReach", notice.messageKey)

		session.adjustLastOperation(weightToolParameters(WeightTool.Invert(removeWeights = false), WeightSubset.ActiveGroup))

		assertEquals(notice.serial, session.notice.value?.serial, "the rerun knows it already")
	}

	/** A copy into a group whose bone cannot reach the vertex leaves the vertex as it was and says so. */
	@Test
	fun aCopyIntoABoneScaledToNothingSaysSo() {
		val rig = withFlatBone()
		val strip = rig.drawables.single { drawable -> drawable.id == SkinTestRig.strip }
		val skin = assertNotNull(strip.skin).withGroup(flat).withGroupWeights(flat, intArrayOf(1), 4, WeightEditRules(autoNormalize = false), FloatArray(8)) { _, _ -> 0.25f }
		val session = editing(rig.copy(drawables = rig.drawables.map { drawable -> if (drawable.id == SkinTestRig.strip) drawable.copy(skin = skin) else drawable }), 1, lastVertex)

		session.copyVertexWeightToSelected(WeightVertex(SkinTestRig.strip, 1), flat)

		assertNull(weightIn(session, flat, lastVertex))
		assertEquals("notice.weights.groupOutOfReach", session.notice.value?.messageKey)
	}

	/**
	 * The strip's rig with a warp beside it whose lattice folds back over itself.
	 *
	 * @param DeformerId folded  The warp's id.
	 * @param Int        rows    The lattice's rows.
	 * @param Int        columns The lattice's columns.
	 * @param FloatArray lattice The lattice's points on the canvas, x then y.
	 * @return PuppetModel The rig with the warp.
	 */
	private fun withFoldedWarp(folded: DeformerId, rows: Int, columns: Int, lattice: FloatArray): PuppetModel {
		val rig = SkinTestRig.model()
		val warp = Deformer.Warp(id = folded, name = "Folded Warp", parent = null, partId = null, rows = rows, columns = columns, isQuadTransform = true, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(lattice)))))

		return rig.copy(deformers = rig.deformers + warp)
	}

	/** Which of the strip's four vertices have no place in a deformer's space. */
	private fun unreached(model: PuppetModel, deformerId: DeformerId): List<Boolean> {
		val rests = assertNotNull(vertexGroupRestsOf(model, SkinTestRig.strip, deformerId))

		return (0..3).map { vertexIndex -> rests[vertexIndex * 2].isNaN() && rests[vertexIndex * 2 + 1].isNaN() }
	}

	/** A miss up or down the canvas counts as one across it does: the lattice runs down to 100 and back up to 50. */
	@Test
	fun aVertexBelowAFoldedWarpsReachHasNoPlaceInIt() {
		val folded = DeformerId("folded")
		val model = withFoldedWarp(folded, rows = 2, columns = 1, lattice = floatArrayOf(0f, 0f, 200f, 0f, 0f, 100f, 200f, 100f, 0f, 50f, 200f, 50f))

		assertEquals(listOf(false, true, false, true), unreached(model, folded))
	}

	/** A warp folded back short of the strip's far end takes the vertices it reaches, which stand still, and leaves out the others. */
	@Test
	fun aVertexOutOfAFoldedWarpsReachStaysOutAlone() {
		val folded = DeformerId("folded")
		// The lattice runs right to 150 and back to 100, so the strip's vertices at 160 and 190 lie past its fold.
		val model = withFoldedWarp(folded, rows = 1, columns = 2, lattice = floatArrayOf(0f, 0f, 150f, 0f, 100f, 0f, 0f, 200f, 150f, 200f, 100f, 200f))

		assertEquals(listOf(false, false, true, true), unreached(model, folded))

		val session = editing(model, 0, lastVertex)
		assertTrue(session.addVertexGroup(SkinTestRig.strip, folded))
		session.setVertexGroupWeight(0.25f)

		session.assignSelectedToVertexGroup(null)

		assertEquals(0.25f, weightIn(session, folded, 0))
		assertSamePlace(SkinTestRig.worldOf(model, SkinTestRig.strip, emptyMap()), SkinTestRig.worldOf(session.model.value, SkinTestRig.strip, emptyMap()), 0, "the vertex that joined, at the default pose")
		assertNull(weightIn(session, folded, lastVertex))
		assertEquals("notice.weights.groupOutOfReach", session.notice.value?.messageKey)
		assertEquals(listOf("Folded Warp"), session.notice.value?.arguments)

		val withinReach = editing(model, 0, 1)
		assertTrue(withinReach.addVertexGroup(SkinTestRig.strip, folded))
		withinReach.assignSelectedToVertexGroup(null)

		assertNotNull(weightIn(withinReach, folded, 1))
		assertNull(withinReach.notice.value, "a vertex that was not to join is not reported")
	}

	/** A weight set on vertices that are all in the group already needs no rest, and says nothing. */
	@Test
	fun assigningToMembersAloneNeedsNoRest() {
		val session = editing(SkinTestRig.model(), 1, 2)
		session.setActiveVertexGroup(SkinTestRig.strip, VertexGroupRef.OfDeformer(SkinTestRig.lower))
		session.setVertexGroupWeight(1f)

		session.assignSelectedToVertexGroup(null)

		val skin = assertNotNull(session.model.value.drawables.single { drawable -> drawable.id == SkinTestRig.strip }.skin)

		for (vertexIndex in 1..2) {
			assertEquals(mapOf(SkinTestRig.upper to 0f, SkinTestRig.lower to 1f), skin.weightsAt(vertexIndex).associate { entry -> entry.deformerId to entry.weight })
		}

		assertNull(session.notice.value)
	}

	/** A member of a group whose deformer is not drawn still takes a weight, and the notice is for a vertex that cannot join. */
	@Test
	fun aMemberOfAGroupThatIsNotDrawnStillTakesAWeight() {
		val unshaped = DeformerId("unshaped")
		val rig = SkinTestRig.model()
		val strip = rig.drawables.single { drawable -> drawable.id == SkinTestRig.strip }
		val vertexCount = assertNotNull(strip.mesh).vertexCount
		val skin = assertNotNull(strip.skin).withGroup(unshaped).withGroupWeights(unshaped, intArrayOf(lastVertex), vertexCount, WeightEditRules(autoNormalize = false), FloatArray(vertexCount * 2)) { _, _ -> 0.25f }
		val model =
			rig.copy(
				deformers = rig.deformers + Deformer.Warp(id = unshaped, name = "Unshaped Warp", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null),
				drawables = rig.drawables.map { drawable -> if (drawable.id == SkinTestRig.strip) drawable.copy(skin = skin) else drawable },
			)
		val memberAlone = editing(model, lastVertex)
		memberAlone.setActiveVertexGroup(SkinTestRig.strip, VertexGroupRef.OfDeformer(unshaped))
		memberAlone.setVertexGroupWeight(0.5f)

		memberAlone.assignSelectedToVertexGroup(null)

		assertEquals(0.5f, weightIn(memberAlone, unshaped, lastVertex))
		assertNull(memberAlone.notice.value, "every selected vertex was in the group already")

		val withAnOutsider = editing(model, 0, lastVertex)
		withAnOutsider.setActiveVertexGroup(SkinTestRig.strip, VertexGroupRef.OfDeformer(unshaped))
		withAnOutsider.setVertexGroupWeight(0.75f)

		withAnOutsider.assignSelectedToVertexGroup(null)

		assertEquals(0.75f, weightIn(withAnOutsider, unshaped, lastVertex), "the member still takes the weight")
		assertNull(weightIn(withAnOutsider, unshaped, 0), "the outsider has no rest to join at")
		assertEquals("notice.weights.groupNotDrawn", withAnOutsider.notice.value?.messageKey)
	}

	/** A vertex given another's weights stands still at the default pose, in every group it joined, and in no group it left. */
	@Test
	fun aVertexGivenAnothersWeightsStandsStillAtRest() {
		val model = SkinTestRig.model()
		val session = editing(model, 0, lastVertex)
		val owner = ElementOwner.Drawable(SkinTestRig.strip)
		session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf(MeshElement.Vertex(0), MeshElement.Vertex(1), MeshElement.Vertex(lastVertex))), activeElement = ActiveMeshElement(owner, MeshElement.Vertex(1))))

		session.copyActiveVertexWeightsToSelected()

		for (vertexIndex in listOf(0, lastVertex)) {
			assertEquals(0.5f, weightIn(session, SkinTestRig.upper, vertexIndex), "vertex $vertexIndex")
			assertEquals(0.25f, weightIn(session, SkinTestRig.lower, vertexIndex), "vertex $vertexIndex")
			assertSamePlace(SkinTestRig.worldOf(model, SkinTestRig.strip, emptyMap()), SkinTestRig.worldOf(session.model.value, SkinTestRig.strip, emptyMap()), vertexIndex, "at the default pose")
		}

		assertNull(session.notice.value)

		session.undo()
		assertSame(model.drawables.first().skin, session.model.value.drawables.first().skin, "one step")
	}

	/** One group's weight copied puts a vertex in that group alone, and its others give way as they do to Assign. */
	@Test
	fun oneGroupsWeightCopiedJoinsThatGroupAlone() {
		val model = SkinTestRig.model()
		val session = editing(model, 1, lastVertex)

		session.copyVertexWeightToSelected(WeightVertex(SkinTestRig.strip, 1), SkinTestRig.upper)

		assertEquals(0.5f, weightIn(session, SkinTestRig.upper, lastVertex))
		assertEquals(0.5f, weightIn(session, SkinTestRig.lower, lastVertex), "Auto Normalize has the lower bone fill the rest")
		assertEquals(0.25f, weightIn(session, SkinTestRig.lower, 1), "the vertex it was copied from is as it was")
		assertSamePlace(SkinTestRig.worldOf(model, SkinTestRig.strip, emptyMap()), SkinTestRig.worldOf(session.model.value, SkinTestRig.strip, emptyMap()), lastVertex, "at the default pose")
	}

	/** Weights in a group whose deformer the default pose does not draw reach the vertices in it and no other, with a notice. */
	@Test
	fun aCopyIntoAGroupThatIsNotDrawnSaysSo() {
		val unshaped = DeformerId("unshaped")
		val rig = SkinTestRig.model()
		val strip = rig.drawables.single { drawable -> drawable.id == SkinTestRig.strip }
		val skin = assertNotNull(strip.skin).withGroup(unshaped).withGroupWeights(unshaped, intArrayOf(1, 2), 4, WeightEditRules(autoNormalize = false), FloatArray(8)) { vertexIndex, _ -> if (vertexIndex == 1) 0.25f else 0.125f }
		val model =
			rig.copy(
				deformers = rig.deformers + Deformer.Warp(id = unshaped, name = "Unshaped Warp", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null),
				drawables = rig.drawables.map { drawable -> if (drawable.id == SkinTestRig.strip) drawable.copy(skin = skin) else drawable },
			)
		val session = editing(model, 1, 2, lastVertex)
		session.setMeshSelection(session.meshSelection.value.copy(activeElement = ActiveMeshElement(ElementOwner.Drawable(SkinTestRig.strip), MeshElement.Vertex(1))))

		session.copyActiveVertexWeightsToSelected()

		assertEquals(0.25f, weightIn(session, unshaped, 2), "a vertex in all three groups takes the copy")
		assertNull(weightIn(session, unshaped, lastVertex))
		assertNull(weightIn(session, SkinTestRig.upper, lastVertex), "and one that cannot join them all is left whole")
		assertEquals(1f, weightIn(session, SkinTestRig.lower, lastVertex))
		assertEquals("notice.weights.groupNotDrawn", session.notice.value?.messageKey)
		assertEquals(listOf("Unshaped Warp"), session.notice.value?.arguments)
	}

	/**
	 * Smoothing spreads the upper bone's group to each drawable's last vertex, which joins at that drawable's own pose.
	 * The second strip shifts its lower bone's rest positions so each drawable needs distinct rest positions.
	 */
	@Test
	fun aVertexAToolPutsInAGroupStandsStillAtRestInEachDrawable() {
		val other = DrawableId("otherStrip")
		val rig = SkinTestRig.model()
		val strip = rig.drawables.single { drawable -> drawable.id == SkinTestRig.strip }
		val skin = assertNotNull(strip.skin)
		val shifted = SkinBinding(listOf(skin.influences[0], skin.influences[1].let { influence -> influence.copy(restPositions = FloatArray(influence.restPositions.size) { componentIndex -> influence.restPositions[componentIndex] + 7f }) }))
		val model = rig.copy(drawables = rig.drawables + strip.copy(id = other, name = other.raw, skin = shifted))
		val session = EditorSession(model.copy(rootChildren = model.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }))
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(SkinTestRig.strip), SelectionTarget.Drawable(other)), SelectionTarget.Drawable(other)))

		session.runWeightToolOnSelection(WeightTool.Smooth(), "area")

		for (drawableId in listOf(SkinTestRig.strip, other)) {
			val smoothed = session.model.value.drawables.single { drawable -> drawable.id == drawableId }

			assertEquals(setOf(SkinTestRig.upper, SkinTestRig.lower), assertNotNull(smoothed.skin).weightsAt(lastVertex).map { entry -> entry.deformerId }.toSet(), "$drawableId's last vertex joined the upper bone's group")
			assertEquals(emptyList(), smoothed.skinProblems())
			assertSamePlace(SkinTestRig.worldOf(model, drawableId, emptyMap()), SkinTestRig.worldOf(session.model.value, drawableId, emptyMap()), lastVertex, "$drawableId's last vertex at the default pose")
		}

		assertEquals("change.weight.smooth", session.historyView.value.steps.last().labelKey)
		assertEquals("area", session.adjustableOperation.value?.areaId)
		assertNull(session.notice.value, "every group is drawn")
	}

	/**
	 * The rig's strip with its first triangle under no deformer in common: v0 is on the cage and [first], v1 on [first]
	 * and the lower bone, and v2 on the lower bone and the cage, which has the least of it.  Every group's members rest
	 * where the default pose draws them.
	 *
	 * @param PuppetModel rig   The rig.
	 * @param DeformerId  first The deformer of the first two vertices.
	 * @return PuppetModel The rig with the strip weighted so.
	 */
	private fun withNoDeformerInCommon(rig: PuppetModel, first: DeformerId): PuppetModel {
		val plainRig = rig.copy(drawables = rig.drawables.map { drawable -> if (drawable.id == SkinTestRig.strip) drawable.copy(skin = null) else drawable })

		/**
		 * One bone's influence, resting where the strip is drawn with no skin.
		 *
		 * @param DeformerId deformerId The deformer.
		 * @param IntArray   vertices   The members.
		 * @param FloatArray weights    Their weights.
		 * @return SkinInfluence The influence.
		 */
		fun influence(deformerId: DeformerId, vertices: IntArray, weights: FloatArray): SkinInfluence {
			val rests = vertexGroupRestsOf(plainRig, SkinTestRig.strip, deformerId) ?: FloatArray(8)

			return SkinInfluence(deformerId, vertices, weights, FloatArray(vertices.size * 2) { componentIndex -> rests[vertices[componentIndex / 2] * 2 + componentIndex % 2] })
		}

		val skin = SkinBinding(listOf(influence(first, intArrayOf(0, 1), floatArrayOf(0.5f, 0.5f)), influence(SkinTestRig.lower, intArrayOf(1, 2, 3), floatArrayOf(0.5f, 0.75f, 1f))))

		return rig.copy(drawables = rig.drawables.map { drawable -> if (drawable.id == SkinTestRig.strip) drawable.copy(skin = skin) else drawable })
	}

	/** Limit Total draws the first triangle from the upper bone, so its third corner joins that bone's group and stands still at rest. */
	@Test
	fun aVertexLimitTotalPutsInAGroupStandsStillAtRest() {
		val model = withNoDeformerInCommon(SkinTestRig.model(), SkinTestRig.upper)
		val session = editing(model, 0, 1, 2, lastVertex)

		session.limitTotalOnSelection("area")

		assertEquals(0.25f, weightIn(session, SkinTestRig.upper, 2), "the cage's quarter is the upper bone's")
		assertEquals(0.75f, weightIn(session, SkinTestRig.lower, 2))

		val before = SkinTestRig.worldOf(model, SkinTestRig.strip, emptyMap())
		val after = SkinTestRig.worldOf(session.model.value, SkinTestRig.strip, emptyMap())

		for (vertexIndex in 0..3) {
			assertSamePlace(before, after, vertexIndex, "at the default pose")
		}

		assertEquals(emptyList(), session.model.value.drawables.single { drawable -> drawable.id == SkinTestRig.strip }.skinProblems())
		assertEquals("area", session.adjustableOperation.value?.areaId)
		assertNull(session.notice.value)

		session.adjustLastOperation(limitTotalParameters(3))
		assertNull(weightIn(session, SkinTestRig.upper, 2), "over the export's limit no triangle is read")

		session.adjustLastOperation(limitTotalParameters(2))
		assertEquals(0.25f, weightIn(session, SkinTestRig.upper, 2), "the row runs it again over the model it started on")
		assertSamePlace(before, SkinTestRig.worldOf(session.model.value, SkinTestRig.strip, emptyMap()), 2, "after the row ran it again")
	}

	/** The vertex keeps its weight among the groups it is in, so there is nothing to tell the rigger. */
	@Test
	fun limitTotalPassesOverAGroupAVertexCannotJoinWithNoNotice() {
		val unshaped = DeformerId("unshaped")
		val rig = SkinTestRig.model()
		val model = withNoDeformerInCommon(rig.copy(deformers = rig.deformers + Deformer.Warp(id = unshaped, name = "Unshaped Warp", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null)), unshaped)
		val session = editing(model, 0, 1, 2, lastVertex)

		session.limitTotalOnSelection(null)

		assertNull(weightIn(session, unshaped, 2))
		assertEquals(1f, weightIn(session, SkinTestRig.lower, 2), "the lower bone carries it whole")
		assertNull(session.notice.value)
	}

	/** A tool that would put vertices in a group the default pose does not draw says so once, and not again for each changed row. */
	@Test
	fun aToolOverAGroupThatIsNotDrawnSaysSoOnce() {
		val unshaped = DeformerId("unshaped")
		val rig = SkinTestRig.model()
		val session = editing(rig.copy(deformers = rig.deformers + Deformer.Warp(id = unshaped, name = "Unshaped Warp", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null)), 1, lastVertex)
		session.addVertexGroup(SkinTestRig.strip, unshaped)
		val withGroup = session.model.value

		session.runWeightToolOnSelection(WeightTool.Smooth(), null)

		assertNull(session.notice.value, "there is no weight in the group to spread")

		session.runWeightToolOnSelection(WeightTool.Invert(), null)

		assertSame(withGroup, session.model.value, "no vertex could join")

		val notice = assertNotNull(session.notice.value)

		assertEquals("notice.weights.groupNotDrawn", notice.messageKey)
		assertEquals(listOf("Unshaped Warp"), notice.arguments)

		session.adjustLastOperation(weightToolParameters(WeightTool.Invert(removeWeights = false), WeightSubset.ActiveGroup))

		assertEquals(notice.serial, session.notice.value?.serial, "the rerun knows it already")
	}

	/**
	 * The weight one of the strip's vertices has in a deformer's group.
	 *
	 * @param EditorSession session     The session.
	 * @param DeformerId    deformerId  The group's deformer.
	 * @param Int           vertexIndex The vertex.
	 * @return Float? The weight, or null where the vertex is not in the group.
	 */
	private fun weightIn(session: EditorSession, deformerId: DeformerId, vertexIndex: Int): Float? {
		val skin = assertNotNull(session.model.value.drawables.single { drawable -> drawable.id == SkinTestRig.strip }.skin)

		return skin.weightsAt(vertexIndex).firstOrNull { entry -> entry.deformerId == deformerId }?.weight
	}
}