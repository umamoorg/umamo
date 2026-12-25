package org.umamo.edit.mesh

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.NoticePlacement
import org.umamo.edit.SelectionOps
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what a topology edit does to a skinned mesh: a new vertex that is one old vertex takes that vertex's
 * weight, rest position, and offsets under every deformer it was weighted to; one made from several old vertices
 * takes their mean or blend, one that is not weighted to a deformer counting at weight 0 from where it would join;
 * and an edit that needs such a place where none is known is refused whole, with a notice from the session.  Generate
 * Mesh refuses a skinned drawable outright.
 *
 * The fixture is the two-triangle strip of the topology tests, v0 (0,0), v1 (2,0), v2 (0,2), v3 (2,2), with bone A
 * over v0, v1, and v3, bone B over v1 and v3, and v2 left to its parent.
 */
class MeshTopologySkinTest {
	private val paramA = ParameterId("A")
	private val drawableId = DrawableId("d")
	private val boneA = DeformerId("A")
	private val boneB = DeformerId("B")
	private val stripMesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f, 2f, 2f), floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f), intArrayOf(0, 1, 2, 1, 3, 2))

	/** Bone A over v0, v1, and v3, resting at x = 100 + 10 per vertex index, with keyed offsets of 1, 2, and 4. */
	private val influenceA =
		SkinInfluence(
			boneA,
			intArrayOf(0, 1, 3),
			floatArrayOf(1f, 0.5f, 0.25f),
			floatArrayOf(100f, 0f, 110f, 0f, 130f, 0f),
			KeyformGrid(listOf(KeyformAxis(paramA, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(1f, 0f, 2f, 0f, 4f, 0f))))),
		)

	/** Bone B over v1 and v3, resting at x = 200 + 10 per vertex index, unkeyed. */
	private val influenceB = SkinInfluence(boneB, intArrayOf(1, 3), floatArrayOf(0.5f, 0.75f), floatArrayOf(210f, 5f, 230f, 5f))

	/**
	 * The strip, skinned or not.
	 *
	 * @param SkinBinding? skin The strip's skin.
	 * @return PuppetModel The model.
	 */
	private fun model(skin: SkinBinding? = SkinBinding(listOf(influenceA, influenceB))): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = listOf(Drawable(drawableId, "d", null, BlendMode.Normal, emptyList(), stripMesh, null, skin = skin)),
			rootChildren = listOf(OrgChild.Drawable(drawableId)),
			rootPartId = null,
		)

	/**
	 * An edit to a mesh of as many vertices as it has sources; where they sit is not what these tests read.
	 *
	 * @param VertexSource sources One source per new vertex.
	 * @return MeshTopologyEdit The edit.
	 */
	private fun editOf(vararg sources: VertexSource): MeshTopologyEdit =
		MeshTopologyEdit(DrawableMesh.withLocalEqualToCanvas(FloatArray(sources.size * 2), FloatArray(sources.size * 2), intArrayOf(0, 1, 2)), sources.toList())

	/**
	 * The strip's skin after an edit.
	 *
	 * @param PuppetModel edited The edited model.
	 * @return SkinBinding The skin.
	 */
	private fun skinOf(edited: PuppetModel): SkinBinding = assertNotNull(edited.drawables.single().skin)

	/** Every kind of source carries a member's weight, rest position, and offsets by the recipe the mesh's deltas follow. */
	@Test
	fun everySourceKindCarriesAMembersWeightRestAndOffsets() {
		val edit =
			editOf(
				VertexSource.FromOld(0),
				VertexSource.FromOld(1),
				VertexSource.FromOld(1),
				VertexSource.AverageOf(listOf(1, 3)),
				VertexSource.LerpOf(1, 3, 0.25f),
				VertexSource.Weighted(intArrayOf(1, 3), floatArrayOf(0.25f, 0.75f)),
				VertexSource.FromOld(2),
			)
		val source = model()

		assertTrue(source.skinFollowsTopologyEdit(drawableId, edit))
		val skin = skinOf(source.withMeshTopologyEdit(drawableId, edit))
		val carriedA = skin.influences[0]
		val carriedB = skin.influences[1]

		assertEquals(listOf(boneA, boneB), skin.influences.map { influence -> influence.deformerId }, "the influences keep their order")
		assertContentEquals(intArrayOf(0, 1, 2, 3, 4, 5), carriedA.vertices, "v2's copy stays out of bone A, as v2 was")
		assertContentEquals(floatArrayOf(1f, 0.5f, 0.5f, 0.375f, 0.4375f, 0.3125f), carriedA.weights, "kept, copied, averaged, lerped, and blended")
		assertContentEquals(floatArrayOf(100f, 0f, 110f, 0f, 110f, 0f, 120f, 0f, 115f, 0f, 125f, 0f), carriedA.restPositions)
		assertContentEquals(floatArrayOf(1f, 0f, 2f, 0f, 2f, 0f, 3f, 0f, 2.5f, 0f, 3.5f, 0f), assertNotNull(carriedA.offsetGrid).cells.single().form.positionDeltas)
		assertSame(influenceA.offsetGrid!!.axes, carriedA.offsetGrid!!.axes, "the offsets keep their keys")
		assertContentEquals(intArrayOf(1, 2, 3, 4, 5), carriedB.vertices, "v0's copy stays out of bone B, as v0 was")
		assertContentEquals(floatArrayOf(0.5f, 0.5f, 0.625f, 0.5625f, 0.6875f), carriedB.weights)
		assertContentEquals(floatArrayOf(210f, 5f, 210f, 5f, 220f, 5f, 215f, 5f, 225f, 5f), carriedB.restPositions)
		assertNull(carriedB.offsetGrid, "an unkeyed influence stays unkeyed")
	}

	/**
	 * Where the strip's vertices would join each bone: bone A at x = 100 + 10 per vertex index and y = 8, bone B at
	 * x = 200 + 10 per vertex index and y = 9, so a member read from here in place of its own rest shows.
	 *
	 * @param MutableList<DeformerId> asked Takes each deformer the rests are asked for.
	 * @return Function The rests by deformer.
	 */
	private fun joinRests(asked: MutableList<DeformerId> = ArrayList()): (DeformerId) -> FloatArray? =
		{ deformerId ->
			asked.add(deformerId)

			FloatArray(8) { component -> if (component % 2 == 0) (if (deformerId == boneA) 100f else 200f) + 10f * (component / 2) else (if (deformerId == boneA) 8f else 9f) }
		}

	/** A vertex that is not a member counts at weight 0, with no offset, from the place it would join at, and stays out itself. */
	@Test
	fun aNewVertexOverAMemberAndAStrangerCountsTheStrangerAtWeightZero() {
		val edit =
			editOf(
				VertexSource.FromOld(1),
				VertexSource.AverageOf(listOf(0, 2)),
				VertexSource.LerpOf(0, 1, 0.25f),
				VertexSource.Weighted(intArrayOf(1, 2, 3), floatArrayOf(0.5f, 0.25f, 0.25f)),
				VertexSource.FromOld(2),
				VertexSource.FromOld(0),
			)
		val source = model()

		assertTrue(source.skinFollowsTopologyEdit(drawableId, edit, joinRests()))
		val skin = skinOf(source.withMeshTopologyEdit(drawableId, edit, joinRests()))
		val carriedA = skin.influences[0]
		val carriedB = skin.influences[1]

		assertContentEquals(intArrayOf(0, 1, 2, 3, 5), carriedA.vertices, "v2's copy stays out of bone A, though v2 was blended with its members")
		assertContentEquals(floatArrayOf(0.5f, 0.5f, 0.875f, 0.3125f, 1f), carriedA.weights)
		assertContentEquals(floatArrayOf(110f, 0f, 110f, 4f, 102.5f, 0f, 117.5f, 2f, 100f, 0f), carriedA.restPositions)
		assertContentEquals(floatArrayOf(2f, 0f, 0.5f, 0f, 1.25f, 0f, 2f, 0f, 1f, 0f), assertNotNull(carriedA.offsetGrid).cells.single().form.positionDeltas)
		assertContentEquals(intArrayOf(0, 2, 3), carriedB.vertices, "v0's copy stays out of bone B, and so does a vertex made from none of its members")
		assertContentEquals(floatArrayOf(0.5f, 0.125f, 0.4375f), carriedB.weights)
		assertContentEquals(floatArrayOf(210f, 5f, 202.5f, 8f, 217.5f, 6f), carriedB.restPositions)
		assertNull(carriedB.offsetGrid)
	}

	/** The places are asked for only where a new vertex is part member and part not, and has weight to take. */
	@Test
	fun joinRestsAreAskedOnlyForAGroupsEdge() {
		val asked = ArrayList<DeformerId>()
		val source = model()

		source.withMeshTopologyEdit(drawableId, editOf(VertexSource.FromOld(0), VertexSource.FromOld(2), VertexSource.AverageOf(listOf(1, 3))), joinRests(asked))
		assertEquals(emptyList<DeformerId>(), asked, "v1 and v3 are on the same bones")

		source.withMeshTopologyEdit(drawableId, editOf(VertexSource.FromOld(2), VertexSource.FromOld(3), VertexSource.LerpOf(0, 1, 0.5f)), joinRests(asked))
		assertEquals(listOf(boneB), asked, "v0 and v1 are both on bone A")

		asked.clear()
		val weightless = model(SkinBinding(listOf(SkinInfluence(boneA, intArrayOf(0, 1), floatArrayOf(0f, 1f), floatArrayOf(100f, 0f, 110f, 0f)))))
		val skin = skinOf(weightless.withMeshTopologyEdit(drawableId, editOf(VertexSource.FromOld(1), VertexSource.FromOld(3), VertexSource.AverageOf(listOf(0, 2))), joinRests(asked)))
		assertEquals(emptyList<DeformerId>(), asked, "v0 is on bone A at weight 0")
		assertContentEquals(intArrayOf(0), skin.influences.single().vertices, "so what it is merged into takes nothing from it")
	}

	/** A new vertex made from a member and a vertex that is not one refuses the whole edit where no place to join at is known. */
	@Test
	fun aNewVertexOverAMemberAndAStrangerWithNoRestRefusesTheEdit() {
		val source = model()
		val overBoneA = editOf(VertexSource.FromOld(1), VertexSource.FromOld(3), VertexSource.AverageOf(listOf(0, 2)))
		val overBoneB = editOf(VertexSource.FromOld(2), VertexSource.FromOld(3), VertexSource.LerpOf(0, 1, 0.5f))
		val blended = editOf(VertexSource.FromOld(0), VertexSource.FromOld(1), VertexSource.Weighted(intArrayOf(1, 2, 3), floatArrayOf(0.5f, 0.25f, 0.25f)))

		for ((label, edit) in listOf("a merge of v0 and v2" to overBoneA, "a cut between v0 and v1" to overBoneB, "a blend of v1, v2, and v3" to blended)) {
			assertFalse(source.skinFollowsTopologyEdit(drawableId, edit), label)
			assertSame(source, source.withMeshTopologyEdit(drawableId, edit), "$label changes nothing")
			assertSame(source, source.withMeshTopologyEdit(drawableId, edit) { FloatArray(6) }, "$label changes nothing with places for some other mesh")
			assertSame(source, source.withMeshTopologyEdit(drawableId, edit) { FloatArray(8) { Float.NaN } }, "$label changes nothing where the bone cannot reach the vertices")
		}

		val farVertexOutOfReach = floatArrayOf(100f, 8f, 110f, 8f, 120f, 8f, Float.NaN, Float.NaN)

		assertTrue(source.skinFollowsTopologyEdit(drawableId, overBoneA) { farVertexOutOfReach }, "only the vertex that is blended in needs a place")

		assertTrue(source.skinFollowsTopologyEdit(drawableId, editOf(VertexSource.FromOld(0), VertexSource.FromOld(2), VertexSource.AverageOf(listOf(1, 3)))), "v1 and v3 are on the same bones")
		assertTrue(model(skin = null).skinFollowsTopologyEdit(drawableId, overBoneA), "a mesh with no skin follows any edit")
		assertNull(model(skin = null).withMeshTopologyEdit(drawableId, overBoneA).drawables.single().skin, "and gains none")
	}

	/** An influence whose members were all removed stays bound, with no vertex weighted to it. */
	@Test
	fun anInfluenceLeftWithNoMemberStays() {
		val skin = skinOf(model().withMeshTopologyEdit(drawableId, editOf(VertexSource.FromOld(0), VertexSource.FromOld(2), VertexSource.FromOld(0))))

		assertContentEquals(intArrayOf(0, 2), skin.influences[0].vertices, "v0 and its copy")
		assertEquals(boneB, skin.influences[1].deformerId)
		assertEquals(listOf(0, 0, 0), skin.influences[1].let { influence -> listOf(influence.vertices.size, influence.weights.size, influence.restPositions.size) }, "bone B holds no vertex now")
	}

	/** An Edit-mode duplicate copies each covered vertex's weights onto its copy, as one undo step. */
	@Test
	fun duplicateCopiesTheWeightsOntoTheCopies() {
		val session = sessionOver(model(), 0, 1)

		assertTrue(session.duplicateSelectedElements())

		val skin = skinOf(session.model.value)
		assertContentEquals(intArrayOf(0, 1, 3, 4, 5), skin.influences[0].vertices, "the copies of v0 and v1 join bone A")
		assertContentEquals(floatArrayOf(1f, 0.5f, 0.25f, 1f, 0.5f), skin.influences[0].weights)
		assertContentEquals(intArrayOf(1, 3, 5), skin.influences[1].vertices, "and the copy of v1 joins bone B")
		session.undo()
		assertSame(influenceA, skinOf(session.model.value).influences[0], "undo brings the skin back as it was")
	}

	/** A merge at the center of vertices on different bones lands as one step, and the strip moves it to the first and back. */
	@Test
	fun mergeAtCenterOverDifferentBonesLandsAndReruns() {
		val source = model()
		val session = sessionOver(source, 0, 1)
		val stepsBefore = session.historyView.value.steps.size

		session.mergeSelectedVertices(MergeTarget.AtCenter, joinRestsOf = joinRests())

		val landed = skinOf(session.model.value).influences[1]
		assertNull(session.notice.value)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertContentEquals(intArrayOf(1, 2), landed.vertices, "v3, and the survivor")
		assertContentEquals(floatArrayOf(0.75f, 0.25f), landed.weights, "which takes the mean of v0's nothing and v1's half")
		assertContentEquals(floatArrayOf(230f, 5f, 205f, 7f), landed.restPositions)

		session.adjustLastOperation(mergeParameters(MergeTarget.AtFirst))
		assertContentEquals(intArrayOf(1), skinOf(session.model.value).influences[1].vertices, "at v0 the survivor is not on bone B")

		session.adjustLastOperation(mergeParameters(MergeTarget.AtCenter))
		val rerun = skinOf(session.model.value).influences[1]
		assertContentEquals(landed.weights, rerun.weights)
		assertContentEquals(landed.restPositions, rerun.restPositions)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "still the one step")
		assertNull(session.notice.value)
	}

	/**
	 * With no place known to join at, a merge at the center of vertices on different bones changes nothing and says
	 * why; at the first vertex it lands, the survivor taking that vertex's weights; and moving it to the center from
	 * the operation settings strip is refused the same way, leaving the step as it landed.
	 */
	@Test
	fun mergeAtCenterOverDifferentBonesWithNoRestIsRefusedAndAtFirstLands() {
		val source = model()
		val session = sessionOver(source, 0, 1)
		val stepsBefore = session.historyView.value.steps.size

		session.mergeSelectedVertices(MergeTarget.AtCenter)

		assertSame(source, session.model.value, "nothing changed")
		assertEquals(stepsBefore, session.historyView.value.steps.size, "and no undo step was made")
		assertEquals("notice.edit.skinWeightsDiffer", session.notice.value?.messageKey)
		assertEquals(NoticePlacement.NearCursor, session.notice.value?.placement)
		session.clearNotice(session.notice.value?.serial ?: 0L)

		session.mergeSelectedVertices(MergeTarget.AtFirst)

		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "the merge at the first vertex lands")
		assertNull(session.notice.value, "with no notice")
		val landed = session.model.value
		val skin = skinOf(landed)
		assertEquals(3, landed.drawables.single().mesh!!.vertexCount)
		assertContentEquals(floatArrayOf(0.25f, 1f), skin.influences[0].weights, "v3 keeps its weight and the survivor takes v0's")
		assertContentEquals(intArrayOf(1), skin.influences[1].vertices, "bone B keeps v3 alone: v1 is gone and v0 was never its member")

		session.adjustLastOperation(mergeParameters(MergeTarget.AtCenter))

		assertSame(landed, session.model.value, "the step stays as it landed")
		assertEquals("notice.edit.skinWeightsDiffer", session.notice.value?.messageKey)
	}

	/** A connect whose cut crosses an edge between vertices on different bones puts the new vertex on each at the ends' mean. */
	@Test
	fun connectAcrossAnEdgeBetweenDifferentBonesBlendsItsEnds() {
		val session = sessionOver(model(), 0, 3)

		session.connectSelectedVertices(joinRests())

		val skin = skinOf(session.model.value)
		assertNull(session.notice.value)
		assertEquals(listOf(0.25f, 0.25f), skin.influences.map { influence -> influence.weights[influence.vertices.indexOf(4)] }, "halfway from v1, at half on both bones, to v2, on neither")
		assertEquals(listOf(false, false), skin.influences.map { influence -> 2 in influence.vertices }, "v2 itself joins neither")
	}

	/** With no place known to join at, a connect whose cut crosses an edge between vertices on different bones is refused, and one that does not lands. */
	@Test
	fun connectAcrossAnEdgeBetweenDifferentBonesWithNoRestIsRefused() {
		val source = model()
		val session = sessionOver(source, 0, 3)

		session.connectSelectedVertices()

		assertSame(source, session.model.value, "the cut would cross the edge from v1, on both bones, to v2, on neither")
		assertEquals("notice.edit.skinWeightsDiffer", session.notice.value?.messageKey)

		val evenly = model(SkinBinding(listOf(SkinInfluence(boneA, intArrayOf(0, 1, 2, 3), floatArrayOf(0f, 0.25f, 0.75f, 1f), floatArrayOf(100f, 0f, 110f, 0f, 120f, 0f, 130f, 0f)))))
		val even = sessionOver(evenly, 0, 3)

		even.connectSelectedVertices()

		val skin = skinOf(even.model.value)
		assertNull(even.notice.value, "every vertex is on bone A, so the cut lands")
		assertEquals(5, skin.influences.single().vertices.size, "the new vertex on the cut is a member too")
		assertEquals(0.5f, skin.influences.single().weights[4], "halfway along the edge from v1 to v2, with their weights' mean")
		assertEquals(115f, skin.influences.single().restPositions[8], "and their rest positions' mean")
	}

	/** Generate Mesh refuses a skinned drawable for its skin, before it looks at its art. */
	@Test
	fun generateMeshRefusesASkinnedDrawable() {
		assertEquals(RegenerationInput.Refused(RegenerationRefusal.Skinned), model().regenerationInputFor(drawableId))
		assertEquals(RegenerationInput.Refused(RegenerationRefusal.NoTile), model(skin = null).regenerationInputFor(drawableId), "the same drawable with no skin gets as far as its art")
	}

	/**
	 * A session in Edit mode on the strip with the given vertices selected, in that order.
	 *
	 * @param PuppetModel source   The model.
	 * @param Int         vertices The vertices to select.
	 * @return EditorSession The session.
	 */
	private fun sessionOver(source: PuppetModel, vararg vertices: Int): EditorSession {
		val session = EditorSession(source)
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(drawableId)))
		session.setMode(EditorMode.Edit)

		for (vertex in vertices) {
			session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, drawableId, MeshElement.Vertex(vertex)))
		}

		return session
	}
}