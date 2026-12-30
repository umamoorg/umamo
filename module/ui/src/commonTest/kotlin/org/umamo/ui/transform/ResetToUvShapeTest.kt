package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshElement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.MeshChange
import org.umamo.edit.mesh.commitMeshPositions
import org.umamo.edit.mesh.duplicateSelectedElements
import org.umamo.runtime.eval.withDefaultLattices
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.composeAffine
import org.umamo.runtime.model.meshOf
import org.umamo.runtime.model.rotationAboutAffine
import org.umamo.ui.assertArrayNear
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.latticeRigModel
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests Reset to UV Shape: that the selected vertices go back to the layout of the mesh's UVs, placed where it fits the
 * default form best, under every kind of parent and under a skin.
 *
 * Every mesh has four vertices, whose UVs are the shape it is drawn in put through one affine, so where the layout belongs
 * is known.  Four offsets that cancel along both axes of that shape ([bend]) reshape it without moving the best fit.
 */
class ResetToUvShapeTest {
	private val tolerance = 1e-2f

	/** World space to the UV square: turned, scaled unevenly, and with the page's v running down. */
	private val worldToUv = composeAffine(rotationAboutAffine(0.5f, 0.5f, 0.6f), floatArrayOf(0.002f, 0f, 0.1f, 0f, -0.003f, 0.2f))

	private fun PuppetModel.withMesh(id: DrawableId, change: (DrawableMesh) -> DrawableMesh): PuppetModel =
		copy(drawables = drawables.map { drawable -> if (drawable.id == id) drawable.copy(mesh = change(assertNotNull(drawable.mesh))) else drawable })

	private fun PuppetModel.worldOf(id: DrawableId): FloatArray = assertNotNull(captureDrawableWorld(this, emptyMap(), id)).world

	/** This model with [id]'s UVs laid out as the mesh is drawn at rest. */
	private fun PuppetModel.laidOut(id: DrawableId): PuppetModel = withMesh(id) { mesh -> mesh.withUvs(applyAffine(worldOf(id), worldToUv)) }

	/** The lattice rig with its art inside a warp whose corners make no parallelogram, so no affine relates the mesh's base to where it is drawn. */
	private fun artInABentWarp(): PuppetModel {
		val rig = latticeRigModel()
		val bent = WarpLatticeForm(floatArrayOf(0f, 0f, 40f, 5f, -10f, 40f, 70f, 60f))
		val base = floatArrayOf(0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f)

		return rig
			.copy(
				deformers = rig.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == LATTICE_RIG_BODY) deformer.copy(geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), bent)))) else deformer },
				drawables = rig.drawables.map { drawable -> if (drawable.id == LATTICE_RIG_ART) drawable.copy(parentDeformerId = LATTICE_RIG_BODY) else drawable },
			).withMesh(LATTICE_RIG_ART) { mesh -> DrawableMesh(mesh.positions, base, mesh.uvs, mesh.indices) }
			.withDefaultLattices()
	}

	/** A mesh at the root, one in a warp, one in a bent warp, and a skinned one, by name. */
	private fun cases(): List<Triple<String, PuppetModel, DrawableId>> =
		listOf(
			Triple("root", latticeRigModel(), LATTICE_RIG_ART),
			Triple("in a warp", SkinTestRig.model(), SkinTestRig.parentShare),
			Triple("in a bent warp", artInABentWarp(), LATTICE_RIG_ART),
			Triple("skinned", SkinTestRig.model(), SkinTestRig.strip),
		).map { (name, model, id) -> Triple(name, model.laidOut(id), id) }

	private fun session(model: PuppetModel, mode: EditorMode, vararg targets: SelectionTarget): EditorSession {
		val session = EditorSession(model)
		session.setSelection(Selection(targets.toSet(), targets.lastOrNull()))
		session.setMode(mode)
		assertEquals(mode, session.mode.value, "probe sanity: the mode was entered")

		return session
	}

	private fun EditorSession.selectVertices(vertices: Set<Int>, ids: List<DrawableId>) {
		val elements = vertices.map { vertexIndex -> MeshElement.Vertex(vertexIndex) }.toSet()
		setMeshSelection(meshSelection.value.copy(elementsByOwner = ids.associate { id -> ElementOwner.Drawable(id) to elements }))
	}

	private fun EditorSession.meshOf(id: DrawableId): DrawableMesh = assertNotNull(model.value.meshOf(id))

	private fun EditorSession.stepCount(): Int = historyView.value.steps.size

	/** Reshapes [id] in Edit mode's way, so that it is drawn at [world]. */
	private fun EditorSession.reshape(id: DrawableId, world: FloatArray) {
		val rest = assertNotNull(captureDrawableWorld(model.value, emptyMap(), id)).worldToRest(world)
		commitMeshPositions(MeshChange.TransformVertices(mapOf(id to (0 until world.size / 2).toList()), ElementEditKind.Grab), mapOf(id to rest))
		assertArrayNear(world, model.value.worldOf(id), tolerance, "probe sanity: the mesh was reshaped")
	}

	/** Twice the signed area of the triangle of three of [points]. */
	private fun areaOf(points: FloatArray, first: Int, second: Int, third: Int): Float =
		(points[second * 2] - points[first * 2]) * (points[third * 2 + 1] - points[first * 2 + 1]) - (points[third * 2] - points[first * 2]) * (points[second * 2 + 1] - points[first * 2 + 1])

	/** [shape] with its four points moved by up to 9 px, by amounts that cancel along both of its axes. */
	private fun bend(shape: FloatArray): FloatArray {
		val amounts = floatArrayOf(areaOf(shape, 1, 2, 3), -areaOf(shape, 0, 2, 3), areaOf(shape, 0, 1, 3), -areaOf(shape, 0, 1, 2))
		val largest = amounts.maxOf { amount -> abs(amount) }

		return FloatArray(8) { component -> shape[component] + amounts[component / 2] / largest * (if (component % 2 == 0) 9f else -4f) }
	}

	private val scramble = floatArrayOf(6f, -3f, -4f, 5f, 2f, 7f, -5f, -6f)

	/** The mesh's default form is its layout here, so the stored values come back and the mesh shares one array again. */
	@Test
	fun aReshapedMeshGoesBackToTheLayoutOfItsUvs() {
		for ((name, model, id) in cases()) {
			val laidOut = model.worldOf(id)

			for (vertices in listOf(setOf(2), setOf(0, 1, 2, 3))) {
				val session = session(model, EditorMode.Edit, SelectionTarget.Drawable(id))
				val scrambled = FloatArray(8) { component -> laidOut[component] + scramble[component] }
				session.reshape(id, scrambled)
				val reshaped = session.model.value
				session.selectVertices(vertices, listOf(id))
				val steps = session.stepCount()

				session.resetSelectedToUvShape()

				val expected = FloatArray(8) { component -> if (component / 2 in vertices) laidOut[component] else scrambled[component] }
				assertArrayNear(expected, session.model.value.worldOf(id), tolerance, "$name, $vertices")
				assertEquals(vertices.size == 4, session.meshOf(id).localPositions === session.meshOf(id).defaultPositions, "$name, $vertices: one array again once every vertex is back")
				assertEquals(steps + 1, session.stepCount(), name)
				assertEquals("change.mesh.resetToUvShape", session.historyView.value.steps.last().labelKey)

				session.resetSelectedToUvShape()
				assertEquals(steps + 1, session.stepCount(), "$name, $vertices: a second reset records nothing")
				assertEquals("notice.defaultForm.alreadyUvShape", session.notice.value?.messageKey)

				session.undo()
				assertSame(reshaped, session.model.value, "$name: one undo takes it back")
			}
		}
	}

	/** A default form set to a sculpted shape says where the layout goes and how large it is, and stays as it is itself. */
	@Test
	fun aSculptedDefaultFormOnlyPlacesTheLayout() {
		for ((name, model, id) in cases()) {
			val laidOut = model.worldOf(id)
			val sculpted = bend(laidOut)
			val session = session(model, EditorMode.Edit, SelectionTarget.Drawable(id))
			session.reshape(id, sculpted)
			session.setShownFormsAsDefault()
			val default = session.meshOf(id).defaultPositions
			val uvs = session.meshOf(id).uvs
			session.selectVertices(setOf(0, 3), listOf(id))

			session.resetSelectedToUvShape()

			assertArrayNear(FloatArray(8) { component -> if (component / 2 in setOf(0, 3)) laidOut[component] else sculpted[component] }, session.model.value.worldOf(id), tolerance, "$name: only the selected vertices")

			session.selectVertices(setOf(0, 1, 2, 3), listOf(id))
			session.resetSelectedToUvShape()

			assertArrayNear(laidOut, session.model.value.worldOf(id), tolerance, name)
			assertSame(default, session.meshOf(id).defaultPositions, "$name: the default form stays")
			assertSame(uvs, session.meshOf(id).uvs, "$name: and so do the UVs")

			session.resetSelectedToDefaultForm()
			assertArrayNear(sculpted, session.model.value.worldOf(id), tolerance, "$name: which a reset still goes back to")
		}
	}

	/**
	 * A copy placed elsewhere has the UVs of what it was copied from, and still neither moves nor pulls on the rest: a
	 * whole face moved and turned, and a lone vertex, which has no shape of its own.
	 */
	@Test
	fun aCopyPlacedElsewhereDoesNotStretchTheMesh() {
		for ((name, model, id) in cases()) {
			val laidOut = model.worldOf(id)

			for (isFace in listOf(true, false)) {
				val session = session(model, EditorMode.Edit, SelectionTarget.Drawable(id))
				session.selectVertices(if (isFace) session.meshOf(id).indices.take(3).toSet() else setOf(3), listOf(id))
				assertTrue(session.duplicateSelectedElements(), "probe sanity: $name was copied")
				val copied = session.model.value.worldOf(id)
				val turned = applyAffine(copied, rotationAboutAffine(copied[0], copied[1], 0.5f))
				val placed = FloatArray(copied.size) { component -> if (component < laidOut.size) laidOut[component] else turned[component] + if (component % 2 == 0) 60f else -25f }
				val copies = (laidOut.size / 2 until placed.size / 2).toSet()
				val rest = assertNotNull(captureDrawableWorld(session.model.value, emptyMap(), id)).newVerticesToRest(placed, copies)
				session.commitMeshPositions(MeshChange.TransformVertices(mapOf(id to copies.toList()), ElementEditKind.Grab), mapOf(id to rest))
				val everyVertex = (0 until placed.size / 2).toSet()
				session.selectVertices(everyVertex, listOf(id))
				val steps = session.stepCount()

				session.resetSelectedToUvShape()

				assertEquals(steps, session.stepCount(), "$name, face $isFace: nothing was reshaped, so nothing moves")

				session.reshape(id, FloatArray(placed.size) { component -> placed[component] + scramble[component % scramble.size] })
				session.selectVertices(everyVertex, listOf(id))
				session.resetSelectedToUvShape()

				assertArrayNear(placed, session.model.value.worldOf(id), tolerance, "$name, face $isFace")
				assertSame(session.meshOf(id).localPositions, session.meshOf(id).defaultPositions, "$name, face $isFace: one array again")
			}
		}
	}

	/** Each piece of a sculpted default form places its own layout. */
	@Test
	fun aCopyOfASculptedMeshIsPlacedByItsOwnDefaultForm() {
		for ((name, model, id) in cases()) {
			val laidOut = model.worldOf(id)
			val session = session(model, EditorMode.Edit, SelectionTarget.Drawable(id))
			session.selectVertices(setOf(0, 1, 2, 3), listOf(id))
			assertTrue(session.duplicateSelectedElements(), "probe sanity: $name was copied")
			val clean = laidOut + FloatArray(8) { component -> laidOut[component] + if (component % 2 == 0) 60f else -25f }
			session.reshape(id, bend(laidOut) + bend(clean.copyOfRange(8, 16)))
			session.setShownFormsAsDefault()
			session.selectVertices((0 until 8).toSet(), listOf(id))

			session.resetSelectedToUvShape()

			assertArrayNear(clean, session.model.value.worldOf(id), tolerance, name)
		}
	}

	/** A mesh whose UVs were never laid out is left alone, and does not hold up the one beside it. */
	@Test
	fun aMeshWithFlatUvsIsSkippedAndCounted() {
		val flat = DrawableId("flat")
		val rig = latticeRigModel()
		val art = rig.drawables.single { drawable -> drawable.id == LATTICE_RIG_ART }
		val model = rig.copy(drawables = rig.drawables + art.copy(id = flat, name = "flat")).laidOut(LATTICE_RIG_ART)
		val laidOut = model.worldOf(LATTICE_RIG_ART)
		val session = session(model, EditorMode.Edit, SelectionTarget.Drawable(flat), SelectionTarget.Drawable(LATTICE_RIG_ART))
		session.reshape(LATTICE_RIG_ART, bend(laidOut))
		session.selectVertices(setOf(0, 1, 2, 3), listOf(flat, LATTICE_RIG_ART))
		val flatBefore = session.meshOf(flat)

		session.resetSelectedToUvShape()

		assertArrayNear(laidOut, session.model.value.worldOf(LATTICE_RIG_ART), tolerance, "the mesh with a layout")
		assertSame(flatBefore, session.meshOf(flat))
		assertEquals("notice.defaultForm.noUvShape" to listOf("1"), session.notice.value?.let { notice -> notice.messageKey to notice.arguments })

		session.selectVertices(setOf(0, 1), listOf(flat))
		val steps = session.stepCount()
		session.resetSelectedToUvShape()
		assertEquals(steps, session.stepCount(), "alone it records nothing")
	}

	@Test
	fun nothingSelectedSaysSo() {
		val session = session(latticeRigModel().laidOut(LATTICE_RIG_ART), EditorMode.Edit, SelectionTarget.Drawable(LATTICE_RIG_ART))
		val steps = session.stepCount()

		session.resetSelectedToUvShape()

		assertEquals(steps, session.stepCount())
		assertEquals("notice.defaultForm.nothingSelected", session.notice.value?.messageKey)
	}

	@Test
	fun itDoesNothingAwayFromAnEditedMesh() {
		val model = latticeRigModel().withDefaultLattices().laidOut(LATTICE_RIG_ART)

		for ((mode, target) in listOf(
			EditorMode.Object to SelectionTarget.Drawable(LATTICE_RIG_ART),
			EditorMode.Edit to SelectionTarget.Deformer(LATTICE_RIG_BODY),
			EditorMode.Pose to SelectionTarget.Deformer(LATTICE_RIG_BODY),
		)) {
			val session = session(model, mode, target)

			session.resetSelectedToUvShape()

			assertSame(model, session.model.value, "$mode over $target")
			assertTrue(session.notice.value == null, "$mode over $target: and says nothing")
		}
	}
}