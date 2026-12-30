package org.umamo.edit.mesh

import org.umamo.edit.EditorSession
import org.umamo.edit.SessionTestModels.meshModel
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.meshOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests that new default forms replace only the default forms, and that forms that fit nothing or change nothing give
 * the same model back, which is how a session tells there is no step to record.
 */
class DefaultFormEditsTest {
	private val warpId = DeformerId("warp")
	private val corners = floatArrayOf(0f, 0f, 10f, 0f, 0f, 10f, 10f, 10f)

	/** The mesh fixture with a one-cell warp beside it, at its default form. */
	private fun model(): PuppetModel {
		val form = WarpLatticeForm(corners)

		return meshModel().copy(
			deformers = listOf(Deformer.Warp(id = warpId, name = "warp", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), form))), defaultLattice = form)),
		)
	}

	private val PuppetModel.meshId: DrawableId
		get() = drawables.first { drawable -> drawable.mesh != null }.id

	private val PuppetModel.warp: Deformer.Warp
		get() = deformers.single() as Deformer.Warp

	@Test
	fun onlyTheDefaultFormsChange() {
		val model = model()
		val mesh = assertNotNull(model.meshOf(model.meshId))
		val positions = FloatArray(mesh.localPositions.size) { component -> mesh.localPositions[component] + 3f }
		val lattice = WarpLatticeForm(FloatArray(8) { component -> corners[component] + 1f }, LatticeDepth.PerPoint(floatArrayOf(1f, 2f, 3f, 4f)))

		val edited = model.withDefaultForms(mapOf(model.meshId to positions), mapOf(warpId to lattice))

		val editedMesh = assertNotNull(edited.meshOf(model.meshId))
		assertSame(positions, editedMesh.defaultPositions)
		assertSame(mesh.localPositions, editedMesh.localPositions, "the renderer tells a moved mesh by these, so they stay the same arrays")
		assertSame(mesh.positions, editedMesh.positions)
		assertSame(mesh.uvs, editedMesh.uvs)
		assertSame(lattice, edited.warp.defaultLattice)
		assertSame(model.warp.geometryGrid, edited.warp.geometryGrid)
	}

	@Test
	fun formsThatFitNothingOrChangeNothingGiveTheSameModel() {
		val model = model()
		val held = assertNotNull(model.meshOf(model.meshId)).defaultPositions

		assertSame(model, model.withDefaultForms(emptyMap(), emptyMap()))
		assertSame(model, model.withDefaultForms(mapOf(model.meshId to held.copyOf()), mapOf(warpId to WarpLatticeForm(corners.copyOf()))), "the forms they have")
		assertSame(model, model.withDefaultForms(mapOf(model.meshId to FloatArray(held.size + 2)), mapOf(warpId to WarpLatticeForm(FloatArray(18)))), "forms of the wrong size")
		assertSame(model, model.withDefaultForms(mapOf(DrawableId("nobody") to held), mapOf(DeformerId("nobody") to WarpLatticeForm(corners))), "objects the model does not hold")
	}

	/** A change of depth alone is a change. */
	@Test
	fun aLatticeOfAnotherDepthIsAnotherForm() {
		val lattice = WarpLatticeForm(corners, LatticeDepth.PerPoint(floatArrayOf(0f, 0f, 0f, 1f)))

		assertSame(lattice, model().withDefaultForms(emptyMap(), mapOf(warpId to lattice)).warp.defaultLattice)
	}

	@Test
	fun aCommitRecordsAStepOnlyWhenAFormChanged() {
		val session = EditorSession(model())
		val lattice = WarpLatticeForm(FloatArray(8) { component -> corners[component] + 1f })
		val steps = session.historyView.value.steps.size

		assertTrue(session.commitDefaultForms(emptyMap(), mapOf(warpId to lattice)))
		assertEquals(steps + 1, session.historyView.value.steps.size)

		assertFalse(session.commitDefaultForms(emptyMap(), mapOf(warpId to lattice)))
		assertEquals(steps + 1, session.historyView.value.steps.size)
	}
}