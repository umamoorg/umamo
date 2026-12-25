package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.mergeParameters
import org.umamo.render.eval.parentSpaceAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WeightEditRules
import org.umamo.runtime.model.skinProblems
import org.umamo.runtime.model.weightsAt
import org.umamo.runtime.model.withGroup
import org.umamo.runtime.model.withGroupWeights
import org.umamo.runtime.model.withoutMembers
import org.umamo.ui.transform.SkinTestRig
import org.umamo.ui.transform.vertexGroupRestsOf
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The merge and connect commands on the skin rig's strip, where the vertices they make a new one from are not all in
 * the same vertex groups.  At every pose the new vertex has to be drawn at the blend of its sources' shares: each
 * deformer carries it by the mean of their weights, from the mean of where that deformer carries each of them, and
 * one that was not in the deformer's group is carried from where the default pose draws it.  The shares come from
 * the rig's plain drawables, so nothing of the skin's own carry is used to check it.
 */
class TopologyOverVertexGroupsTest {
	private val tolerance = 2e-3f
	private val vertexCount = 4

	/**
	 * A session in Edit mode over the strip with the given vertices selected, in that order.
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

		return session
	}

	/**
	 * Runs a command of the topology table with the pointer over a 2D viewport.
	 *
	 * @param EditorSession session The session.
	 * @param String        id      The command.
	 */
	private fun run(session: EditorSession, id: String) {
		topologyCommands(session, CommandRouting { HoveredSurface("viewport-1", SpaceKind.Viewport2D) }, SessionAvailability(session)).first { command -> command.id == id }.handler.run(null)
	}

	private fun stripOf(model: PuppetModel): Drawable = model.drawables.single { drawable -> drawable.id == SkinTestRig.strip }

	private fun weightsOf(model: PuppetModel, vertexIndex: Int): Map<DeformerId, Float> = assertNotNull(stripOf(model).skin).weightsAt(vertexIndex).associate { entry -> entry.deformerId to entry.weight }

	/**
	 * Where a deformer carries one of the strip's vertices: its place in the deformer's share drawable, or for a vertex
	 * that is not in the group the place it would join at.
	 *
	 * @param PuppetModel             model       The rig before the edit.
	 * @param DeformerId              deformerId  The deformer.
	 * @param Int                     vertexIndex The strip's vertex.
	 * @param Map<ParameterId, Float> pose        The pose.
	 * @return FloatArray The world x and z.
	 */
	private fun carriedBy(model: PuppetModel, deformerId: DeformerId, vertexIndex: Int, pose: Map<ParameterId, Float>): FloatArray {
		if (vertexIndex in assertNotNull(stripOf(model).skin?.influenceOf(deformerId)).vertices) {
			val shareId = if (deformerId == SkinTestRig.upper) SkinTestRig.upperShare else SkinTestRig.lowerShare
			// The share drawables are cut from the rig as it is made, before a test takes a vertex out of a group.
			val shareIndex = assertNotNull(stripOf(SkinTestRig.model()).skin?.influenceOf(deformerId)).vertices.indexOf(vertexIndex)

			return SkinTestRig.worldOf(model, shareId, pose).copyOfRange(shareIndex * 2, shareIndex * 2 + 2)
		}

		val joinRest = assertNotNull(vertexGroupRestsOf(model, SkinTestRig.strip, deformerId)).copyOfRange(vertexIndex * 2, vertexIndex * 2 + 2)

		return assertNotNull(parentSpaceAt(model, deformerId, pose)).localToWorld(joinRest)
	}

	/**
	 * Where a vertex made from two of the strip's, halfway between them, has to be drawn.
	 *
	 * @param PuppetModel             model  The rig before the edit.
	 * @param Int                     first  One source vertex.
	 * @param Int                     second The other.
	 * @param Map<ParameterId, Float> pose   The pose.
	 * @return FloatArray The world x and z.
	 */
	private fun halfwayByShares(model: PuppetModel, first: Int, second: Int, pose: Map<ParameterId, Float>): FloatArray {
		val parentWorld = SkinTestRig.worldOf(model, SkinTestRig.parentShare, pose)
		val place = FloatArray(2)
		var parentWeight = 1f

		for (deformerId in listOf(SkinTestRig.upper, SkinTestRig.lower)) {
			val weight = ((weightsOf(model, first)[deformerId] ?: 0f) + (weightsOf(model, second)[deformerId] ?: 0f)) / 2f
			val firstPlace = carriedBy(model, deformerId, first, pose)
			val secondPlace = carriedBy(model, deformerId, second, pose)
			parentWeight -= weight

			for (component in 0..1) {
				place[component] += weight * (firstPlace[component] + secondPlace[component]) / 2f
			}
		}

		for (component in 0..1) {
			place[component] += parentWeight * (parentWorld[first * 2 + component] + parentWorld[second * 2 + component]) / 2f
		}

		return place
	}

	/**
	 * Asserts that a vertex is drawn at a place.
	 *
	 * @param FloatArray expected    The world x and z.
	 * @param FloatArray world       The drawable's world positions, interleaved.
	 * @param Int        vertexIndex The vertex.
	 * @param Float      within      How far apart the two may be.
	 * @param String     label       What is being compared.
	 */
	private fun assertDrawnAt(expected: FloatArray, world: FloatArray, vertexIndex: Int, within: Float, label: String) {
		for (component in 0..1) {
			val actual = world[vertexIndex * 2 + component]

			assertTrue(abs(expected[component] - actual) <= within, "$label, component $component: expected ${expected[component]} and was $actual")
		}
	}

	/**
	 * Asserts that at every pose the vertex an edit made is drawn at the blend of its two sources' shares, and that every
	 * vertex it kept is drawn where it was.
	 *
	 * @param PuppetModel    before    The rig before the edit.
	 * @param PuppetModel    after     The rig after it.
	 * @param Pair<Int, Int> sources   The two vertices the new one was made from.
	 * @param Int            newVertex The new vertex in the edited mesh.
	 * @param Map<Int, Int>  kept      Each kept vertex's index before the edit, to its index after.
	 */
	private fun assertFollowsItsSources(before: PuppetModel, after: PuppetModel, sources: Pair<Int, Int>, newVertex: Int, kept: Map<Int, Int>) {
		assertEquals(emptyList(), stripOf(after).skinProblems())

		for (pose in SkinTestRig.poses) {
			val worldBefore = SkinTestRig.worldOf(before, SkinTestRig.strip, pose)
			val worldAfter = SkinTestRig.worldOf(after, SkinTestRig.strip, pose)

			assertDrawnAt(halfwayByShares(before, sources.first, sources.second, pose), worldAfter, newVertex, tolerance, "the new vertex at $pose")

			for ((oldVertex, keptVertex) in kept) {
				assertDrawnAt(worldBefore.copyOfRange(oldVertex * 2, oldVertex * 2 + 2), worldAfter, keptVertex, tolerance, "kept vertex $oldVertex at $pose")
			}
		}

		// The rig draws a vertex's shares up to a pixel apart at rest, so the new vertex is only near the midpoint.
		val restBefore = SkinTestRig.worldOf(before, SkinTestRig.strip, emptyMap())
		val midpoint = FloatArray(2) { component -> (restBefore[sources.first * 2 + component] + restBefore[sources.second * 2 + component]) / 2f }

		assertDrawnAt(midpoint, SkinTestRig.worldOf(after, SkinTestRig.strip, emptyMap()), newVertex, 0.2f, "the new vertex at rest, halfway between its sources")
	}

	/** Merged at the center with a vertex on both bones, one that only the upper bone holds gives the lower bone half of the other's weight. */
	@Test
	fun aMergeAtTheCenterAcrossAGroupsEdgeFollowsBothVertices() {
		val model = SkinTestRig.model()
		val session = editing(model, 0, 1)

		run(session, "mesh.merge.atCenter")

		val merged = session.model.value
		assertNull(session.notice.value)
		assertEquals(mapOf(SkinTestRig.upper to 0.75f, SkinTestRig.lower to 0.125f), weightsOf(merged, 2))
		assertFollowsItsSources(model, merged, 0 to 1, newVertex = 2, kept = mapOf(2 to 0, 3 to 1))

		session.undo()

		assertSame(model.drawables.first().skin, stripOf(session.model.value).skin, "one step")
	}

	/** A cut over an edge with one end in the lower bone's group puts the vertex on it in the group at half the weight. */
	@Test
	fun aCutAcrossAGroupsEdgeFollowsBothEndsOfTheEdge() {
		val rig = SkinTestRig.model()
		val skin = assertNotNull(stripOf(rig).skin).withoutMembers(SkinTestRig.lower, intArrayOf(2), vertexCount, WeightEditRules(autoNormalize = false))
		val model = rig.copy(drawables = rig.drawables.map { drawable -> if (drawable.id == SkinTestRig.strip) drawable.copy(skin = skin) else drawable })
		val session = editing(model, 0, 3)

		run(session, "mesh.connect")

		val cut = session.model.value
		assertNull(session.notice.value)
		assertEquals(vertexCount + 1, stripOf(cut).mesh?.vertexCount, "the cut crosses the edge between the two middle vertices")
		assertEquals(mapOf(SkinTestRig.upper to 0.375f, SkinTestRig.lower to 0.125f), weightsOf(cut, vertexCount))
		assertEquals(mapOf(SkinTestRig.upper to 0.25f), weightsOf(cut, 2), "the end that was not in the group stays out of it")
		assertFollowsItsSources(model, cut, 1 to 2, newVertex = vertexCount, kept = (0 until vertexCount).associateWith { vertexIndex -> vertexIndex })
	}

	/** Moved to the center from the operation settings strip, a merge at the first or last vertex is what one at the center is. */
	@Test
	fun theStripMovesAMergeAcrossAGroupsEdgeToTheCenter() {
		val model = SkinTestRig.model()
		val atCenter = editing(model, 0, 1)
		run(atCenter, "mesh.merge.atCenter")
		val direct = assertNotNull(stripOf(atCenter.model.value).skin)

		for ((commandId, landedWeights) in listOf("mesh.merge.atFirst" to mapOf(SkinTestRig.upper to 1f), "mesh.merge.atLast" to mapOf(SkinTestRig.upper to 0.5f, SkinTestRig.lower to 0.25f))) {
			val session = editing(model, 0, 1)

			run(session, commandId)

			assertEquals(landedWeights, weightsOf(session.model.value, 2), "$commandId takes that vertex's weights")

			session.adjustLastOperation(mergeParameters(MergeTarget.AtCenter))

			assertNull(session.notice.value, "$commandId moves to the center")
			val moved = assertNotNull(stripOf(session.model.value).skin)

			for ((expected, actual) in direct.influences.zip(moved.influences)) {
				assertContentEquals(expected.vertices, actual.vertices, commandId)
				assertContentEquals(expected.weights, actual.weights, commandId)
				assertContentEquals(expected.restPositions, actual.restPositions, commandId)
			}
		}
	}

	/** A strip the default pose does not draw has no place to join a group at, so the merge is refused with a notice. */
	@Test
	fun aStripThatIsNotDrawnAtTheDefaultPoseIsNotMergedAcrossAGroupsEdge() {
		val unshaped = DeformerId("unshaped")
		val rig = SkinTestRig.model()
		val skin =
			assertNotNull(stripOf(rig).skin).withGroup(unshaped).withGroupWeights(unshaped, intArrayOf(2), vertexCount, WeightEditRules(autoNormalize = false), FloatArray(vertexCount * 2)) { _, _ -> 0.25f }
		val model =
			rig.copy(
				deformers = rig.deformers + Deformer.Warp(id = unshaped, name = "Unshaped Warp", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null),
				drawables = rig.drawables.map { drawable -> if (drawable.id == SkinTestRig.strip) drawable.copy(skin = skin) else drawable },
			)
		val session = editing(model, 0, 1)
		val before = session.model.value

		run(session, "mesh.merge.atCenter")

		assertSame(before, session.model.value)
		assertEquals("notice.edit.skinWeightsDiffer", session.notice.value?.messageKey)
	}
}