package org.umamo.edit

import org.umamo.edit.transform.MeshTransforms
import org.umamo.edit.transform.RotationAngleTracker
import org.umamo.edit.transform.TransformPivots
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.edit.transform.snapToGrid
import org.umamo.edit.transform.snapToWorldGrid
import org.umamo.edit.transform.wrapAngle
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies the modal-transform infrastructure: the axis-locked scale, the pivot-group builders
 * (shared anchor vs per-island Individual Origins), and the session's axis-constraint / pivot / cursor
 * / pie latches (toggle semantics, the Rotate exclusion, and the clear-on-latch discipline).
 */
class TransformStateTest {
	/** scaleVerticesAxis scales each axis independently about the pivot. */
	@Test
	fun scaleVerticesAxisScalesPerAxis() {
		val positions = floatArrayOf(2f, 3f, 4f, 5f)
		val scaled = MeshTransforms.scaleVerticesAxis(positions, setOf(0, 1), factorX = 2f, factorY = 1f, pivotX = 1f, pivotY = 1f)
		assertEquals(listOf(3f, 3f, 7f, 5f), scaled.toList(), "x doubles about the pivot, y is untouched")
		assertEquals(listOf(2f, 3f, 4f, 5f), positions.toList(), "the input array is never mutated")
	}

	/** sharedGroup wraps every covered vertex about one anchor; islandGroups split by connectivity. */
	@Test
	fun pivotGroupBuilders() {
		val shared = TransformPivots.sharedGroup(setOf(0, 1, 2), pivotX = 5f, pivotY = 6f)
		assertEquals(1, shared.size)
		assertEquals(setOf(0, 1, 2), shared.single().vertexIndices)
		assertEquals(5f, shared.single().pivotX)

		// Two disconnected triangles: vertices 0-2 at x=0..2, vertices 3-5 at x=10..12 (y = 0).
		val positions = floatArrayOf(0f, 0f, 2f, 0f, 1f, 2f, 10f, 0f, 12f, 0f, 11f, 2f)
		val triangles = intArrayOf(0, 1, 2, 3, 4, 5)
		val islands = TransformPivots.islandGroups(positions, setOf(0, 1, 2, 3, 4, 5), ElementTopology.ofTriangles(6, triangles))
		assertEquals(2, islands.size, "two components make two islands")
		val leftIsland = islands.first { group -> 0 in group.vertexIndices }
		assertEquals(setOf(0, 1, 2), leftIsland.vertexIndices)
		assertEquals(1f, leftIsland.pivotX, 1e-4f, "each island pivots about its own centroid")
	}

	private fun meshedSession(): EditorSession {
		val mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f), FloatArray(6), intArrayOf(0, 1, 2))
		val drawable =
			Drawable(
				id = DrawableId("d"),
				name = "d",
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = mesh,
				geometryGrid = null,
			)
		val model =
			PuppetModel(
				parameters = emptyList(),
				parts = emptyList(),
				deformers = emptyList(),
				drawables = listOf(drawable),
				rootChildren = emptyList(),
				rootPartId = null,
			)

		return EditorSession(model)
	}

	/** The axis constraint toggles only while a Grab / Scale is live, never for an Object Rotate, and clears with the operator. */
	@Test
	fun axisConstraintTogglesOnlyDuringGrabOrScale() {
		val session = meshedSession()
		val target = SelectionTarget.Drawable(DrawableId("d"))
		session.setSelection(Selection(setOf(target), target))

		// Idle: nothing to lock.
		session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
		assertNull(session.axisConstraint.value, "no constraint arms while idle")

		session.beginObjectOperator(MeshOperatorKind.Grab, "area-test")
		session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
		assertEquals(TransformAxisConstraint.AxisX, session.axisConstraint.value)
		session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
		assertEquals(TransformAxisConstraint.AxisZ, session.axisConstraint.value, "the other axis switches the lock")
		session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
		assertNull(session.axisConstraint.value, "the same axis releases the lock")

		session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
		session.clearObjectOperator()
		assertNull(session.axisConstraint.value, "clearing the operator clears the lock")

		// An Object Rotate has only the view axis.
		session.beginObjectOperator(MeshOperatorKind.Rotate, "area-test")
		session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
		assertNull(session.axisConstraint.value, "Rotate refuses the lock")
	}

	/** A Pose-mode Rotate rotates in depth: X and Z lock the axis it turns about, and the flag clears with the latch. */
	@Test
	fun aPoseRotateLocksTheAxisItRotatesAbout() {
		val session = PoseLatticeTestRig.posing(listOf(SelectionTarget.Deformer(PoseLatticeTestRig.cage)))
		session.selectAllMeshElements()

		session.beginMeshOperator(MeshOperatorKind.Rotate, "area-test")
		assertTrue(session.meshOperatorRotatesInDepth(MeshOperatorKind.Rotate), "a Pose Rotate rotates in depth")
		session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
		assertEquals(TransformAxisConstraint.AxisZ, session.axisConstraint.value)
		session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
		assertEquals(TransformAxisConstraint.AxisX, session.axisConstraint.value, "the other axis switches the turn")
		session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
		assertNull(session.axisConstraint.value, "the same axis goes back to the in-plane turn")

		session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
		session.clearMeshOperator()
		assertNull(session.axisConstraint.value, "clearing the operator clears the lock")
		assertFalse(session.activeMeshOperatorRotatesInDepth, "and the depth flag")

		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test")
		assertFalse(session.meshOperatorRotatesInDepth(MeshOperatorKind.Rotate), "a Grab latch never rotates in depth")
	}

	/** An operator interrupted by another tool's latch drops its depth and suppression flags with it. */
	@Test
	fun anInterruptedMeshOperatorDropsItsLatchFlags() {
		val session = PoseLatticeTestRig.posing(listOf(SelectionTarget.Deformer(PoseLatticeTestRig.cage)))
		session.selectAllMeshElements()

		session.beginMeshOperator(MeshOperatorKind.Rotate, "area-test")
		assertTrue(session.activeMeshOperatorRotatesInDepth, "the Pose Rotate latched rotating in depth")
		session.beginBoxSelect("area-test")
		assertNull(session.activeMeshOperator.value, "the box select took the latch")
		assertFalse(session.activeMeshOperatorRotatesInDepth, "the depth flag went with the operator")
		assertFalse(session.meshOperatorRotatesInDepth(MeshOperatorKind.Rotate))

		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test", suppressProportional = true)
		assertTrue(session.activeMeshOperatorSuppressesProportional, "the auto-grab latched suppressed")
		session.beginBoxSelect("area-test")
		assertFalse(session.activeMeshOperatorSuppressesProportional, "the suppression went with the operator")
	}

	/** An Edit-mode Rotate keeps only the view axis: X and Z stay no-ops. */
	@Test
	fun anEditRotateRefusesTheDepthLock() {
		val session = meshedSession()
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)))

		session.beginMeshOperator(MeshOperatorKind.Rotate, "area-test")
		assertFalse(session.meshOperatorRotatesInDepth(MeshOperatorKind.Rotate))
		session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
		assertNull(session.axisConstraint.value, "the Edit Rotate refuses the lock")
	}

	/** The depth rotation's pivot depth and surface stick, clamp, gather into the view state, and seed back from it. */
	@Test
	fun theDepthRotationSettingsStick() {
		val session = meshedSession()
		assertEquals(0f, session.pivotDepth.value, "the pivot starts on the art")
		assertEquals(DepthSurface.Unchanged, session.depthSurface.value, "the turn starts reading each point's own depth")

		session.setPivotDepth(120f)
		session.setDepthSurface(DepthSurface.Cylinder)
		assertEquals(120f, session.viewState().pivotDepth)
		assertEquals(DepthSurface.Cylinder, session.viewState().depthSurface)

		session.setPivotDepth(-1e9f)
		assertEquals(-PIVOT_DEPTH_LIMIT, session.pivotDepth.value, "a write clamps to the Depth row's range")
		session.setPivotDepth(Float.POSITIVE_INFINITY)
		assertEquals(PIVOT_DEPTH_LIMIT, session.pivotDepth.value, "an infinite write clamps too")
		session.setPivotDepth(Float.NaN)
		assertEquals(0f, session.pivotDepth.value, "a NaN lands on the art")

		val reopened = EditorSession(session.model.value, initialViewState = SessionViewState(pivotDepth = 64f, depthSurface = DepthSurface.Cylinder))
		assertEquals(64f, reopened.pivotDepth.value, "a saved state seeds the depth")
		assertEquals(DepthSurface.Cylinder, reopened.depthSurface.value)
	}

	/** T's cycle walks Unchanged, Flat, Cylinder, and Sphere and wraps, and the view state carries where it stopped. */
	@Test
	fun theDepthSurfaceCyclesAndSticks() {
		val session = meshedSession()

		session.cycleDepthSurface(announce = false)
		assertEquals(DepthSurface.Flat, session.depthSurface.value)
		session.cycleDepthSurface(announce = false)
		assertEquals(DepthSurface.Cylinder, session.viewState().depthSurface)
		session.cycleDepthSurface(announce = false)
		assertEquals(DepthSurface.Sphere, session.depthSurface.value)
		session.cycleDepthSurface(announce = false)
		assertEquals(DepthSurface.Unchanged, session.depthSurface.value, "the cycle wraps")
		assertNull(session.notice.value, "a silent cycle posts nothing")

		session.cycleDepthSurface(announce = true)
		assertEquals("notice.depthSurface.flat", session.notice.value?.messageKey, "an announced cycle names the surface")
		assertEquals(NoticePlacement.NearCursor, session.notice.value?.placement)
	}

	/** The cursor, pivot mode, and pie latches hold their values; undo clears the transient pie latch. */
	@Test
	fun cursorPivotAndPieState() {
		val session = meshedSession()
		assertNull(session.cursor2d.value, "no cursor before placement")
		session.setCursor2d(12f, 34f)
		assertEquals(Cursor2d(12f, 34f), session.cursor2d.value)

		assertEquals(TransformPivotMode.MedianPoint, session.pivotMode.value, "median is the default pivot")
		session.setPivotMode(TransformPivotMode.Cursor)
		assertEquals(TransformPivotMode.Cursor, session.pivotMode.value)

		session.openPieMenu(PieMenuKind.Snap)
		assertEquals(PieMenuKind.Snap, session.activePieMenu.value)
		session.closePieMenu()
		assertNull(session.activePieMenu.value)

		// A restore (undo) drops the pie latch but keeps the cursor and pivot mode (persistent editor state).
		val target = SelectionTarget.Drawable(DrawableId("d"))
		session.setSelection(Selection(setOf(target), target))
		session.openPieMenu(PieMenuKind.PivotMode)
		session.undo()
		assertNull(session.activePieMenu.value, "restore closes an open pie")
		assertEquals(Cursor2d(12f, 34f), session.cursor2d.value, "the cursor survives undo")
		assertEquals(TransformPivotMode.Cursor, session.pivotMode.value, "the pivot mode survives undo")
		assertTrue(session.canRedo.value)
	}

	/** Proportional editing toggles off/on remembering its configuration; a setting changed while off never enables it. */
	@Test
	fun proportionalEditToggleAndConfiguration() {
		val session = meshedSession()
		assertNull(session.proportionalEdit.value, "proportional editing starts off")

		session.toggleProportionalEdit()
		val enabled = session.proportionalEdit.value
		assertEquals(ProportionalFalloff.Smooth, enabled?.falloff, "smooth is the default falloff")
		assertEquals(DEFAULT_PROPORTIONAL_RADIUS_WORLD, enabled?.radiusWorld, "the default radius applies on first enable")
		assertEquals("notice.proportional.on", session.notice.value?.messageKey, "the toggle confirms with a notice")

		// Reconfigure, toggle off, toggle back on: the configuration is remembered.
		session.setProportionalFalloff(ProportionalFalloff.Sharp)
		session.setProportionalRadius(500f)
		session.toggleProportionalEdit()
		assertNull(session.proportionalEdit.value, "the second toggle disables")
		session.toggleProportionalEdit()
		assertEquals(ProportionalEditState(ProportionalFalloff.Sharp, 500f), session.proportionalEdit.value, "the configuration survives an off/on cycle")

		// The radius clamps to its bounds, and the settings flow tracks the live state while on.
		session.setProportionalRadius(0f)
		assertEquals(MIN_PROPORTIONAL_RADIUS_WORLD, session.proportionalEdit.value?.radiusWorld, "the radius clamps at the minimum")
		assertEquals(session.proportionalEdit.value, session.proportionalSettings.value, "the settings are the live state while on")

		// A falloff or radius change while off waits in the settings for the next toggle (Blender's rule).
		session.toggleProportionalEdit()
		session.setProportionalFalloff(ProportionalFalloff.Linear)
		session.setProportionalRadius(64f)
		assertNull(session.proportionalEdit.value, "a setting changed while off leaves proportional editing off")
		assertEquals(ProportionalEditState(ProportionalFalloff.Linear, 64f), session.proportionalSettings.value, "the settings carry the change")
		session.toggleProportionalEdit()
		assertEquals(ProportionalEditState(ProportionalFalloff.Linear, 64f), session.proportionalEdit.value, "the next toggle brings the change in")
	}

	/** The rotate accumulator crosses the atan2 branch cut, reverses through zero, and multi-turns. */
	@Test
	fun rotationAngleTrackerUnwrapsAndAccumulates() {
		val pi = PI.toFloat()

		// Start right at the branch cut and sweep across it: the tracker advances by the short arc
		// rather than jumping by ~2*pi.
		val tracker = RotationAngleTracker()
		assertEquals(0f, tracker.advance(pi - 0.1f), 1e-5f, "the first sample anchors at zero")
		assertEquals(0.15f, tracker.advance(-pi + 0.05f), 1e-5f, "crossing the cut adds the short arc, not ~2*pi")
		assertEquals(-0.05f, tracker.advance(pi - 0.15f), 1e-5f, "reversing walks back through zero into the other sign")
		assertEquals(-0.05f, tracker.advance(pi - 0.15f), 1e-5f, "the same sample twice adds nothing (re-derives are safe)")

		// A full circle in quarter steps accumulates ~2*pi (a raw subtraction could never exceed pi).
		val multiTurn = RotationAngleTracker()
		multiTurn.advance(0f)
		multiTurn.advance(pi / 2)
		multiTurn.advance(pi)
		multiTurn.advance(-pi / 2)
		assertEquals(2 * pi, multiTurn.advance(0f), 1e-4f, "a full sweep accumulates a whole turn")

		assertEquals(0f, wrapAngle(2 * pi), 1e-5f, "wrapAngle folds a whole turn to zero")
		assertEquals(-pi + 0.2f, wrapAngle(pi + 0.2f), 1e-5f, "wrapAngle folds past +pi into the negative side")
	}

	/** Connected Only toggles with a notice and never switches proportional editing itself on or off. */
	@Test
	fun proportionalConnectedOnlyToggle() {
		val session = meshedSession()
		session.toggleProportionalConnected()
		assertNull(session.proportionalEdit.value, "toggling while off leaves proportional editing off")
		assertEquals(true, session.proportionalSettings.value.connectedOnly, "the flag waits in the settings")
		assertEquals("notice.proportional.connected.on", session.notice.value?.messageKey, "the toggle confirms with a notice")
		session.toggleProportionalEdit()
		assertEquals(true, session.proportionalEdit.value?.connectedOnly, "the next toggle brings the flag in")

		session.toggleProportionalConnected()
		assertEquals(false, session.proportionalEdit.value?.connectedOnly, "the second toggle turns connected off")
		assertTrue(session.proportionalEdit.value != null, "proportional editing itself stays on")

		// Off/on cycles remember the flag with the rest of the configuration.
		session.toggleProportionalConnected()
		session.toggleProportionalEdit()
		session.toggleProportionalEdit()
		assertEquals(true, session.proportionalEdit.value?.connectedOnly, "connected only survives an off/on cycle")
	}

	/** Setting Connected Only outright is silent and never switches proportional editing on or off. */
	@Test
	fun proportionalConnectedSetIsSilent() {
		val session = meshedSession()
		session.setProportionalConnected(true)
		assertNull(session.proportionalEdit.value, "setting the flag while off leaves proportional editing off")
		assertEquals(true, session.proportionalSettings.value.connectedOnly, "the flag waits in the settings")
		assertNull(session.notice.value, "the setting control is its own confirmation: no notice")

		session.toggleProportionalEdit()
		session.setProportionalConnected(false)
		assertEquals(false, session.proportionalEdit.value?.connectedOnly, "while on, the live state takes the flag")
		assertEquals("notice.proportional.on", session.notice.value?.messageKey, "and the toggle's own notice is the last one")
	}

	/** A suppressed latch (the duplicate / rip auto-grab) opts the gesture out of proportional editing. */
	@Test
	fun suppressedMeshOperatorLatch() {
		val session = meshedSession()
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)))

		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test", suppressProportional = true)
		assertTrue(session.activeMeshOperatorSuppressesProportional, "the suppressed latch publishes its flag")

		// Clearing the operator resets the flag; a plain latch never inherits it.
		session.clearMeshOperator()
		assertTrue(!session.activeMeshOperatorSuppressesProportional, "clearing the operator resets the suppression")
		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test")
		assertTrue(!session.activeMeshOperatorSuppressesProportional, "a plain latch is never suppressed")
	}

	/**
	 * A latch that places new vertices takes no proportional weights, hands the placing to an operator that takes over,
	 * and is over once a step is recorded or the operator ends.
	 */
	@Test
	fun aLatchPlacingNewVerticesLastsUntilTheyArePlaced() {
		val session = meshedSession()
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)))

		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test", placesNewVertices = true)
		assertTrue(session.activeMeshOperatorPlacesNewVertices)
		assertFalse(session.meshOperatorTakesProportional(MeshOperatorKind.Grab), "nothing but the new vertices moves")

		session.beginMeshOperator(MeshOperatorKind.Rotate, "area-test")
		assertTrue(session.activeMeshOperatorPlacesNewVertices, "the Rotate goes on placing them")
		assertFalse(session.meshOperatorTakesProportional(MeshOperatorKind.Rotate))

		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(1)))
		assertFalse(session.activeMeshOperatorPlacesNewVertices, "a recorded step ends it, even one that only selects more")

		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test", placesNewVertices = true)
		session.clearMeshOperator()
		assertFalse(session.activeMeshOperatorPlacesNewVertices, "and so does the operator's end")
		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test")
		assertFalse(session.activeMeshOperatorPlacesNewVertices, "a plain latch places nothing")
		assertTrue(session.meshOperatorTakesProportional(MeshOperatorKind.Grab))
	}

	/** Every mesh operator takes proportional weights but Vertex Slide and a suppressed latch. */
	@Test
	fun meshOperatorsTakeProportionalWeightsButASlideOrASuppressedLatch() {
		val session = meshedSession()
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)))

		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test")
		assertTrue(session.meshOperatorTakesProportional(MeshOperatorKind.Grab), "a plain Grab takes weights")
		assertTrue(session.meshOperatorTakesProportional(MeshOperatorKind.Rotate), "and so does every other transform")
		assertTrue(!session.meshOperatorTakesProportional(MeshOperatorKind.VertexSlide), "a slide never does")

		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test", suppressProportional = true)
		assertTrue(!session.meshOperatorTakesProportional(MeshOperatorKind.Grab), "a suppressed latch takes none")
	}

	/** Undo, redo, and a history jump wait while a viewport select drag is held (Blender parity). */
	@Test
	fun historyWaitsForASelectDrag() {
		val session = meshedSession()
		val target = SelectionTarget.Drawable(DrawableId("d"))
		session.setSelection(Selection(setOf(target), target))
		val selected = session.historyView.value

		session.setViewportGestureActive(true)
		session.undo()
		assertEquals(selected, session.historyView.value, "undo waits")
		session.setViewportGestureActive(false)
		session.undo()
		val undone = session.historyView.value
		assertTrue(undone.cursor < selected.cursor, "and runs once the drag is released")

		session.setViewportGestureActive(true)
		session.redo()
		session.jumpTo(selected.cursor)
		assertEquals(undone, session.historyView.value, "redo and a jump wait too")
		session.setViewportGestureActive(false)
		session.redo()
		assertEquals(selected.cursor, session.historyView.value.cursor)
	}

	/** Operator latches record the initiating area; re-latching moves ownership atomically. */
	@Test
	fun operatorLatchesCarryTheInitiatingArea() {
		val session = meshedSession()
		val target = SelectionTarget.Drawable(DrawableId("d"))
		session.setSelection(Selection(setOf(target), target))

		session.beginObjectOperator(MeshOperatorKind.Grab, "area-a")
		assertEquals(ActiveOperator(MeshOperatorKind.Grab, "area-a"), session.activeObjectOperator.value)
		session.beginObjectOperator(MeshOperatorKind.Scale, "area-b")
		assertEquals(ActiveOperator(MeshOperatorKind.Scale, "area-b"), session.activeObjectOperator.value, "re-latching replaces both the kind and the owner")
		session.clearObjectOperator()

		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)))
		session.beginMeshOperator(MeshOperatorKind.Grab, "area-a")
		assertEquals(ActiveOperator(MeshOperatorKind.Grab, "area-a"), session.activeMeshOperator.value)
	}

	/** The armed select tools carry their arming area; a resize keeps it, a re-arm moves it. */
	@Test
	fun selectToolsCarryTheArmingArea() {
		val session = meshedSession()
		session.beginBoxSelect("area-a")
		assertEquals(ActiveSelectTool.BoxArmed("area-a"), session.activeSelectTool.value)

		session.beginCircleSelect("area-a")
		val armed = session.activeSelectTool.value as ActiveSelectTool.Circle
		assertEquals("area-a", armed.areaId)

		session.setCircleRadius(armed.radiusPx + 10f)
		val resized = session.activeSelectTool.value as ActiveSelectTool.Circle
		assertEquals("area-a", resized.areaId, "a resize keeps the brush in its arming area")

		// Re-arming from another viewport moves the tool there, restoring the remembered radius.
		session.beginCircleSelect("area-b")
		val rearmed = session.activeSelectTool.value as ActiveSelectTool.Circle
		assertEquals("area-b", rearmed.areaId)
		assertEquals(resized.radiusPx, rearmed.radiusPx, "the remembered radius survives the re-arm")
	}

	/** Mutual exclusion crosses areas: a latch in one viewport drops a tool armed in another. */
	@Test
	fun latchingDropsToolsArmedInOtherAreas() {
		val session = meshedSession()
		val target = SelectionTarget.Drawable(DrawableId("d"))
		session.setSelection(Selection(setOf(target), target))

		session.beginCircleSelect("area-a")
		session.beginObjectOperator(MeshOperatorKind.Grab, "area-b")
		assertNull(session.activeSelectTool.value, "latching an operator drops the other area's armed tool")
		assertEquals("area-b", session.activeObjectOperator.value?.areaId)

		// A restore (undo) clears the area-carrying latch entirely, whoever owned it.
		session.undo()
		assertNull(session.activeObjectOperator.value, "restore clears the latched operator")
	}

	/**
	 * Zoom Region is mode-agnostic and area-keyed: arming it drops a latched tool, a latched operator drops
	 * it, a restore leaves it armed (the gesture belongs to the area, not to the step), and disarming clears it.
	 */
	@Test
	fun zoomRegionArmsPerAreaAndSurvivesARestore() {
		val session = meshedSession()
		val target = SelectionTarget.Drawable(DrawableId("d"))
		session.setSelection(Selection(setOf(target), target))

		session.beginCircleSelect("area-a")
		session.armZoomRegion("area-a")
		assertEquals("area-a", session.zoomRegionArmedArea.value, "arming the region takes the area")
		assertNull(session.activeSelectTool.value, "arming the region drops the armed tool")

		session.beginObjectOperator(MeshOperatorKind.Grab, "area-b")
		assertNull(session.zoomRegionArmedArea.value, "latching an operator disarms the region")
		session.clearObjectOperator()

		// The undo reverts the selection step; the armed region is not part of the snapshot and stays.
		session.armZoomRegion("area-a")
		session.undo()
		assertEquals("area-a", session.zoomRegionArmedArea.value, "a restore leaves the region armed")

		session.disarmZoomRegion()
		assertNull(session.zoomRegionArmedArea.value, "disarming clears it")
	}

	/**
	 * releaseArea drops only what the dying area holds - its operator, its armed tool, its zoom region - and
	 * reports an operator release so the 2D viewport's guard knows to resync the renderer.
	 */
	@Test
	fun releaseAreaDropsOnlyThatAreasLatches() {
		val session = meshedSession()
		val target = SelectionTarget.Drawable(DrawableId("d"))
		session.setSelection(Selection(setOf(target), target))

		session.beginObjectOperator(MeshOperatorKind.Grab, "area-a")
		assertFalse(session.releaseArea("area-b"), "another area's release reports nothing")
		assertEquals("area-a", session.activeObjectOperator.value?.areaId, "and leaves the operator latched")
		assertTrue(session.releaseArea("area-a"), "the owning area's release reports the dropped operator")
		assertNull(session.activeObjectOperator.value)

		session.beginCircleSelect("area-a")
		session.releaseArea("area-b")
		assertNotNull(session.activeSelectTool.value, "another area's release leaves the armed tool")
		assertFalse(session.releaseArea("area-a"), "a released tool is not a released operator")
		assertNull(session.activeSelectTool.value)

		session.armZoomRegion("area-a")
		session.releaseArea("area-b")
		assertEquals("area-a", session.zoomRegionArmedArea.value, "another area's release leaves the region armed")
		session.releaseArea("area-a")
		assertNull(session.zoomRegionArmedArea.value)
	}

	/** snapToGrid rounds relative to the world origin, so a snap lands on the origin-anchored grid lines. */
	@Test
	fun snapToGridRoundsRelativeToOrigin() {
		// Origin 0: plain rounding to the nearest multiple of the step.
		assertEquals(100f, snapToGrid(120f, origin = 0f, step = 100f), "120 -> nearest 100")
		assertEquals(200f, snapToGrid(160f, origin = 0f, step = 100f), "160 -> nearest 200")
		// Offset origin (the canvas-center case): the lattice shifts with it, so 120 snaps to origin + 100.
		assertEquals(150f, snapToGrid(120f, origin = 50f, step = 100f), "grid at 50,150,... -> 120 snaps to 150")
		assertEquals(50f, snapToGrid(60f, origin = 50f, step = 100f), "60 snaps to the origin line at 50")
	}

	/** snapToWorldGrid anchors each axis on its own origin component, so both land on the drawn grid lines. */
	@Test
	fun snapToWorldGridAnchorsEachAxisOnTheOrigin() {
		// The origin a 1200 x 800 canvas derives: world (600, -400).
		val model = meshedSession().model.value.copy(worldOriginX = 600f, worldOriginZ = -400f)
		// x 630 is 30 right of the origin line, so it rounds back onto it; z -345 is 55 above, so up to -300.
		assertEquals(600f to -300f, model.snapToWorldGrid(630f, -345f, step = 100f))
		// A point already on the lattice stays put.
		assertEquals(700f to -500f, model.snapToWorldGrid(700f, -500f, step = 100f))
	}

	/** An unplaced cursor resolves to the world origin for every operation, without being placed. */
	@Test
	fun unplacedCursorResolvesToTheWorldOrigin() {
		val session = EditorSession(meshedSession().model.value.copy(worldOriginX = 600f, worldOriginZ = -600f))

		assertEquals(Cursor2d(600f, -600f), session.cursor2dOrWorldOrigin(), "an unplaced cursor rests on the world axes")
		assertNull(session.cursor2d.value, "resolving it does not place it, so it stays undrawn and unpersisted")

		session.setCursor2d(12f, 34f)
		assertEquals(Cursor2d(12f, 34f), session.cursor2dOrWorldOrigin(), "a placed cursor is its own point")
	}

	/** Clearing the cursor takes it off the canvas again: unplaced, resting on the world origin, and no undo step. */
	@Test
	fun clearingTheCursorUnplacesIt() {
		val session = EditorSession(meshedSession().model.value.copy(worldOriginX = 600f, worldOriginZ = -600f))
		val stepsBefore = session.historyView.value.steps.size
		session.setCursor2d(12f, 34f)
		session.clearCursor2d()
		assertNull(session.cursor2d.value, "the cursor is unplaced again")
		assertEquals(Cursor2d(600f, -600f), session.cursor2dOrWorldOrigin(), "and rests on the world axes")
		assertEquals(stepsBefore, session.historyView.value.steps.size, "placing and clearing it are not undo steps")
	}

	/** Clearing the UV cursor takes it off the surface again, and neither placing nor clearing it is an undo step. */
	@Test
	fun clearingTheUvCursorUnplacesIt() {
		val session = meshedSession()
		val stepsBefore = session.historyView.value.steps.size
		session.setUvCursor(0.25f, 0.75f)
		assertEquals(UvCursor(0.25f, 0.75f), session.uvCursor.value)
		session.clearUvCursor()
		assertNull(session.uvCursor.value, "the cursor is unplaced again")
		assertEquals(stepsBefore, session.historyView.value.steps.size, "placing and clearing it are not undo steps")
	}
}