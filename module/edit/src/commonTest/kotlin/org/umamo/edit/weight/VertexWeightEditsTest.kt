package org.umamo.edit.weight

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.setMeshSelectMode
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
import org.umamo.runtime.model.weightsAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The active vertex's own weights: which vertex that is, one weight set and previewed, the whole normalized, and one
 * weight or all of them copied to the other selected vertices.
 *
 * The rig is two two-triangle meshes under a head bone.  The strip's v0 is the upper bone's whole, v1 has half of the
 * upper bone and a quarter of the lower and leaves its parent a quarter, v2 is in no group, and v3 is the lower bone's
 * whole.  The plain mesh has no group.
 */
class VertexWeightEditsTest {
	private val head = DeformerId("head")
	private val upper = DeformerId("upper")
	private val lower = DeformerId("lower")
	private val strip = DrawableId("strip")
	private val plain = DrawableId("plain")
	private val seam = WeightVertex(strip, 1)

	/** Where every mesh vertex rests under a deformer a test has vertices join. */
	private val joinRests = FloatArray(8) { componentIndex -> 500f + componentIndex }

	/**
	 * One of the rig's meshes, under the head bone.
	 *
	 * @param DrawableId   id   The drawable.
	 * @param SkinBinding? skin Its skin.
	 * @return Drawable The drawable.
	 */
	private fun mesh(id: DrawableId, skin: SkinBinding?): Drawable =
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

	private val rig =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers =
				listOf(head to null, upper to head, lower to upper).map { (id, parent) ->
					Deformer.Rotation(id = id, name = id.raw, parent = parent, partId = null, baseAngle = 0f, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, 0f, 0f, 1f)))))
				},
			drawables =
				listOf(
					mesh(
						strip,
						SkinBinding(
							listOf(
								SkinInfluence(upper, intArrayOf(0, 1), floatArrayOf(1f, 0.5f), floatArrayOf(10f, 11f, 12f, 13f)),
								SkinInfluence(lower, intArrayOf(1, 3), floatArrayOf(0.25f, 1f), floatArrayOf(20f, 21f, 22f, 23f)),
							),
						),
					),
					mesh(plain, null),
				),
			rootChildren = listOf(OrgChild.Drawable(strip), OrgChild.Drawable(plain)),
			rootPartId = null,
		)

	/**
	 * A session in Edit mode over both meshes, with the given vertices of the strip selected and the last of them
	 * active.
	 *
	 * @param Int vertices The strip's vertices, in the order they are clicked.
	 * @return EditorSession The session.
	 */
	private fun editing(vararg vertices: Int): EditorSession {
		val session = EditorSession(rig)
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(strip), SelectionTarget.Drawable(plain)), SelectionTarget.Drawable(strip)))
		session.setMode(EditorMode.Edit)

		for (vertexIndex in vertices) {
			session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, strip, MeshElement.Vertex(vertexIndex)))
		}

		return session
	}

	/**
	 * Each deformer's weight on one of the strip's vertices.
	 *
	 * @param PuppetModel model       The model.
	 * @param Int         vertexIndex The vertex.
	 * @return Map<DeformerId, Float> The weights by deformer.
	 */
	private fun weights(model: PuppetModel, vertexIndex: Int): Map<DeformerId, Float> =
		assertNotNull(model.drawables.first { drawable -> drawable.id == strip }.skin).weightsAt(vertexIndex).associate { held -> held.deformerId to held.weight }

	/**
	 * How many steps the session's history holds.
	 *
	 * @param EditorSession session The session.
	 * @return Int The step count, the opening entry included.
	 */
	private fun steps(session: EditorSession): Int = session.historyView.value.steps.size

	/** The active vertex counts where its mesh has a group, in one itself or not, and only in vertex select mode. */
	@Test
	fun theActiveVertexIsTheActiveElementOfAMeshWithGroups() {
		assertNull(editing().activeWeightVertex(), "nothing is selected")

		val session = editing(1, 2)

		assertEquals(WeightVertex(strip, 2), session.activeWeightVertex(), "the last one clicked, though no group holds it")

		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, plain, MeshElement.Vertex(0)))
		assertNull(session.activeWeightVertex(), "a mesh with no group has no weights to list")

		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, strip, MeshElement.Vertex(0)))
		assertEquals(WeightVertex(strip, 0), session.activeWeightVertex())

		session.setMeshSelectMode(MeshSelectMode.Edge)
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, strip, MeshElement.Edge.of(0, 1)))
		assertNull(session.activeWeightVertex(), "an edge is not a vertex")
	}

	/** A weight set on the active vertex follows Assign's rule and touches no other vertex, as one step with no strip. */
	@Test
	fun aWeightSetOnOneVertexIsOneStep() {
		val session = editing(1)
		val before = steps(session)

		session.setVertexWeight(seam, upper, 0.75f)

		assertEquals(mapOf(upper to 0.75f, lower to 0.25f), weights(session.model.value, 1), "Auto Normalize has the lower bone fill the rest")
		assertEquals(mapOf(upper to 1f), weights(session.model.value, 0))
		assertEquals(before + 1, steps(session))
		assertEquals("change.weight.assign", session.historyView.value.steps.last().labelKey)
		assertNull(session.adjustableOperation.value)
		assertEquals(1f, session.vertexGroupWeight.value, "Assign's own weight is not the field's")

		session.setAutoNormalize(false)
		session.setVertexWeight(seam, upper, 0.25f)

		assertEquals(mapOf(upper to 0.25f, lower to 0.25f), weights(session.model.value, 1), "without it the parent takes the difference")

		session.setLockedVertexGroups(strip, setOf(upper))
		val locked = session.model.value
		session.setVertexWeight(seam, upper, 1f)

		assertSame(locked, session.model.value, "a locked weight is not set")

		session.setVertexWeight(WeightVertex(strip, 2), lower, 1f)

		assertSame(locked, session.model.value, "and a vertex is not put in a group it is not in")
	}

	/** What a scrub previews is what its release commits, and the session does not move until then. */
	@Test
	fun aPreviewIsTheModelTheCommitLeaves() {
		val session = editing(1)
		val before = session.model.value
		val previewed = assertNotNull(session.previewVertexWeight(seam, lower, 0.125f))

		assertSame(before, session.model.value)
		assertEquals(mapOf(upper to 0.875f, lower to 0.125f), weights(previewed, 1))

		session.setVertexWeight(seam, lower, 0.125f)

		assertEquals(weights(previewed, 1), weights(session.model.value, 1))
		assertNull(session.previewVertexWeight(seam, lower, 0.125f), "a weight it already has changes nothing")
	}

	@Test
	fun normalizeBringsOneVertexsWeightsToOne() {
		val session = editing(0, 1)

		session.setLockedVertexGroups(strip, setOf(lower))
		session.normalizeVertexWeights(seam)

		assertEquals(mapOf(upper to 0.75f, lower to 0.25f), weights(session.model.value, 1), "a locked weight stays, and the other fills")
		assertEquals("change.weight.normalizeVertex", session.historyView.value.steps.last().labelKey)

		val normalized = session.model.value
		session.normalizeVertexWeights(seam)

		assertSame(normalized, session.model.value, "a second run has nothing to do")
	}

	@Test
	fun oneWeightIsCopiedByAssignsRule() {
		val session = editing(3, 0, 2, 1)

		assertEquals(setOf(0, 2, 3), session.otherSelectedVerticesOf(seam).toSet())

		session.copyVertexWeight(seam, upper, session.otherSelectedVerticesOf(seam), joinRests)

		assertEquals(mapOf(upper to 0.5f), weights(session.model.value, 0), "no other bone holds it, so the parent takes the rest")
		assertEquals(mapOf(upper to 0.5f), weights(session.model.value, 2))
		assertEquals(mapOf(upper to 0.5f, lower to 0.5f), weights(session.model.value, 3))
		assertEquals(mapOf(upper to 0.5f, lower to 0.25f), weights(session.model.value, 1), "the vertex it was read from is as it was")
		assertEquals("change.weight.copyFromVertex", session.historyView.value.steps.last().labelKey)

		val copied = session.model.value
		session.copyVertexWeight(WeightVertex(strip, 0), lower, intArrayOf(1, 3), joinRests)

		assertSame(copied, session.model.value, "a vertex that is not in the group has no weight to copy")
	}

	/** All of a vertex's weights land as they are, the parent's share with them, whatever Auto Normalize says. */
	@Test
	fun everyWeightIsCopiedAsItStands() {
		val session = editing(3, 0, 1)
		val before = steps(session)

		session.copyVertexWeights(seam, session.otherSelectedVerticesOf(seam), mapOf(upper to joinRests, lower to joinRests))

		for (vertexIndex in listOf(0, 1, 3)) {
			assertEquals(mapOf(upper to 0.5f, lower to 0.25f), weights(session.model.value, vertexIndex), "vertex $vertexIndex")
		}

		assertEquals(emptyMap(), weights(session.model.value, 2), "a vertex that is not selected joins nothing")
		assertEquals(before + 1, steps(session))
		assertEquals(emptyList(), session.model.value.drawables.first().skinProblems())

		session.undo()
		assertEquals(mapOf(upper to 1f), weights(session.model.value, 0))
	}

	/** A copy of every weight needs another selected vertex of the same mesh, and no lock on a group the active one is in. */
	@Test
	fun copyingEveryWeightNeedsAnotherVertexAndNoLockInTheWay() {
		assertFalse(editing().canCopyActiveVertexWeights())

		val alone = editing()
		alone.setMeshSelection(MeshSelectionOps.add(alone.meshSelection.value, plain, MeshElement.Vertex(1)))
		alone.setMeshSelection(MeshSelectionOps.add(alone.meshSelection.value, strip, MeshElement.Vertex(1)))

		assertEquals(seam, alone.activeWeightVertex())
		assertFalse(alone.canCopyActiveVertexWeights(), "another mesh's vertex has other groups")

		val session = editing(1, 0)

		assertTrue(session.canCopyActiveVertexWeights())

		session.setLockedVertexGroups(strip, setOf(lower))
		assertTrue(session.canCopyActiveVertexWeights(), "the active vertex is not in the locked group")

		session.setLockedVertexGroups(strip, setOf(upper))
		assertFalse(session.canCopyActiveVertexWeights())
	}
}