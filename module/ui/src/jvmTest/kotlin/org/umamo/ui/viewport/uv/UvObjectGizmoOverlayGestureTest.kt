package org.umamo.ui.viewport.uv

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.edit.transform.beginUvOperator
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.RIGHT_AREA
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.scrollIn
import org.umamo.ui.viewport.gizmo.withKeyHeld
import org.umamo.ui.viewport.viewport2d.selectedDrawableIds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests the UV editor's Object-mode gizmo overlay with pointer and session requests, covering placement
 * gestures, per-area isolation, notices, cancellation on teardown, idle selection, the Box and Circle select
 * tools, and cursor placement.
 */
@OptIn(ExperimentalTestApi::class)
class UvObjectGizmoOverlayGestureTest {
	/** Inside the triangle beside the quad. */
	private val insideOther = Offset(340f, 170f)

	/** Empty canvas, clear of both islands. */
	private val emptyCanvas = Offset(60f, 60f)

	/** A box around the quad, started on empty canvas. */
	private val boxFrom = Offset(130f, 90f)
	private val boxTo = Offset(250f, 200f)

	/** Points near the quad's top-left corner and the triangle's bottom-left corner, both within the circle's radius. */
	private val nearQuad = Offset(150f, 100f)
	private val nearOther = Offset(330f, 200f)

	/**
	 * Mounts the overlays over the placed model in Object mode, showing its page with its art retained.
	 *
	 * @param List<DrawableId> selected The drawables to select, the first active.
	 * @return UvGizmoOverlayFixture The fixture.
	 */
	private fun ComposeUiTest.mountPlaced(selected: List<DrawableId> = listOf(UV_RIG_QUAD)): UvGizmoOverlayFixture =
		mountUvGizmoOverlays(uvObjectSession(selected, uvRigPlacedModel()), uvRigPlacementSurface())

	/**
	 * Latches a Grab in the left area with the pointer at [UV_RIG_GESTURE_START] and waits for its capture to land.
	 *
	 * @param UvGizmoOverlayFixture fixture The mounted fixture.
	 */
	private fun ComposeUiTest.latchPlacementGrab(fixture: UvGizmoOverlayFixture) {
		moveIn(LEFT_AREA, listOf(UV_RIG_GESTURE_START))
		fixture.session.beginUvOperator(MeshOperatorKind.Grab, LEFT_AREA)
		waitForIdle()
		assertEquals(MeshOperatorKind.Grab, fixture.session.activeUvOperator.value?.kind, "the session latched the placement")
		awaitPlacementCapture(fixture, LEFT_AREA, UV_RIG_GESTURE_START)
	}

	/**
	 * The drawables an Object selection holds.
	 *
	 * @param EditorSession session The session.
	 * @return Set<DrawableId> The selected drawables.
	 */
	private fun selectedDrawables(session: EditorSession): Set<DrawableId> =
		session.selection.value.targets.mapNotNullTo(HashSet()) { target -> (target as? SelectionTarget.Drawable)?.id }

	/** A Grab moved and clicked moves the quad's tile ten page pixels as one step, clearing its readout after. */
	@Test
	fun aGrabCommitsOneStepAndMovesTheTile() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			val stepsBefore = session.historyView.value.steps.size
			latchPlacementGrab(fixture)

			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))
			assertEquals(10, assertNotNull(fixture.placementDragStatusByArea.getValue(LEFT_AREA).value).deltaX, "the host's readout follows the drag")
			assertEquals(uvRigTilePlacement(100f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE), "a drag commits nothing")
			clickIn(LEFT_AREA, UV_RIG_TEN_TEXELS_RIGHT)

			assertNull(session.activeUvOperator.value, "the confirm cleared the operator")
			assertEquals(uvRigTilePlacement(110f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE))
			assertEquals(uvRigTilePlacement(140f), uvRigPlacementOf(session, UV_RIG_OTHER_TILE), "the bystander stays")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
			assertEquals(LEFT_AREA, assertNotNull(session.adjustableOperation.value).areaId, "the strip shows in the gesture's area")
			assertNull(fixture.placementDragStatusByArea.getValue(LEFT_AREA).value, "the readout cleared")
		}

	/**
	 * A Grab captured while the pointer is outside the area (such as from a toolbar button) anchors at the pointer's
	 * re-entry position.
	 */
	@Test
	fun aGrabBegunOffTheAreaStartsWhereThePointerArrives() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			moveIn(LEFT_AREA, listOf(Offset(60f, 40f)))
			moveIn(RIGHT_AREA, listOf(UV_RIG_GESTURE_START))

			session.beginUvOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			awaitPlacementCapture(fixture, LEFT_AREA, UV_RIG_GESTURE_START)
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))
			clickIn(LEFT_AREA, UV_RIG_TEN_TEXELS_RIGHT)

			assertEquals(uvRigTilePlacement(110f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE), "the tile moved ten page pixels")
		}

	/** Enter confirms through the session's request, the same commit as a click. */
	@Test
	fun enterConfirmsThePlacement() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			latchPlacementGrab(fixture)
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))

			session.requestMeshConfirm()
			waitForIdle()

			assertNull(session.activeUvOperator.value)
			assertEquals(uvRigTilePlacement(110f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE))
			assertNull(fixture.placementDragStatusByArea.getValue(LEFT_AREA).value)
		}

	/** An axis lock pressed after the pointer moved re-drives at once, so an Enter with no move after it lands the locked placement. */
	@Test
	fun aLockPressedMidPlacementLandsWithoutAMove() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			latchPlacementGrab(fixture)
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))

			session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
			waitForIdle()
			session.requestMeshConfirm()
			waitForIdle()

			assertNull(session.activeUvOperator.value)
			assertEquals(uvRigTilePlacement(100f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE), "the Z lock took the move across back out")
		}

	/** A right-click cancels: nothing commits and the readout clears. */
	@Test
	fun aRightClickCancelsThePlacement() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			val stepsBefore = session.historyView.value.steps.size
			latchPlacementGrab(fixture)
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))

			clickIn(LEFT_AREA, UV_RIG_TEN_TEXELS_RIGHT, MouseButton.Secondary)

			assertNull(session.activeUvOperator.value)
			assertEquals(uvRigTilePlacement(100f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE), "nothing committed")
			assertEquals(stepsBefore, session.historyView.value.steps.size)
			assertNull(fixture.placementDragStatusByArea.getValue(LEFT_AREA).value)
		}

	/**
	 * A placement drag pushes no model preview and leaves the renderer nothing to resync: what it shows goes
	 * through the area's own scene, which changes on every drive and clears as the gesture ends.
	 */
	@Test
	fun noModelPreviewIsPushed() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val scene = fixture.placementSceneByArea.getValue(LEFT_AREA)
			latchPlacementGrab(fixture)
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))
			val first = assertNotNull(scene.drag, "a drive writes the area's scene")
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT + Offset(8f, 0f)))
			assertNotSame(first, scene.drag, "and every drive anew")
			assertNull(fixture.placementSceneByArea.getValue(RIGHT_AREA).drag, "the other area's scene is untouched")
			clickIn(LEFT_AREA, UV_RIG_TEN_TEXELS_RIGHT)

			assertEquals(uvRigTilePlacement(110f), uvRigPlacementOf(fixture.session, UV_RIG_QUAD_TILE), "the placement did land")
			assertNull(scene.drag, "the end takes the drag down")
			assertTrue(fixture.renderSync.previewed.isEmpty(), "no model preview")
			assertEquals(0, fixture.renderSync.resyncs, "no resync")
		}

	/** Over a source layer there is no page to place on: the latch drops with its notice. */
	@Test
	fun overASourceLayerThePlacementDropsWithTheNotice() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			fixture.show(LEFT_AREA, UV_RIG_LAYER_SURFACE)
			waitForIdle()

			session.beginUvOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()

			assertNull(session.activeUvOperator.value)
			assertEquals("notice.uv.placement.pageViewOnly", assertNotNull(session.notice.value).messageKey)
		}

	/** A selection with nothing on the shown page drops the latch with its notice once the capture is built. */
	@Test
	fun aSelectionOffThePageDropsWithTheNotice() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			fixture.show(LEFT_AREA, UvRigSurface(shown = listOf(UV_RIG_OTHER)))
			waitForIdle()

			session.beginUvOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitUntil(timeoutMillis = 5000) { session.activeUvOperator.value == null }

			assertEquals("notice.uv.placement.notOnPage", assertNotNull(session.notice.value).messageKey)
		}

	/** A placement latched in the left area leaves the right one inert. */
	@Test
	fun theOtherAreaStaysInert() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			latchPlacementGrab(fixture)

			moveIn(RIGHT_AREA, listOf(UV_RIG_GESTURE_START, UV_RIG_TEN_TEXELS_RIGHT))
			clickIn(RIGHT_AREA, UV_RIG_TEN_TEXELS_RIGHT)

			assertEquals(LEFT_AREA, session.activeUvOperator.value?.areaId, "the right area did not confirm the left area's gesture")
			assertNull(fixture.placementDragStatusByArea.getValue(RIGHT_AREA).value)
			assertEquals(uvRigTilePlacement(100f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE))
		}

	/** A select tool armed in the right area leaves the left one inert: neither a click nor a drag picks anything. */
	@Test
	fun aToolArmedInTheOtherAreaMakesObjectInert() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session

			for (arm in listOf(session::beginBoxSelect, session::beginCircleSelect)) {
				arm(RIGHT_AREA)
				waitForIdle()

				clickIn(LEFT_AREA, UV_RIG_GESTURE_START)
				dragIn(LEFT_AREA, boxFrom, listOf(boxTo))

				assertEquals(emptySet(), selectedDrawables(session))
				assertEquals(RIGHT_AREA, session.activeSelectTool.value?.areaId, "the tool stays with its area")
			}
		}

	/** The armed Box tool selects islands once on both atlas pages and source layers, then disarms. */
	@Test
	fun theArmedBoxSelectsThenDisarms() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session

			for (surface in listOf(UvRigSurface(), UV_RIG_LAYER_SURFACE)) {
				fixture.show(LEFT_AREA, surface)
				session.setSelection(Selection())
				session.beginBoxSelect(LEFT_AREA)
				waitForIdle()

				dragIn(LEFT_AREA, boxFrom, listOf(boxTo))

				assertEquals(setOf(UV_RIG_QUAD), selectedDrawables(session), "$surface")
				assertNull(session.activeSelectTool.value, "one-shot over $surface")
			}
		}

	/** Clicking with the Box tool armed disarms it without selecting the island under the pointer. */
	@Test
	fun anArmedClickDisarmsWithoutPicking() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session
			session.beginBoxSelect(LEFT_AREA)
			waitForIdle()

			clickIn(LEFT_AREA, UV_RIG_GESTURE_START)

			assertNull(session.activeSelectTool.value)
			assertEquals(emptySet(), selectedDrawables(session))
		}

	/** A circle stroke shows the islands it paints through the session and commits them once on release. */
	@Test
	fun aCircleStrokePreviewsThenCommits() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session
			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()
			val stepsBefore = session.historyView.value.steps.size

			pressIn(LEFT_AREA, nearQuad)
			assertEquals(setOf(UV_RIG_QUAD), session.previewSelection.value?.selectedDrawableIds(), "every editor sees what is painted")
			assertEquals(emptySet(), selectedDrawables(session), "and nothing is committed yet")
			moveIn(LEFT_AREA, listOf(nearOther))
			assertEquals(setOf(UV_RIG_QUAD, UV_RIG_OTHER), session.previewSelection.value?.selectedDrawableIds())
			releaseIn(LEFT_AREA)

			assertEquals(setOf(UV_RIG_QUAD, UV_RIG_OTHER), selectedDrawables(session))
			assertEquals(SelectionTarget.Drawable(UV_RIG_OTHER), session.selection.value.active, "the last island reached is active")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one step")
			assertNull(session.previewSelection.value)
			assertIs<ActiveSelectTool.Circle>(session.activeSelectTool.value, "the tool stays armed")
		}

	/** A circle stroke works over a source layer too, which has no placement of its own. */
	@Test
	fun aCircleStrokePaintsOverASourceLayer() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session
			fixture.show(LEFT_AREA, UV_RIG_LAYER_SURFACE)
			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()

			clickIn(LEFT_AREA, nearQuad)

			assertEquals(setOf(UV_RIG_QUAD), selectedDrawables(session))
		}

	/** Shift and the middle button erase. */
	@Test
	fun aCircleStrokeErases() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = listOf(UV_RIG_QUAD, UV_RIG_OTHER))
			val session = fixture.session
			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()

			withKeyHeld(LEFT_AREA, Key.ShiftLeft) { clickIn(LEFT_AREA, nearOther) }
			assertEquals(setOf(UV_RIG_QUAD), selectedDrawables(session), "Shift erases")

			clickIn(LEFT_AREA, nearQuad, MouseButton.Tertiary)
			assertEquals(emptySet(), selectedDrawables(session), "so does the middle button")
		}

	/** Right-clicking exits the Circle tool while keeping the current stroke's selection; scrolling resizes the circle. */
	@Test
	fun theCircleToolKeepsItsPaintAndResizes() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session
			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()

			val sizeBefore = fixture.brushSettings.circleSelectSize
			moveIn(LEFT_AREA, listOf(emptyCanvas))
			scrollIn(LEFT_AREA, -1f)
			assertEquals(sizeBefore + ViewportSettings.BRUSH_SIZE_STEP, fixture.brushSettings.circleSelectSize, "wheel-up grows the circle")

			pressIn(LEFT_AREA, nearQuad)
			pressIn(LEFT_AREA, nearQuad, MouseButton.Secondary)
			releaseIn(LEFT_AREA, MouseButton.Secondary)
			releaseIn(LEFT_AREA)

			assertNull(session.activeSelectTool.value, "the right-click left the tool")
			assertEquals(setOf(UV_RIG_QUAD), selectedDrawables(session), "keeping the paint")
			assertNull(session.previewSelection.value)
		}

	/** Escape cancels an in-progress box select and keeps the current circle stroke's selection. */
	@Test
	fun escapeResolvesTheSelectGesture() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session

			session.beginBoxSelect(LEFT_AREA)
			waitForIdle()
			pressIn(LEFT_AREA, boxFrom)
			moveIn(LEFT_AREA, listOf(boxTo))
			session.requestMeshGestureCancel()
			waitForIdle()
			assertEquals(false, session.viewportGestureActive.value)
			releaseIn(LEFT_AREA)
			assertEquals(emptySet(), selectedDrawables(session), "the abandoned box applied nothing")

			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()
			pressIn(LEFT_AREA, nearQuad)
			session.requestMeshGestureCancel()
			waitForIdle()
			assertEquals(setOf(UV_RIG_QUAD), selectedDrawables(session), "the stroke kept its paint")
			assertNull(session.previewSelection.value)
			releaseIn(LEFT_AREA)
		}

	/** Leaving Object mode or unmounting the area mid-stroke discards the stroke and clears its preview. */
	@Test
	fun losingTheOverlayMidStrokeDropsTheStroke() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session

			for (leave in listOf({ session.setMode(EditorMode.Edit) }, { fixture.mountedAreas.value = setOf(RIGHT_AREA) })) {
				session.setMode(EditorMode.Object)
				session.beginCircleSelect(LEFT_AREA)
				waitForIdle()
				pressIn(LEFT_AREA, nearOther)
				assertEquals(setOf(UV_RIG_QUAD, UV_RIG_OTHER), session.previewSelection.value?.selectedDrawableIds())

				leave()
				waitForIdle()

				assertNull(session.previewSelection.value, "the preview is down")
				assertEquals(setOf(UV_RIG_QUAD), selectedDrawables(session), "and the stroke was not committed")
				releaseIn(LEFT_AREA)
			}
		}

	/** An idle click picks the island under it; a click on empty canvas clears. */
	@Test
	fun aClickPicksTheIslandAndAnEmptyClickClears() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session

			clickIn(LEFT_AREA, UV_RIG_GESTURE_START)
			assertEquals(setOf(UV_RIG_QUAD), selectedDrawables(session))
			assertEquals(SelectionTarget.Drawable(UV_RIG_QUAD), session.selection.value.active)

			clickIn(LEFT_AREA, emptyCanvas)
			assertEquals(emptySet(), selectedDrawables(session))
		}

	/** Shift+click adds an island to the selection and makes it active. */
	@Test
	fun aShiftClickAddsTheIsland() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session

			withKeyHeld(LEFT_AREA, Key.ShiftLeft) { clickIn(LEFT_AREA, insideOther) }

			assertEquals(setOf(UV_RIG_QUAD, UV_RIG_OTHER), selectedDrawables(session))
			assertEquals(SelectionTarget.Drawable(UV_RIG_OTHER), session.selection.value.active)
		}

	/** An idle drag boxes every island with a vertex inside the box. */
	@Test
	fun aDragBoxesTheEnclosedIslands() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session

			dragIn(LEFT_AREA, boxFrom, listOf(Offset(180f, 150f), boxTo))

			assertEquals(setOf(UV_RIG_QUAD), selectedDrawables(session))
		}

	/** Shift+RightClick places the UV cursor through the shown surface's frame, in stored coordinates. */
	@Test
	fun aShiftRightClickPlacesTheCursor() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session

			withKeyHeld(LEFT_AREA, Key.ShiftLeft) { clickIn(LEFT_AREA, UV_RIG_GESTURE_START, MouseButton.Secondary) }

			val cursor = assertNotNull(session.uvCursor.value)
			assertEquals(110f / 256, cursor.u, 1e-6f)
			assertEquals(1f - 110f / 256, cursor.v, 1e-6f)
		}

	/** Leaving Object mode mid-placement ends it with the overlay gone: nothing commits and the readout clears. */
	@Test
	fun leavingObjectModeMidPlacementClearsTheReadout() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			latchPlacementGrab(fixture)
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))

			session.setMode(EditorMode.Edit)
			waitForIdle()

			assertNull(session.activeUvOperator.value)
			assertNull(fixture.placementDragStatusByArea.getValue(LEFT_AREA).value)
			assertEquals(uvRigTilePlacement(100f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE))
		}

	/**
	 * The UV editor is view-only in Pose mode: entering Pose mid-placement ends the gesture with the overlay gone,
	 * exactly as leaving for Edit does, and a UV operator asked for in Pose mode never latches.
	 */
	@Test
	fun poseModeLeavesTheUvEditorViewOnly() =
		runComposeUiTest {
			val warp = Deformer.Warp(DeformerId("w"), "w", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null)
			val fixture = mountUvGizmoOverlays(uvObjectSession(listOf(UV_RIG_QUAD), uvRigPlacedModel().copy(deformers = listOf(warp))), uvRigPlacementSurface())
			val session = fixture.session
			latchPlacementGrab(fixture)
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))

			session.setMode(EditorMode.Pose)
			waitForIdle()

			assertEquals(EditorMode.Pose, session.mode.value)
			assertNull(session.activeUvOperator.value)
			assertNull(fixture.placementDragStatusByArea.getValue(LEFT_AREA).value)
			assertEquals(uvRigTilePlacement(100f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE))

			session.beginUvOperator(MeshOperatorKind.Grab, LEFT_AREA)
			assertNull(session.activeUvOperator.value, "Pose mode latches no UV operator")
		}

	/** Leaving Object mode takes a landing's ghost down with the overlay. */
	@Test
	fun leavingObjectModeDropsTheGhost() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			val scene = fixture.placementSceneByArea.getValue(LEFT_AREA)
			scene.ghost = PlacementGhost(session.model.value.atlas, UV_RIG_PAGE_SIDE, emptyList())
			waitForIdle()
			assertNotNull(scene.ghost, "a ghost of the committed atlas stands")

			session.setMode(EditorMode.Edit)
			waitForIdle()

			assertNull(scene.ghost, "leaving Object mode takes it down with the overlay")
		}

	/** A ghost whose atlas is no longer the committed one (an undo, a newer commit) is taken down. */
	@Test
	fun aGhostOfAnUncommittedAtlasIsDismissed() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val scene = fixture.placementSceneByArea.getValue(LEFT_AREA)

			scene.ghost = PlacementGhost(fixture.session.model.value.atlas.copy(), UV_RIG_PAGE_SIDE, emptyList())
			waitForIdle()

			assertNull(scene.ghost, "an equal atlas that is not the committed instance does not hold it")
		}

	/** Unmounting mid-placement cancels it: the latch and the readout go with the overlay. */
	@Test
	fun unmountingMidPlacementCancelsIt() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			latchPlacementGrab(fixture)
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))

			fixture.mountedAreas.value = setOf(RIGHT_AREA)
			waitForIdle()

			assertNull(session.activeUvOperator.value, "the gesture was cancelled")
			assertNull(fixture.placementDragStatusByArea.getValue(LEFT_AREA).value)
			assertEquals(uvRigTilePlacement(100f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE))
		}

	/**
	 * Losing the frame camera mid-placement cancels it, and the placement does not restart from a fresh
	 * gesture state whose pointer is (0, 0) when the camera comes back.
	 */
	@Test
	fun losingTheCameraMidPlacementCancelsIt() =
		runComposeUiTest {
			val fixture = mountPlaced()
			val session = fixture.session
			latchPlacementGrab(fixture)
			moveIn(LEFT_AREA, listOf(UV_RIG_TEN_TEXELS_RIGHT))

			fixture.show(LEFT_AREA, UvRigSurface(cameraLost = true))
			waitForIdle()
			assertNull(session.activeUvOperator.value, "the gesture was cancelled")
			assertNull(fixture.placementDragStatusByArea.getValue(LEFT_AREA).value)

			fixture.show(LEFT_AREA, UvRigSurface())
			waitForIdle()
			moveIn(LEFT_AREA, listOf(UV_RIG_GESTURE_START, UV_RIG_TEN_TEXELS_RIGHT))
			session.requestMeshConfirm()
			waitForIdle()

			assertEquals(uvRigTilePlacement(100f), uvRigPlacementOf(session, UV_RIG_QUAD_TILE), "nothing restarted or landed")
		}

	/** Arming Zoom Region mid-box abandons the box, which does not come back when Zoom Region disarms. */
	@Test
	fun armingZoomRegionMidBoxAbandonsIt() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session
			pressIn(LEFT_AREA, boxFrom)
			moveIn(LEFT_AREA, listOf(boxTo))

			session.armZoomRegion(LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(Offset(260f, 210f)))
			releaseIn(LEFT_AREA)
			assertEquals(false, session.viewportGestureActive.value, "the box went with the arming")
			session.disarmZoomRegion()
			waitForIdle()
			moveIn(LEFT_AREA, listOf(Offset(300f, 220f)))

			assertEquals(emptySet(), selectedDrawables(session))
			assertEquals(false, session.viewportGestureActive.value)
		}

	/** Unmounting mid-box drops the box and lowers the gesture flag it raised. */
	@Test
	fun unmountingMidBoxLowersTheGestureFlag() =
		runComposeUiTest {
			val fixture = mountPlaced(selected = emptyList())
			val session = fixture.session
			pressIn(LEFT_AREA, boxFrom)
			moveIn(LEFT_AREA, listOf(boxTo))
			assertEquals(true, session.viewportGestureActive.value)

			fixture.mountedAreas.value = setOf(RIGHT_AREA)
			waitForIdle()
			releaseIn(LEFT_AREA)

			assertEquals(false, session.viewportGestureActive.value)
			assertEquals(emptySet(), selectedDrawables(session))
		}
}