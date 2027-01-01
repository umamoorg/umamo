package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.ArmedBrush
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.transform.beginBrush
import org.umamo.render.eval.DrawableSpaceResolver
import org.umamo.render.eval.WarpLattice
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.valuesFor
import org.umamo.ui.assertArrayNear
import org.umamo.ui.viewport.OverlayOpacity
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.gizmoAreaTag
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.scrollIn
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The Grab brush's strokes over a warp's lattice: at rest in Edit mode, where the art inside stays, and at a pose between
 * keys in Pose mode, where it follows and the shape waits to be keyed.
 *
 * The body warp's points are 0 at world (0, 0), 1 at (40, 0), 2 at (0, -40), and 3 at (40, -40).
 */
@OptIn(ExperimentalTestApi::class)
class LatticeBrushStrokeTest {
	private val body: ElementOwner = ElementOwner.Deformer(LATTICE_RIG_BODY)

	private val onPointOne = rigScreenOf(40f, 0f)

	/** Ten units left of [onPointOne]. */
	private val tenUnitsLeft = rigScreenOf(30f, 0f)

	/**
	 * A session over the body warp's lattice.
	 *
	 * @param EditorMode  mode  Edit, or Pose at a pose between the rig's keys.
	 * @param PuppetModel model The model.
	 * @return EditorSession The session.
	 */
	private fun latticeSession(mode: EditorMode, model: PuppetModel = latticeRigModelWithArtInBody()): EditorSession {
		val session = EditorSession(model)
		val target = SelectionTarget.Deformer(LATTICE_RIG_BODY)
		session.setSelection(Selection(setOf(target), target))

		if (mode == EditorMode.Pose) {
			session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), session.pose.value + (LATTICE_RIG_PARAMETER to 0.5f))
		}

		session.setMode(mode)
		assertEquals(mode, session.mode.value, "fixture: the mode")
		assertEquals(listOf(body), session.meshSelection.value.owners, "fixture: the lattice is what is edited")

		return session
	}

	/** The body lattice where the session edits it: at rest in Edit mode, and at the pose with what is pending in Pose mode. */
	private fun latticeOf(session: EditorSession): WarpLattice =
		assertNotNull(
			when (session.mode.value) {
				EditorMode.Pose -> warpLatticeAt(session.model.value, session.pose.value, LATTICE_RIG_BODY, session.pendingDeformerForms.value)
				else -> warpLatticeAt(session.model.value, emptyMap(), LATTICE_RIG_BODY)
			},
		)

	/** The art inside the warp, in world space at the session's pose with [forms] standing in. */
	private fun artAt(session: EditorSession, forms: DeformerFormOverrides): FloatArray =
		assertNotNull(DrawableSpaceResolver(session.model.value, session.pose.value, forms).worldPosed(LATTICE_RIG_ART))

	/** Asserts that a lattice's points are at [expected], interleaved world x, z. */
	private fun assertPoints(expected: List<Float>, session: EditorSession, message: String) {
		assertArrayNear(expected.toFloatArray(), latticeOf(session).world, 1e-3f, message)
	}

	/** In Edit mode a stroke reshapes the lattice at rest, and the art inside it does not move. */
	@Test
	fun aStrokeAtRestReshapesTheLatticeAndLeavesTheArt() =
		runComposeUiTest {
			val fixture = mountBrushing(latticeSession(EditorMode.Edit))
			val session = fixture.session
			val artBefore = artAt(session, DeformerFormOverrides.Empty)
			val stepsBefore = session.historyView.value.steps.size
			val pushesBefore = fixture.service.pushedModels.size

			pressIn(LEFT_AREA, onPointOne)
			moveIn(LEFT_AREA, listOf(tenUnitsLeft))
			assertEquals(pushesBefore, fixture.service.pushedModels.size, "the art holds still while the stroke is held")
			assertTrue(fixture.service.pushedPosePreviews.all { forms -> forms.isEmpty })
			assertEquals(30f, assertNotNull(fixture.livePreview.latticeWorldByDeformer?.get(LATTICE_RIG_BODY), "the cage follows")[2], 1e-3f)
			releaseIn(LEFT_AREA)

			assertNull(fixture.livePreview.latticeWorldByDeformer)
			assertPoints(listOf(0f, 0f, 30f, 0f, 0f, -40f, 40f, -40f), session, "the point under the ring moved alone")
			assertArrayNear(artBefore, artAt(session, DeformerFormOverrides.Empty), 1e-3f, "the art stays")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
			assertEquals("change.lattice.grabBrush", session.historyView.value.steps.last().labelKey)

			session.undo()
			assertPoints(listOf(0f, 0f, 40f, 0f, 0f, -40f, 40f, -40f), session, "undo puts the lattice back")
			assertArrayNear(artBefore, artAt(session, DeformerFormOverrides.Empty), 1e-3f, "and leaves the art")
		}

	/** In Pose mode the art follows a stroke, and the shape it lands stays pending until it is keyed. */
	@Test
	fun aPosedStrokeMovesTheArtAndStaysPending() =
		runComposeUiTest {
			val fixture = mountBrushing(latticeSession(EditorMode.Pose))
			val session = fixture.session
			val modelBefore = session.model.value
			val artBefore = artAt(session, DeformerFormOverrides.Empty)
			val stepsBefore = session.historyView.value.steps.size

			pressIn(LEFT_AREA, onPointOne)
			moveIn(LEFT_AREA, listOf(tenUnitsLeft))
			val shown = fixture.service.pushedPosePreviews.last()
			// The art's first corner is a quarter in from the left and the top, so it takes 0.25 * 0.75 of the move.
			assertEquals(artBefore[0] - 1.875f, artAt(session, shown)[0], 1e-3f, "the art follows")
			assertTrue(session.pendingDeformerForms.value.isEmpty, "with nothing landed yet")
			assertNotNull(fixture.livePreview.latticeFormsByDeformer?.get(LATTICE_RIG_BODY), "and so does the cage")
			releaseIn(LEFT_AREA)

			val pending = session.pendingDeformerForms.value
			assertPoints(listOf(0f, 0f, 30f, 0f, 0f, -40f, 40f, -40f), session, "the point under the ring moved alone")
			assertContentEquals(artAt(session, shown), artAt(session, pending), "the art is where the stroke showed it")
			assertSame(modelBefore, session.model.value, "the document holds nothing of it")
			assertSame(pending.lattices, fixture.service.pushedLatticeOverrides.last(), "the renderer took the pending shape")
			assertTrue(fixture.service.pushedPosePreviews.last().isEmpty, "and the preview is gone")
			assertNull(fixture.livePreview.latticeFormsByDeformer)
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
			assertEquals("change.pose.grabBrush", session.historyView.value.steps.last().labelKey)

			session.undo()
			assertTrue(session.pendingDeformerForms.value.isEmpty, "undo takes the shape back")
		}

	/** Canceling a stroke leaves the lattice and pending overrides unchanged from the prior stroke. */
	@Test
	fun aDroppedStrokeKeepsTheOneBefore() {
		val endings =
			listOf<Pair<String, ComposeUiTest.(EditorSession) -> Unit>>(
				"a right-click" to {
					pressIn(LEFT_AREA, rigScreenOf(10f, -40f), MouseButton.Secondary)
					releaseIn(LEFT_AREA, MouseButton.Secondary)
				},
				"Escape" to { session -> session.requestMeshGestureCancel() },
			)

		for (mode in listOf(EditorMode.Edit, EditorMode.Pose)) {
			for ((ending, end) in endings) {
				runComposeUiTest {
					val name = "$mode, $ending"
					val fixture = mountBrushing(latticeSession(mode))
					val session = fixture.session
					dragIn(LEFT_AREA, onPointOne, listOf(tenUnitsLeft))
					val modelBefore = session.model.value
					val pendingBefore = session.pendingDeformerForms.value
					val stepsBefore = session.historyView.value.steps.size

					pressIn(LEFT_AREA, rigScreenOf(0f, -40f))
					moveIn(LEFT_AREA, listOf(rigScreenOf(10f, -40f)))
					assertTrue(session.brushStrokeRunning.value, "$name: fixture: the stroke is held")
					end(session)
					waitForIdle()
					releaseIn(LEFT_AREA)

					assertSame(modelBefore, session.model.value, name)
					assertEquals(pendingBefore, session.pendingDeformerForms.value, name)
					assertEquals(stepsBefore, session.historyView.value.steps.size, name)
					assertPoints(listOf(0f, 0f, 30f, 0f, 0f, -40f, 40f, -40f), session, name)
					assertTrue(fixture.service.pushedPosePreviews.lastOrNull()?.isEmpty ?: true, "$name: the art is back")
					assertNull(fixture.livePreview.latticeWorldByDeformer, name)
					assertNull(fixture.livePreview.latticeFormsByDeformer, name)
					assertFalse(session.brushStrokeRunning.value, name)
					assertEquals(ArmedBrush(BrushKind.Grab, LEFT_AREA), session.armedBrush.value, name)
				}
			}
		}
	}

	/** A stroke begun before the overlay has recomposed after the last one keeps what that one did. */
	@Test
	fun twoStrokesWithNoFrameBetweenThemBothCount() {
		for (mode in listOf(EditorMode.Edit, EditorMode.Pose)) {
			runComposeUiTest {
				val session = mountBrushing(latticeSession(mode)).session
				mainClock.autoAdvance = false
				onNodeWithTag(gizmoAreaTag(LEFT_AREA)).performMouseInput {
					for ((from, to) in listOf(onPointOne to tenUnitsLeft, rigScreenOf(0f, -40f) to rigScreenOf(10f, -40f))) {
						// A move takes a frame's time unless told otherwise, and the overlay would recompose in it.
						moveTo(from, delayMillis = 0)
						press()
						moveTo(to, delayMillis = 0)
						release()
					}
				}

				assertPoints(listOf(0f, 0f, 30f, 0f, 10f, -40f, 40f, -40f), session, "$mode")
			}
		}
	}

	/** On a folded lattice, a stroke moves back-facing points only when they are not dimmed, and always preserves vertex depths. */
	@Test
	fun aStrokeLeavesADimmedBackAlone() {
		val aboveTheFold = rigScreenOf(0f, 0f)

		for (mode in listOf(EditorMode.Edit, EditorMode.Pose)) {
			runComposeUiTest {
				val overlays = ViewportOverlayState(OverlaySurface.Viewport2D)
				val session = mountBrushing(latticeSession(mode, foldedModel()), overlays = overlays).session
				val before = latticeOf(session)

				/** The points a stroke from the fold's upper left corner moves, which an undo then takes back. */
				fun movedPoints(message: String): Set<Int> {
					dragIn(LEFT_AREA, aboveTheFold, listOf(aboveTheFold + Offset(0f, 40f)))
					val after = latticeOf(session)
					assertContentEquals(before.gridDepth.valuesFor(6), after.gridDepth.valuesFor(6), "$mode, $message: the depth stays")
					val moved = (0 until 6).filterTo(HashSet()) { pointIndex -> after.world[pointIndex * 2 + 1] != before.world[pointIndex * 2 + 1] }

					if (moved.isNotEmpty()) {
						session.undo()
						waitForIdle()
					}

					assertContentEquals(before.world, latticeOf(session).world, "$mode, $message: fixture: the undo")

					return moved
				}

				assertEquals(setOf(0), movedPoints("dimmed"), "$mode, dimmed")
				overlays[OverlayOpacity.BackFacing] = 0f
				assertEquals(setOf(0), movedPoints("hidden"), "$mode, hidden")
				overlays[OverlayToggle.DimBackFacing] = false
				assertEquals(setOf(0, 2), movedPoints("not dimmed"), "$mode, not dimmed")
			}
		}
	}

	/** Selected Only and back-facing dimming compose: selected back-facing points and unselected front-facing points both stay put. */
	@Test
	fun selectedOnlyDoesNotReachADimmedBack() =
		runComposeUiTest {
			val overlays = ViewportOverlayState(OverlaySurface.Viewport2D)
			val session = latticeSession(EditorMode.Edit, foldedModel())
			session.selectLatticePoints(body, setOf(2), active = 2)
			mountBrushing(session, EVEN_BRUSH.copy(selectedOnly = true), overlays)
			val before = session.model.value
			val from = rigScreenOf(0f, 0f)

			dragIn(LEFT_AREA, from, listOf(from + Offset(0f, 40f)))
			assertSame(before, session.model.value, "the one selected point faces away")

			overlays[OverlayToggle.DimBackFacing] = false
			dragIn(LEFT_AREA, from, listOf(from + Offset(0f, 40f)))
			assertPoints(listOf(0f, 0f, 40f, 0f, 4f, -10f, 0f, -40f, 40f, -40f, 4f, -40f), session, "not dimmed, it moves alone")
		}

	/** A pose that does not draw the lattice puts the brush down with a notice, so the wheel zooms again, and no brush can be armed there. */
	@Test
	fun aPoseThatDoesNotDrawTheLatticePutsTheBrushDown() =
		runComposeUiTest {
			val fixture = mountBrushing(latticeSession(EditorMode.Pose, modelWithBodyKeyedToHalf()))
			val session = fixture.session
			moveIn(LEFT_AREA, listOf(onPointOne))
			scrollIn(LEFT_AREA, 1f)
			assertTrue(fixture.service.zoomRequests.isEmpty(), "fixture: the brush takes the wheel")

			session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), session.pose.value + (LATTICE_RIG_PARAMETER to 1f))
			waitForIdle()
			assertEquals(listOf(body), session.meshSelection.value.owners, "fixture: the lattice is still what is posed")
			assertNull(warpLatticeAt(session.model.value, session.pose.value, LATTICE_RIG_BODY), "fixture: the pose does not draw it")

			assertNull(session.armedBrush.value)
			val notice = assertNotNull(session.notice.value)
			assertEquals("notice.edit.noEditableGeometry", notice.messageKey)
			scrollIn(LEFT_AREA, 1f)
			assertEquals(listOf(LEFT_AREA), fixture.service.zoomRequests)

			session.beginBrush(BrushKind.Push, LEFT_AREA)
			waitForIdle()
			assertNull(session.armedBrush.value, "armed over nothing")
			assertEquals(notice.serial + 1, session.notice.value?.serial, "one notice, not one per area")
		}

	private companion object {
		/** The rig with the body warp keyed from -1 to 0.5 alone, so a parameter past 0.5 does not draw it. */
		fun modelWithBodyKeyedToHalf(): PuppetModel {
			val rig = latticeRigModel()

			return rig.copy(
				deformers =
					rig.deformers.map { deformer ->
						val warp = (deformer as? Deformer.Warp)?.takeIf { warp -> warp.id == LATTICE_RIG_BODY } ?: return@map deformer
						val grid = assertNotNull(warp.geometryGrid)
						warp.copy(geometryGrid = KeyformGrid(listOf(KeyformAxis(LATTICE_RIG_PARAMETER, floatArrayOf(-1f, 0.5f))), grid.cells))
					},
			)
		}

		/**
		 * The rig with the body warp two cells wide and nothing inside it, its right cell folded back over its left one: points
		 * 0, 1, and 2 along the top are at x 0, 40, and 4, so 2 faces away and lies beside 0.  Its depth differs per key.
		 */
		fun foldedModel(): PuppetModel {
			val rig = latticeRigModel()
			val points = floatArrayOf(0f, 0f, 40f, 0f, 4f, 0f, 0f, 40f, 40f, 40f, 4f, 40f)
			val depths = listOf(floatArrayOf(0f, 5f, 20f, 1f, 6f, 21f), floatArrayOf(4f, 9f, 30f, 5f, 10f, 31f))

			return rig.copy(
				deformers =
					rig.deformers.filter { deformer -> deformer.id != LATTICE_RIG_HEAD }.map { deformer ->
						val warp = (deformer as? Deformer.Warp)?.takeIf { warp -> warp.id == LATTICE_RIG_BODY } ?: return@map deformer
						val grid = assertNotNull(warp.geometryGrid)
						val cells = grid.cells.mapIndexed { keyIndex, cell -> KeyformCell(cell.coordinate, WarpLatticeForm(points.copyOf(), LatticeDepth.PerPoint(depths[keyIndex]))) }
						warp.copy(columns = 2, geometryGrid = KeyformGrid(grid.axes, cells))
					},
			)
		}
	}
}