package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.NoticePlacement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.change.WeightChange
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.bindParameters
import org.umamo.edit.weight.weightsAt
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.skinProblems
import org.umamo.ui.assertArrayNear
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests binding from the selection over the skin rig's strip, without its skin and with its keyed shape on a parameter of
 * its own, so that the shape can play while the bones rest.  A bind must move nothing at the default pose and leave that
 * shape as it was, and whatever it could not do as asked is said in one notice.
 */
class BoneBindCaptureTest {
	private val wave = ParameterId("Wave")
	private val tolerance = 2e-3f
	private val upper = SelectionTarget.Deformer(SkinTestRig.upper)
	private val lower = SelectionTarget.Deformer(SkinTestRig.lower)
	private val strip = SelectionTarget.Drawable(SkinTestRig.strip)
	private val loose = SelectionTarget.Deformer(DeformerId("loose"))
	private val unshaped = SelectionTarget.Deformer(DeformerId("unshaped"))
	private val adrift = SelectionTarget.Deformer(DeformerId("adrift"))
	private val flat = SelectionTarget.Deformer(DeformerId("flat"))
	private val bare = SelectionTarget.Drawable(DrawableId("bare"))
	private val hidden = SelectionTarget.Drawable(DrawableId("hidden"))

	/**
	 * The strip under its cage with no skin, waving on a parameter nothing else is keyed on.  The cage narrows toward its
	 * foot, so a wave is as wide as the height it is drawn at makes it, and every key lifts the strip off its base, so the
	 * height it is drawn at is not its base's.  Beside it are the things a bind can trip on: a warp under no bone, a warp
	 * with no shape, a bone and a drawable under that one, which the pose so does not draw, a bone scaled to nothing on
	 * the strip's last vertex, and a drawable with no mesh.
	 *
	 * @param Function shaped A change to the strip.
	 * @return PuppetModel The rig.
	 */
	private fun rig(shaped: (Drawable) -> Drawable = { drawable -> drawable }): PuppetModel {
		val skinned = SkinTestRig.model()
		val keyed = skinned.drawables.single { drawable -> drawable.id == SkinTestRig.strip }
		val ownGrid = assertNotNull(keyed.geometryGrid)
		val mesh = assertNotNull(keyed.mesh)
		val lift = 0.2f
		val lowered = DrawableMesh(mesh.positions, FloatArray(mesh.localPositions.size) { componentIndex -> mesh.localPositions[componentIndex] - if (componentIndex % 2 == 1) lift else 0f }, mesh.uvs, mesh.indices)
		val lifted = ownGrid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(FloatArray(mesh.localPositions.size) { componentIndex -> cell.form.positionDeltas[componentIndex] * 10f + if (componentIndex % 2 == 1) lift else 0f })) }
		val waving = shaped(keyed.copy(skin = null, mesh = lowered, geometryGrid = KeyformGrid(listOf(KeyformAxis(wave, ownGrid.axes.single().keys)), lifted)))
		val narrowing = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(floatArrayOf(0f, 0f, 200f, 0f, 60f, 200f, 140f, 200f)))))
		val square = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(floatArrayOf(0f, 0f, 200f, 0f, 0f, 200f, 200f, 200f)))))
		val drawables = listOf(waving, waving.copy(id = bare.id, name = "Bare", mesh = null, geometryGrid = null), waving.copy(id = hidden.id, name = "Hidden", parentDeformerId = unshaped.id))

		return skinned.copy(
			parameters = skinned.parameters + Parameter(wave, "Wave", -1f, 1f, 0f),
			deformers =
				skinned.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == SkinTestRig.cage) deformer.copy(geometryGrid = narrowing) else deformer } +
					listOf(
						Deformer.Warp(id = loose.id, name = "Loose Warp", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = square),
						Deformer.Warp(id = unshaped.id, name = "Unshaped Warp", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null),
						bone(adrift.id, "Adrift Bone", unshaped.id, 1f),
						bone(flat.id, "Flat Bone", null, 0f),
					),
			drawables = drawables,
			rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
		)
	}

	/**
	 * A bone that never moves, with its head on the strip's last vertex.
	 *
	 * @param DeformerId  id     The bone.
	 * @param String      name   Its name.
	 * @param DeformerId? parent Its parent.
	 * @param Float       scale  Its scale.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, name: String, parent: DeformerId?, scale: Float): Deformer.Rotation =
		Deformer.Rotation(id = id, name = name, parent = parent, partId = null, baseAngle = 0f, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(190f, 110f, 0f, scale)))), length = 60f)

	/**
	 * A session over a rig with the given things selected.
	 *
	 * @param PuppetModel     model   The rig.
	 * @param SelectionTarget targets The selection, the last of them active.
	 * @return EditorSession The session.
	 */
	private fun selecting(model: PuppetModel, vararg targets: SelectionTarget): EditorSession = EditorSession(model).apply { setSelection(Selection(targets.toSet(), targets.last())) }

	/**
	 * The strip in a session.
	 *
	 * @param EditorSession session The session.
	 * @return Drawable The strip.
	 */
	private fun stripIn(session: EditorSession): Drawable = session.model.value.drawables.single { drawable -> drawable.id == SkinTestRig.strip }

	/**
	 * How far the farthest of the strip's vertices is drawn from where another rig draws it.
	 *
	 * @param PuppetModel before The one rig.
	 * @param PuppetModel after  The other.
	 * @param Map         pose   The pose.
	 * @return Float The distance along the farther axis.
	 */
	private fun strayAt(before: PuppetModel, after: PuppetModel, pose: Map<ParameterId, Float>): Float {
		val was = SkinTestRig.worldOf(before, SkinTestRig.strip, pose)
		val now = SkinTestRig.worldOf(after, SkinTestRig.strip, pose)

		return was.indices.maxOf { componentIndex -> abs(was[componentIndex] - now[componentIndex]) }
	}

	@Test
	fun aBindMovesNothingAtRestAndTheKeyedShapePlaysOnWhileTheBonesRest() {
		for (method in listOf(BindMethod.Automatic, BindMethod.Envelope)) {
			val model = rig()
			val session = selecting(model, strip, upper, lower)
			val stepsBefore = session.historyView.value.steps.size

			session.bindSelectionToBones(method, "area")

			val bound = session.model.value
			val skin = assertNotNull(stripIn(session).skin, "$method")
			assertEquals(listOf(SkinTestRig.upper, SkinTestRig.lower), skin.influences.map { influence -> influence.deformerId }, "$method")
			assertTrue(skin.influences.all { influence -> influence.memberCount > 0 && influence.offsetGrid?.axes?.single()?.parameterId == wave }, "$method gives each group vertices and the strip's keys")
			assertEquals(emptyList(), stripIn(session).skinProblems(), "$method")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "$method is one step")
			assertEquals("area", session.adjustableOperation.value?.areaId, "$method")
			assertNull(session.notice.value, "$method did all it was asked")

			for (waveAt in listOf(null, -1f, 0.4f, 1f)) {
				val pose = if (waveAt == null) emptyMap() else mapOf(wave to waveAt)

				// Between two keys the cage bends the way a vertex goes, and a bone does not.
				val allowed = if (waveAt == 0.4f) 0.5f else tolerance

				assertTrue(strayAt(model, bound, pose) <= allowed, "$method, at a wave of $waveAt: ${strayAt(model, bound, pose)} px off")
				assertTrue(waveAt == null || strayAt(model, model.copy(drawables = model.drawables.map { drawable -> drawable.copy(geometryGrid = null) }), pose) > 5f, "the wave of $waveAt moves the strip")
			}

			assertTrue(strayAt(model, bound, mapOf(SkinTestRig.turn to 1f)) > 5f, "$method: and the strip goes with the bones once they turn")
		}
	}

	/**
	 * A bone's own envelope is in the bone's own space, so a bone drawn at twice its size gives weight twice as far out.
	 * The expected weights are worked out here from where the strip and the bone are drawn: the head on (100, -100), and
	 * the tail straight above it.
	 */
	@Test
	fun aBindByEnvelopeReadsTheBonesOwnEnvelope() {
		val doubled = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(100f, 100f, 0f, 2f))))
		val model = rig().let { base -> base.copy(deformers = base.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == SkinTestRig.upper) deformer.copy(geometryGrid = doubled, envelope = BoneEnvelope(headRadius = 15f, tailRadius = 5f, falloff = 30f)) else deformer }) }
		val drawn = SkinTestRig.worldOf(model, SkinTestRig.strip, emptyMap())
		val expected =
			List(drawn.size / 2) { vertexIndex ->
				val along = ((drawn[vertexIndex * 2 + 1] + 100f) / 120f).coerceIn(0f, 1f)
				val beyond = hypot(drawn[vertexIndex * 2] - 100f, drawn[vertexIndex * 2 + 1] + 100f - along * 120f) - (30f - along * 20f)

				if (beyond <= 0f) 1f else (1f - (beyond / 60f) * (beyond / 60f)).coerceAtLeast(0f)
			}
		val session = selecting(model, strip, upper)

		session.bindSelectionToBones(BindMethod.Envelope, null)

		val group = assertNotNull(stripIn(session).skin).influences.single()
		val weights = List(expected.size) { vertexIndex -> group.vertices.indexOf(vertexIndex).let { member -> if (member < 0) 0f else group.weights[member] } }

		assertTrue(expected.count { weight -> weight in 0.1f..0.99f } >= 2, "the case must reach into the falloff: $expected")
		assertArrayNear(expected.toFloatArray(), weights.toFloatArray(), 1e-3f, "the strip's weights")
	}

	/** A skin rests at the default pose, so that is where the art and the bones are measured, whatever pose is held. */
	@Test
	fun aBindMeasuresTheDefaultPoseWhateverPoseIsHeld() {
		val model = rig()
		val atRest = selecting(model, strip, upper, lower)
		val posed = selecting(model, strip, upper, lower)
		posed.commitPose(ParameterChange.SetValue(listOf(SkinTestRig.turn, wave)), mapOf(SkinTestRig.turn to 1f, wave to -1f))
		assertEquals(1f, posed.pose.value[SkinTestRig.turn], "the case must really be posed")

		for (session in listOf(atRest, posed)) {
			session.bindSelectionToBones(BindMethod.Automatic, null)
		}

		assertEquals(0f, strayAt(atRest.model.value, posed.model.value, emptyMap()))
		assertEquals(0f, strayAt(atRest.model.value, posed.model.value, mapOf(SkinTestRig.turn to 1f, wave to 0.4f)))
	}

	/** A strip that has a skin is bound from where it is drawn, so a second bone's group keeps it in place too. */
	@Test
	fun aSecondBindKeepsTheArtInPlaceToo() {
		val model = rig()
		val session = selecting(model, strip, upper)
		session.bindSelectionToBones(BindMethod.Envelope, null)
		session.setSelection(Selection(setOf(strip, lower), strip))

		session.bindSelectionToBones(BindMethod.Automatic, null)

		assertEquals(listOf(SkinTestRig.upper, SkinTestRig.lower), stripIn(session).skin?.influences?.filter { influence -> influence.memberCount > 0 }?.map { influence -> influence.deformerId })

		for (pose in listOf(emptyMap(), mapOf(wave to -1f), mapOf(wave to 1f))) {
			assertTrue(strayAt(model, session.model.value, pose) <= tolerance, "at $pose: ${strayAt(model, session.model.value, pose)} px off")
		}
	}

	/** Each thing a bind cannot do as asked has its own notice, which counts or names what it is about. */
	@Test
	fun whatABindCannotDoIsSaid() {
		val blendShape = BlendShapeBinding(wave, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(8) { 1f })))
		val withBlendShape = rig { drawable -> drawable.copy(blendShapes = listOf(blendShape)) }
		val cases =
			listOf(
				Triple(selecting(rig(), strip, bare, upper), "notice.bind.noMesh", "1"),
				Triple(selecting(rig(), strip, hidden, upper), "notice.bind.notDrawn", "1"),
				Triple(selecting(rig(), strip, upper, adrift), "notice.bind.bonesLeftOut", "1"),
				Triple(selecting(rig(), strip, upper, loose), "notice.bind.warpsWithNoBone", "1"),
				Triple(selecting(rig(), strip, upper, flat), "notice.weights.groupOutOfReach", "Flat Bone"),
				Triple(selecting(withBlendShape, strip, upper), "notice.bind.blendShapes", "1"),
			)

		for ((session, messageKey, argument) in cases) {
			session.bindSelectionToBones(BindMethod.Automatic, null)

			val notice = assertNotNull(session.notice.value, messageKey)
			assertEquals(messageKey, notice.messageKey)
			assertEquals(listOf(argument), notice.arguments, messageKey)
			assertEquals(NoticePlacement.NearCursor, notice.placement, messageKey)
			assertTrue(stripIn(session).skin?.influenceOf(SkinTestRig.upper)?.memberCount?.let { count -> count > 0 } == true, "$messageKey: the strip is bound to what it can be")
		}

		val several = selecting(rig(), strip, bare, upper, loose)
		several.bindSelectionToBones(BindMethod.Automatic, null)
		assertEquals("notice.bind.notes", several.notice.value?.messageKey, "one notice shows at a time, so two things are said as several")
	}

	/** An envelope bind leaves the cage some of the strip.  Working the weights out again takes the selected vertices off it, and moves nothing at rest. */
	@Test
	fun automaticWeightsMoveNothingAtRestAndTakeOnlyTheSelectedVertices() {
		val model = rig()

		for (vertices in listOf(null, setOf(2, 3))) {
			val session = selecting(model, strip, upper, lower)
			session.bindSelectionToBones(BindMethod.Envelope, null)
			val before = assertNotNull(stripIn(session).skin)
			val stepsBefore = session.historyView.value.steps.size
			assertTrue((1..3).all { vertexIndex -> before.parentWeightAt(vertexIndex) > 0.05f }, "the case starts with vertices the cage has a part in")

			if (vertices != null) {
				val owner = ElementOwner.Drawable(SkinTestRig.strip)
				session.setMode(EditorMode.Edit)
				session.setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to vertices.mapTo(LinkedHashSet<MeshElement>()) { vertexIndex -> MeshElement.Vertex(vertexIndex) })))
			}

			session.automaticWeightsOnSelection("area")

			val after = assertNotNull(stripIn(session).skin)

			for (vertexIndex in 0..3) {
				if (vertices == null || vertexIndex in vertices) {
					assertEquals(0f, after.parentWeightAt(vertexIndex), "vertex $vertexIndex is the bones' whole")
				} else {
					assertEquals(before.weightsAt(vertexIndex), after.weightsAt(vertexIndex), "vertex $vertexIndex was not selected")
				}
			}

			assertEquals(emptyList(), stripIn(session).skinProblems())
			assertEquals("change.weight.automatic", session.historyView.value.steps.last().labelKey)
			assertTrue(session.historyView.value.steps.size > stepsBefore)
			assertEquals("area", session.adjustableOperation.value?.areaId)
			assertNull(session.notice.value)

			for (pose in listOf(emptyMap(), mapOf(wave to -1f), mapOf(wave to 1f))) {
				assertTrue(strayAt(model, session.model.value, pose) <= tolerance, "$vertices at $pose: ${strayAt(model, session.model.value, pose)} px off")
			}
		}
	}

	/** Working weights out again says what it could not do as a bind does, and says nothing of a blend shape a bone had cut short before. */
	@Test
	fun whatAutomaticWeightsCannotDoIsSaid() {
		val withLooseWarp = selecting(rig(), strip, upper, loose)
		withLooseWarp.bindSelectionToBones(BindMethod.EmptyGroups, null)
		assertNull(withLooseWarp.notice.value)
		withLooseWarp.automaticWeightsOnSelection(null)
		assertEquals("notice.bind.warpsWithNoBone", withLooseWarp.notice.value?.messageKey)

		val shaped = selecting(rig { drawable -> drawable.copy(blendShapes = listOf(BlendShapeBinding(wave, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(8) { 1f }))))) }, strip, upper)
		shaped.bindSelectionToBones(BindMethod.EmptyGroups, null)
		shaped.automaticWeightsOnSelection(null)
		val first = assertNotNull(shaped.notice.value, "the group takes its first vertices off the blend shape")
		assertEquals("notice.bind.blendShapes", first.messageKey)
		shaped.automaticWeightsOnSelection(null)
		assertEquals(first.serial, shaped.notice.value?.serial, "and has them by the second time")

		val undrawn = selecting(rig(), hidden, upper)
		undrawn.mutate(WeightChange.AddGroup(hidden.id, SkinTestRig.upper)) { model ->
			model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == hidden.id) drawable.copy(skin = SkinBinding(listOf(SkinInfluence(SkinTestRig.upper, IntArray(0), FloatArray(0), FloatArray(0))))) else drawable })
		}
		val stepsBefore = undrawn.historyView.value.steps.size
		undrawn.automaticWeightsOnSelection(null)
		assertEquals("notice.bind.notDrawn", undrawn.notice.value?.messageKey)
		assertEquals(stepsBefore, undrawn.historyView.value.steps.size)
	}

	/** With no drawable that can be bound nothing is recorded, and the notice says why. */
	@Test
	fun aBindWithNothingToBindRecordsNothingAndSaysWhy() {
		for ((target, messageKey) in listOf(bare to "notice.bind.noMesh", hidden to "notice.bind.notDrawn")) {
			val model = rig()
			val session = selecting(model, target, upper)
			val stepsBefore = session.historyView.value.steps.size

			session.bindSelectionToBones(BindMethod.Automatic, null)

			assertSame(model, session.model.value, messageKey)
			assertEquals(stepsBefore, session.historyView.value.steps.size, messageKey)
			assertEquals(messageKey, session.notice.value?.messageKey)
			assertNull(session.adjustableOperation.value, "$messageKey: no row of the strip could change a thing")
		}
	}

	/** A blend shape goes on moving a vertex that keeps its parent, so an empty group takes nothing from it. */
	@Test
	fun emptyGroupsLeaveABlendShapeAsItWas() {
		val session = selecting(rig { drawable -> drawable.copy(blendShapes = listOf(BlendShapeBinding(wave, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(8) { 1f }))))) }, strip, upper)

		session.bindSelectionToBones(BindMethod.EmptyGroups, null)

		assertEquals(0, stripIn(session).skin?.influences?.single()?.memberCount)
		assertNull(session.notice.value)
	}

	/** A row of the strip runs the bind again.  What was said already is not said again, and what is new is. */
	@Test
	fun aRerunSaysOnlyWhatIsNew() {
		val session = selecting(rig(), strip, upper, loose)
		session.bindSelectionToBones(BindMethod.Automatic, null)
		val first = assertNotNull(session.notice.value)

		session.adjustLastOperation(bindParameters(BindMethod.Automatic, limit = 1))
		assertEquals(first.serial, session.notice.value?.serial, "the same warp got nothing again")

		session.adjustLastOperation(bindParameters(BindMethod.EmptyGroups, limit = 1))
		session.adjustLastOperation(bindParameters(BindMethod.Envelope, limit = 1))
		assertTrue(assertNotNull(session.notice.value).serial != first.serial, "after a run that was asked no weights, it is news")
	}
}