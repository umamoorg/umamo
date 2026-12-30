package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.KeyformAim
import org.umamo.edit.MeshElement
import org.umamo.edit.ParameterSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TargetShape
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.editTopologyOf
import org.umamo.edit.keyform.PoseKeyKind
import org.umamo.edit.keyform.captureKeysOnTracks
import org.umamo.edit.keyform.posedKeyTracks
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.transform.meshBounds
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.eval.gridLatticeAt
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.eval.withDefaultLattices
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.deformerId
import org.umamo.runtime.model.drawableId
import org.umamo.runtime.model.isFlat
import org.umamo.runtime.model.latticeDepthOf
import org.umamo.runtime.model.meshOf
import org.umamo.runtime.model.valuesFor
import org.umamo.ui.assertArrayNear
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_HEAD
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_PARAMETER
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.editOwnerGeometries
import org.umamo.ui.viewport.viewport2d.handleToShapeRequest
import org.umamo.ui.viewport.viewport2d.latticeRigModel
import org.umamo.ui.viewport.viewport2d.latticeRigModelWithBodyDepth
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The area an operation strip would register in. */
private const val STRIP_AREA = "area-1"

/**
 * Tests Set as Default and Reset to Default: which shape each mode sets, that setting moves nothing drawn, that a reset
 * puts the selected points back under every kind of parent, and that no other edit changes the default form.
 */
class DefaultFormEditsTest {
	private val tolerance = 1e-2f

	/** The share of a mesh's own size each coordinate of its default form sits away from its base, so the two are different shapes. */
	private val offsets = floatArrayOf(0.3f, -0.2f, 0.1f, 0.4f, -0.25f, 0.15f, 0.2f, 0.35f)

	/** This model with a default form on [id] that is not its base. */
	private fun PuppetModel.reshaped(id: DrawableId): PuppetModel =
		copy(
			drawables =
				drawables.map { drawable ->
					val mesh = drawable.mesh

					if (drawable.id == id && mesh != null) {
						val size = meshBounds(mesh.localPositions).width
						drawable.copy(mesh = mesh.withPositions(mesh.positions, mesh.localPositions, FloatArray(mesh.localPositions.size) { component -> mesh.localPositions[component] + offsets[component] * size }))
					} else {
						drawable
					}
				},
		)

	/** This model with [deformerId]'s default form moved by [delta] in its parent's space, and [depth] deeper at every point. */
	private fun PuppetModel.withDefaultMoved(deformerId: DeformerId, delta: Float, depth: Float = 0f): PuppetModel =
		copy(
			deformers =
				deformers.map { deformer ->
					if (deformer is Deformer.Warp && deformer.id == deformerId) {
						val default = assertNotNull(deformer.defaultLattice)
						val pointCount = default.controlPoints.size / 2
						deformer.copy(
							defaultLattice =
								WarpLatticeForm(
									FloatArray(pointCount * 2) { component -> default.controlPoints[component] + delta * (1 + component % 3) },
									latticeDepthOf(FloatArray(pointCount) { pointIndex -> default.depth.valuesFor(pointCount)[pointIndex] + depth * (1 + pointIndex) }),
								),
						)
					} else {
						deformer
					}
				},
		)

	private fun EditorSession.meshOf(id: DrawableId): DrawableMesh = assertNotNull(model.value.meshOf(id))

	private fun EditorSession.warp(id: DeformerId): Deformer.Warp = model.value.deformerById.getValue(id) as Deformer.Warp

	private fun EditorSession.stepCount(): Int = historyView.value.steps.size

	/** A session over [model] in [mode] with [targets] selected, the last active. */
	private fun session(model: PuppetModel, mode: EditorMode, vararg targets: SelectionTarget): EditorSession {
		val session = EditorSession(model)
		session.setSelection(Selection(targets.toSet(), targets.lastOrNull()))
		session.setMode(mode)
		assertEquals(mode, session.mode.value, "probe sanity: the mode was entered")

		return session
	}

	/** Selects [points] of each of [owners] in the open edit session. */
	private fun EditorSession.selectPoints(owners: Map<ElementOwner, Set<Int>>) {
		setMeshSelection(meshSelection.value.copy(elementsByOwner = owners.mapValues { (_, points) -> points.map { pointIndex -> MeshElement.Vertex(pointIndex) }.toSet() }))
	}

	private fun PuppetModel.worldOf(id: DrawableId): FloatArray = assertNotNull(captureDrawableWorld(this, emptyMap(), id)).world

	/** Moves the median of what is selected 7 px right, through the path every drag, typed value, and snap commits by. */
	private fun EditorSession.moveSelected() {
		val stage = elementEditStage()
		val owners = meshSelection.value.owners
		val geometries = captureDrawableWorlds(model.value, stage.pose, owners.mapNotNull { owner -> owner.drawableId }) + captureLatticeWorlds(model.value, owners.mapNotNull { owner -> owner.deformerId }, stage)
		val topologies = owners.associateWith { owner -> assertNotNull(model.value.editTopologyOf(owner)) }
		val move = assertNotNull(coveredMedianMove(meshSelection.value, geometries, topologies, stage))
		moveCoveredMedianAdjustable(move, MedianCoordinate.X, move.median.worldX + 7f, STRIP_AREA)
	}

	/** Keys the posed lattices at the pose on [parameterId]. */
	private fun EditorSession.keyLattice(parameterId: ParameterId) {
		captureKeysOnTracks(assertNotNull(posedKeyTracks(PoseKeyKind.Lattice)), parameterId, KeyformAim.Pose)
	}

	// Set as Default

	@Test
	fun settingInEditModeTakesTheRestShapeAsOneStep() {
		for (id in StructureTestRig.drawableIds.map(::DrawableId)) {
			val session = session(StructureTestRig.model().reshaped(id), EditorMode.Edit, SelectionTarget.Drawable(id))
			val before = session.model.value
			val stepsBefore = session.stepCount()

			session.setShownFormsAsDefault()

			assertSame(session.meshOf(id).localPositions, session.meshOf(id).defaultPositions, "${id.raw}: the default is the base itself")
			assertSame(assertNotNull(before.meshOf(id)).localPositions, session.meshOf(id).localPositions, "${id.raw}: which did not change")
			assertEquals(stepsBefore + 1, session.stepCount())
			assertEquals("change.defaultForm.set", session.historyView.value.steps.last().labelKey)
			assertEquals("notice.defaultForm.set" to listOf("1"), session.notice.value?.let { notice -> notice.messageKey to notice.arguments })

			session.undo()
			assertSame(before, session.model.value, "${id.raw}: undo gives the old default back")
		}
	}

	/** An import's art may only look right away from the default pose, so the pose scrubbed to is what is set. */
	@Test
	fun settingInObjectModeTakesTheShapeAtThePose() {
		val right = DrawableId("right")
		val session = session(StructureTestRig.model(), EditorMode.Object, SelectionTarget.Drawable(right))
		session.commitPose(ParameterChange.SetValue(listOf(StructureTestRig.parameterId)), StructureTestRig.swung)
		val placesBefore = StructureTestRig.placesAt(session.model.value, StructureTestRig.swung)

		session.setShownFormsAsDefault()

		val mesh = session.meshOf(right)
		assertContentEquals(FloatArray(6) { component -> mesh.localPositions[component] + 5f }, mesh.defaultPositions, "the base and what the key adds to it")
		assertTrue(placesBefore.all { (name, points) -> points.contentEquals(StructureTestRig.placesAt(session.model.value, StructureTestRig.swung)[name]) }, "nothing drawn moved")
	}

	@Test
	fun settingInPoseModeTakesTheHeldLattice() {
		val session = session(latticeRigModelWithBodyDepth().withDefaultLattices(), EditorMode.Pose, SelectionTarget.Deformer(LATTICE_RIG_BODY))
		val held = WarpLatticeForm(floatArrayOf(1f, 2f, 43f, 4f, 5f, 46f, 47f, 48f), latticeDepthOf(floatArrayOf(1f, 2f, 3f, 4f)))
		session.commitPendingDeformerForms(DeformerChange.PoseLattice(listOf(LATTICE_RIG_BODY), ElementEditKind.Grab), DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_BODY to held)))

		session.setShownFormsAsDefault()

		assertSame(held, session.warp(LATTICE_RIG_BODY).defaultLattice)
		assertSame(held, session.pendingDeformerForms.value.lattices[LATTICE_RIG_BODY], "and it stays held")
	}

	@Test
	fun settingTakesALatticesShapeAndDepthAtThePose() {
		val session = session(latticeRigModelWithBodyDepth().withDefaultLattices(), EditorMode.Object, SelectionTarget.Deformer(LATTICE_RIG_BODY), SelectionTarget.Drawable(LATTICE_RIG_ART), SelectionTarget.Deformer(LATTICE_RIG_TURN))
		session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), mapOf(LATTICE_RIG_PARAMETER to 1f))

		session.setShownFormsAsDefault()

		assertContentEquals(floatArrayOf(10f, 20f, 30f, 40f), assertNotNull(session.warp(LATTICE_RIG_BODY).defaultLattice).depth.valuesFor(4), "the depth of the key the pose sits on")
		assertEquals(listOf("2"), session.notice.value?.arguments, "the warp and the drawable; a bone has no form to set")
	}

	@Test
	fun settingWhatIsSetAlreadyRecordsNoStep() {
		val session = session(latticeRigModel().withDefaultLattices(), EditorMode.Object, SelectionTarget.Deformer(LATTICE_RIG_BODY), SelectionTarget.Drawable(LATTICE_RIG_ART))
		val before = session.model.value
		val stepsBefore = session.stepCount()

		session.setShownFormsAsDefault()

		assertSame(before, session.model.value)
		assertEquals(stepsBefore, session.stepCount())
		assertEquals("notice.defaultForm.alreadySet", session.notice.value?.messageKey)
	}

	@Test
	fun settingWithNothingThatHasAFormSaysSo() {
		for (targets in listOf(emptyArray(), arrayOf<SelectionTarget>(SelectionTarget.Deformer(LATTICE_RIG_TURN)))) {
			val session = session(latticeRigModel().withDefaultLattices(), EditorMode.Object, *targets)

			session.setShownFormsAsDefault()

			assertEquals("notice.defaultForm.nothingToSet", session.notice.value?.messageKey)
		}
	}

	// Reset to Default

	/**
	 * Verifies against the mapping oracle that a reset vertex lands where the parent, or the skin's blend, carries the default form's
	 * offset from the base.
	 */
	@Test
	fun resettingAMeshPutsTheSelectedVerticesBackUnderEveryParent() {
		val cases =
			StructureTestRig.drawableIds.map { id -> StructureTestRig.model().reshaped(DrawableId(id)) to DrawableId(id) } +
				(SkinTestRig.model().reshaped(SkinTestRig.strip) to SkinTestRig.strip)

		for ((model, id) in cases) {
			val vertexCount = assertNotNull(model.meshOf(id)).vertexCount
			val base = assertNotNull(model.meshOf(id)).localPositions
			val default = assertNotNull(model.meshOf(id)).defaultPositions
			val worldBefore = model.worldOf(id)
			val geometry = assertNotNull(captureDrawableWorld(model, emptyMap(), id))
			val share = geometry.mapping.localToWorld(geometry.displayed)
			val defaultShare = geometry.mapping.localToWorld(FloatArray(default.size) { component -> geometry.displayed[component] + default[component] - base[component] })

			for (points in listOf(setOf(1), (0 until vertexCount).toSet())) {
				val session = session(model, EditorMode.Edit, SelectionTarget.Drawable(id))
				session.selectPoints(mapOf(ElementOwner.Drawable(id) to points))
				val stepsBefore = session.stepCount()

				session.resetSelectedToDefaultForm()

				val mesh = session.meshOf(id)
				val expected = FloatArray(default.size) { component -> if (component / 2 in points) default[component] else base[component] }
				assertContentEquals(expected, mesh.localPositions, "${id.raw}, $points: the stored values themselves")
				assertSame(default, mesh.defaultPositions, "${id.raw}: the default form stays")
				assertEquals(points.size == vertexCount, mesh.localPositions === mesh.defaultPositions, "${id.raw}, $points: one array again once every vertex is back")
				assertArrayNear(
					FloatArray(default.size) { component -> worldBefore[component] + if (component / 2 in points) defaultShare[component] - share[component] else 0f },
					session.model.value.worldOf(id),
					tolerance,
					"${id.raw}, $points",
				)
				assertEquals(stepsBefore + 1, session.stepCount())
				assertEquals("change.mesh.resetToDefault", session.historyView.value.steps.last().labelKey)

				session.resetSelectedToDefaultForm()
				assertEquals(stepsBefore + 1, session.stepCount(), "${id.raw}: a second reset records nothing")
				assertEquals("notice.defaultForm.alreadyReset", session.notice.value?.messageKey)

				session.undo()
				assertSame(model, session.model.value)
			}
		}
	}

	/** The rest shape goes back, keyed motion and depth motion stay, and nothing inside the warp moves. */
	@Test
	fun resettingALatticeInEditModeKeepsItsMotionAndItsChildren() {
		val model = latticeRigModelWithBodyDepth().withDefaultLattices().withDefaultMoved(LATTICE_RIG_BODY, 2f, depth = 3f)
		val session = session(model, EditorMode.Edit, SelectionTarget.Deformer(LATTICE_RIG_BODY))
		session.selectPoints(mapOf(ElementOwner.Deformer(LATTICE_RIG_BODY) to setOf(0, 3)))
		val default = assertNotNull(session.warp(LATTICE_RIG_BODY).defaultLattice)
		val headBefore = assertNotNull(warpLatticeAt(model, emptyMap(), LATTICE_RIG_HEAD)).world
		val restBefore = assertNotNull(session.warp(LATTICE_RIG_BODY).gridLatticeAt(model.poseValueLookup(emptyMap())))

		session.resetSelectedToDefaultForm()

		val rest = assertNotNull(session.warp(LATTICE_RIG_BODY).gridLatticeAt(session.model.value.poseValueLookup(emptyMap())))
		val reset = setOf(0, 3)
		assertArrayNear(FloatArray(8) { component -> if (component / 2 in reset) default.controlPoints[component] else restBefore.controlPoints[component] }, rest.controlPoints, 1e-4f, "the points")
		assertArrayNear(FloatArray(4) { pointIndex -> if (pointIndex in reset) default.depth.valuesFor(4)[pointIndex] else restBefore.depth.valuesFor(4)[pointIndex] }, rest.depth.valuesFor(4), 1e-4f, "their depths")
		assertSame(default, session.warp(LATTICE_RIG_BODY).defaultLattice)
		assertArrayNear(headBefore, assertNotNull(warpLatticeAt(session.model.value, emptyMap(), LATTICE_RIG_HEAD)).world, tolerance, "the warp inside stays in place")
		assertEquals("change.lattice.resetToDefault", session.historyView.value.steps.last().labelKey)

		fun motionOf(model: PuppetModel): FloatArray {
			val cells = assertNotNull((model.deformerById.getValue(LATTICE_RIG_BODY) as Deformer.Warp).geometryGrid).cells
			val low = cells.first().form.depth.valuesFor(4)
			val high = cells.last().form.depth.valuesFor(4)

			return FloatArray(4) { pointIndex -> high[pointIndex] - low[pointIndex] }
		}

		assertArrayNear(motionOf(model), motionOf(session.model.value), 1e-4f, "the keyed motion in depth")

		val steps = session.stepCount()
		session.resetSelectedToDefaultForm()
		assertEquals(steps, session.stepCount(), "a second reset records nothing")
		assertEquals("notice.defaultForm.alreadyReset", session.notice.value?.messageKey)
	}

	/** A warp and the warp inside it both land on their default forms, the inner one's as its parent's reset carried it. */
	@Test
	fun resettingNestedLatticesPutsBothBack() {
		val model = latticeRigModel().withDefaultLattices().withDefaultMoved(LATTICE_RIG_BODY, 2f).withDefaultMoved(LATTICE_RIG_HEAD, 0.05f)
		val session = session(model, EditorMode.Edit, SelectionTarget.Deformer(LATTICE_RIG_HEAD), SelectionTarget.Deformer(LATTICE_RIG_BODY))
		val warps = listOf(LATTICE_RIG_BODY, LATTICE_RIG_HEAD)
		assertEquals(warps.toSet(), session.meshSelection.value.deformerIds.toSet(), "probe sanity: both are open")
		session.selectPoints(warps.associate { id -> ElementOwner.Deformer(id) to setOf(0, 1, 2, 3) })

		session.resetSelectedToDefaultForm()

		for (id in warps) {
			val rest = assertNotNull(session.warp(id).gridLatticeAt(session.model.value.poseValueLookup(emptyMap())))
			assertArrayNear(assertNotNull(session.warp(id).defaultLattice).controlPoints, rest.controlPoints, 1e-4f, id.raw)
		}

		val steps = session.stepCount()
		session.resetSelectedToDefaultForm()
		assertEquals(steps, session.stepCount(), "one press is enough for both")
	}

	/** At a pose the reset is held until it is keyed, the points left out keeping their exact values. */
	@Test
	fun resettingInPoseModeHoldsTheStoredValues() {
		val model = latticeRigModelWithBodyDepth().withDefaultLattices().withDefaultMoved(LATTICE_RIG_BODY, 2f, depth = 3f)
		val session = session(model, EditorMode.Pose, SelectionTarget.Deformer(LATTICE_RIG_BODY))
		session.selectPoints(mapOf(ElementOwner.Deformer(LATTICE_RIG_BODY) to setOf(1)))
		val default = assertNotNull(session.warp(LATTICE_RIG_BODY).defaultLattice)
		val shown = assertNotNull(session.warp(LATTICE_RIG_BODY).gridLatticeAt(model.poseValueLookup(emptyMap())))

		session.resetSelectedToDefaultForm()

		assertSame(model, session.model.value, "the rig waits for a key")
		val held = assertNotNull(session.pendingDeformerForms.value.lattices[LATTICE_RIG_BODY])
		assertContentEquals(FloatArray(8) { component -> if (component / 2 == 1) default.controlPoints[component] else shown.controlPoints[component] }, held.controlPoints)
		assertContentEquals(FloatArray(4) { pointIndex -> if (pointIndex == 1) default.depth.valuesFor(4)[1] else shown.depth.valuesFor(4)[pointIndex] }, held.depth.valuesFor(4))
		assertEquals("change.pose.resetToDefault", session.historyView.value.steps.last().labelKey)

		session.undo()
		assertNull(session.pendingDeformerForms.value.lattices[LATTICE_RIG_BODY])
	}

	@Test
	fun resettingWithNothingSelectedSaysSo() {
		val session = session(latticeRigModel().withDefaultLattices().withDefaultMoved(LATTICE_RIG_BODY, 2f), EditorMode.Edit, SelectionTarget.Deformer(LATTICE_RIG_BODY))
		session.selectPoints(emptyMap())
		val steps = session.stepCount()

		session.resetSelectedToDefaultForm()

		assertEquals(steps, session.stepCount())
		assertEquals("notice.defaultForm.nothingSelected", session.notice.value?.messageKey)
	}

	@Test
	fun resettingInObjectModeDoesNothing() {
		val model = latticeRigModel().withDefaultLattices().withDefaultMoved(LATTICE_RIG_BODY, 2f)
		val session = session(model, EditorMode.Object, SelectionTarget.Deformer(LATTICE_RIG_BODY))

		session.resetSelectedToDefaultForm()

		assertSame(model, session.model.value)
	}

	// Every other edit

	/** A bend keyed over the default key would otherwise be the only shape the warp has. */
	@Test
	fun aLatticeBentAndKeyedOverItsDefaultKeyGoesBackToItsBirth() {
		val art = SelectionTarget.Drawable(LATTICE_RIG_ART)
		val session = session(latticeRigModel(), EditorMode.Object, art)
		session.createWarpAdjustable(STRIP_AREA)
		val warpId = session.selection.value.targets.filterIsInstance<SelectionTarget.Deformer>().single().id
		val birth = assertNotNull(session.warp(warpId).defaultLattice)
		session.setSelection(Selection(setOf(SelectionTarget.Deformer(warpId)), SelectionTarget.Deformer(warpId)))
		session.setParameterSelection(ParameterSelection(setOf(LATTICE_RIG_PARAMETER), LATTICE_RIG_PARAMETER))
		session.setMode(EditorMode.Pose)
		session.selectPoints(mapOf(ElementOwner.Deformer(warpId) to (0 until birth.controlPoints.size / 2).toSet()))

		fun shown(): WarpLatticeForm = assertNotNull(session.warp(warpId).gridLatticeAt(session.model.value.poseValueLookup(session.pose.value)))

		val stage = session.elementEditStage()
		assertNotNull(handleToShapeRequest(session, editOwnerGeometries(session.model.value, session.meshSelection.value.owners, stage), stage, TargetShape.Cylinder, STRIP_AREA))
		session.keyLattice(LATTICE_RIG_PARAMETER)
		assertFalse(shown().depth.isFlat, "probe sanity: the cylinder was keyed at the default pose")
		assertSame(birth, session.warp(warpId).defaultLattice, "bending and keying leave the default form")

		session.resetSelectedToDefaultForm()
		session.keyLattice(LATTICE_RIG_PARAMETER)

		val pointCount = birth.controlPoints.size / 2
		assertContentEquals(birth.controlPoints, shown().controlPoints, "every point, to the bit")
		assertContentEquals(birth.depth.valuesFor(pointCount), shown().depth.valuesFor(pointCount), "and every depth")
		assertTrue(session.pendingDeformerForms.value.isEmpty, "the key consumed what was held")
	}

	@Test
	fun movingPointsLeavesTheDefaultForm() {
		val onAMesh = session(latticeRigModel(), EditorMode.Edit, SelectionTarget.Drawable(LATTICE_RIG_ART))
		val meshDefault = onAMesh.meshOf(LATTICE_RIG_ART).defaultPositions
		onAMesh.selectPoints(mapOf(ElementOwner.Drawable(LATTICE_RIG_ART) to setOf(0)))
		onAMesh.moveSelected()
		assertEquals(7f, onAMesh.meshOf(LATTICE_RIG_ART).localPositions[0], "probe sanity: the vertex moved")
		assertSame(meshDefault, onAMesh.meshOf(LATTICE_RIG_ART).defaultPositions)
		onAMesh.resetSelectedToDefaultForm()
		assertSame(meshDefault, onAMesh.meshOf(LATTICE_RIG_ART).localPositions, "and a reset undoes the drag")

		for (mode in listOf(EditorMode.Edit, EditorMode.Pose)) {
			val onALattice = session(latticeRigModel().withDefaultLattices(), mode, SelectionTarget.Deformer(LATTICE_RIG_BODY))
			val latticeDefault = onALattice.warp(LATTICE_RIG_BODY).defaultLattice
			onALattice.selectPoints(mapOf(ElementOwner.Deformer(LATTICE_RIG_BODY) to setOf(0)))
			onALattice.moveSelected()
			val lattice = onALattice.pendingDeformerForms.value.lattices[LATTICE_RIG_BODY] ?: assertNotNull(onALattice.warp(LATTICE_RIG_BODY).gridLatticeAt(onALattice.model.value.poseValueLookup(emptyMap())))
			assertTrue(abs(lattice.controlPoints[0] - 7f) < tolerance, "probe sanity: the point moved in $mode mode")
			assertSame(latticeDefault, onALattice.warp(LATTICE_RIG_BODY).defaultLattice, "$mode mode")
		}
	}
}