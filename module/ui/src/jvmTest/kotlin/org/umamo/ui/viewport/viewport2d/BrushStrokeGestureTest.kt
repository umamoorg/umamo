package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.ArmedBrush
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.SelectionTarget
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.runtime.model.DrawableId
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.history_brush_grab
import org.umamo.ui.resources.history_brush_pinch
import org.umamo.ui.resources.history_brush_push
import org.umamo.ui.resources.history_brush_smooth
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.RIGHT_AREA
import org.umamo.ui.viewport.gizmo.captureArea
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.gizmoAreaTag
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.scrollIn
import org.umamo.ui.viewport.gizmo.shiftScrollIn
import org.umamo.ui.viewport.gizmo.withKeyHeld
import org.umamo.ui.workspace.changeLabel
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The Grab brush's strokes over meshes: what they move, how they end, and what the pointer still does while the brush is
 * armed.  Forty pixels are ten world units, and moving down on screen adds to a point's y.
 */
@OptIn(ExperimentalTestApi::class)
class BrushStrokeGestureTest {
	/** On the quad's vertex 1. */
	private val onVertexOne = Offset(240f, 110f)

	/** Ten units below [onVertexOne]. */
	private val tenUnitsDown = Offset(240f, 150f)

	/** Halfway between the quad's vertex 1 and the triangle's vertex 0, ten units from each. */
	private val betweenTheMeshes = Offset(280f, 110f)

	/** Pointer position inside the quad and away from its edges for ring-rendering checks. */
	private val ringCenter = Offset(200f, 150f)

	/** Where the quad and the triangle start. */
	private val quadAtRest = listOf(0f, 0f, 20f, 0f, 20f, 20f, 0f, 20f)
	private val otherAtRest = listOf(40f, 0f, 60f, 0f, 40f, 20f)

	/** How many steps the session's history holds. */
	private fun stepsOf(session: EditorSession): Int = session.historyView.value.steps.size

	/** Whether [pixels] differ from the [bare] viewport anywhere near the rightmost point of a ring of [radius] around [ringCenter]. */
	private fun ringAt(pixels: IntArray, bare: IntArray, radius: Int): Boolean =
		(radius - 2..radius + 3).any { offset ->
			val pixel = ringCenter.y.toInt() * RIG_AREA_WIDTH + ringCenter.x.toInt() + offset

			pixels[pixel] != bare[pixel]
		}

	/** One stroke moves what was under the ring of every mesh being edited, in one step that an undo takes back. */
	@Test
	fun oneStrokeMovesTheMeshesUnderTheRingInOneStep() =
		runComposeUiTest {
			val fixture = mountBrushing(gizmoEditSession(editing = listOf(RIG_QUAD, RIG_OTHER)), EVEN_BRUSH.copy(size = 60f))
			val session = fixture.session
			val stepsBefore = stepsOf(session)

			pressIn(LEFT_AREA, betweenTheMeshes)
			moveIn(LEFT_AREA, listOf(betweenTheMeshes + Offset(0f, 12f), betweenTheMeshes + Offset(0f, 40f)))
			assertEquals(quadAtRest, rigPositionsOf(session, RIG_QUAD), "a stroke commits nothing while it is held")
			assertEquals(10f, fixture.service.pushedModels.last().drawables.first { drawable -> drawable.id == RIG_OTHER }.mesh!!.positions[1], "and shows what it does")
			releaseIn(LEFT_AREA)

			assertEquals(listOf(0f, 0f, 20f, 10f, 20f, 20f, 0f, 20f), rigPositionsOf(session, RIG_QUAD))
			assertEquals(listOf(40f, 10f, 60f, 0f, 40f, 20f), rigPositionsOf(session, RIG_OTHER))
			assertEquals(stepsBefore + 1, stepsOf(session))
			assertEquals("change.mesh.grabBrush", session.historyView.value.steps.last().labelKey)
			assertSame(session.model.value, fixture.service.pushedModels.last(), "the renderer is on the committed model")
			assertNull(fixture.livePreview.restByDrawable)

			session.undo()
			assertEquals(quadAtRest, rigPositionsOf(session, RIG_QUAD))
			assertEquals(otherAtRest, rigPositionsOf(session, RIG_OTHER))
		}

	/** A Grab brush stroke matches a proportional Grab from the same point on a warped mesh. */
	@Test
	fun aStrokeMatchesAProportionalGrab() {
		val from = Offset(200f, 150f)
		val to = Offset(240f, 170f)
		var grabbed = emptyList<Float>()
		var brushed = emptyList<Float>()

		runComposeUiTest {
			val session = mountGizmoOverlays(gizmoEditSession(editing = listOf(LATTICE_RIG_ART), elements = listOf(MeshElement.Vertex(0)), model = latticeRigModelWithArtInBody())).session
			session.setProportionalEdit(ProportionalEditState(ProportionalFalloff.Smooth, 25f))
			moveIn(LEFT_AREA, listOf(from))
			session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(to))
			clickIn(LEFT_AREA, to)
			grabbed = localPositionsOf(session, LATTICE_RIG_ART)
		}

		runComposeUiTest {
			val session = mountBrushing(gizmoEditSession(editing = listOf(LATTICE_RIG_ART), model = latticeRigModelWithArtInBody()), BrushSettings(100f, 1f, ProportionalFalloff.Smooth)).session
			dragIn(LEFT_AREA, from, listOf(to))
			brushed = localPositionsOf(session, LATTICE_RIG_ART)
		}

		assertEquals(0.5f, grabbed[0], 1e-4f, "fixture: ten units are a quarter of the warp")
		assertNotEquals(0.75f, grabbed[2], "fixture: the points beside it follow partway")
		assertEquals(0.75f, grabbed[4], 1e-6f, "fixture: the far one does not")

		for ((slot, value) in grabbed.withIndex()) {
			assertEquals(value, brushed[slot], 1e-5f, "component $slot")
		}
	}

	/** A stroke begun before the overlay has recomposed after the last one keeps what that one did. */
	@Test
	fun twoStrokesWithNoFrameBetweenThemBothCount() =
		runComposeUiTest {
			val session = mountBrushing(gizmoEditSession()).session
			mainClock.autoAdvance = false
			onNodeWithTag(gizmoAreaTag(LEFT_AREA)).performMouseInput {
				for ((from, to) in listOf(onVertexOne to tenUnitsDown, Offset(160f, 190f) to Offset(160f, 230f))) {
					// A move takes a frame's time unless told otherwise, and the overlay would recompose in it.
					moveTo(from, delayMillis = 0)
					press()
					moveTo(to, delayMillis = 0)
					release()
				}
			}

			assertEquals(listOf(0f, 0f, 20f, 10f, 20f, 20f, 0f, 30f), rigPositionsOf(session, RIG_QUAD))
		}

	/** Empty, zero-distance, click-only, and zero-strength strokes record no undo step. */
	@Test
	fun aStrokeThatChangesNothingRecordsNoStep() {
		val strokes =
			listOf<Triple<String, BrushSettings, ComposeUiTest.() -> Unit>>(
				Triple("over nothing", EVEN_BRUSH) { dragIn(LEFT_AREA, Offset(330f, 250f), listOf(Offset(300f, 230f))) },
				Triple("a click", EVEN_BRUSH) { clickIn(LEFT_AREA, onVertexOne) },
				Triple("there and back", EVEN_BRUSH) { dragIn(LEFT_AREA, onVertexOne, listOf(tenUnitsDown, onVertexOne)) },
				Triple("no strength", EVEN_BRUSH.copy(strength = 0f)) { dragIn(LEFT_AREA, onVertexOne, listOf(tenUnitsDown)) },
			)

		for ((name, settings, stroke) in strokes) {
			runComposeUiTest {
				val fixture = mountBrushing(gizmoEditSession(), settings)
				val session = fixture.session
				val modelBefore = session.model.value
				val stepsBefore = stepsOf(session)
				stroke()

				assertSame(modelBefore, session.model.value, name)
				assertEquals(stepsBefore, stepsOf(session), name)
				assertTrue(session.isQuiescent, "$name: the stroke is over")
				assertSame(session.model.value, fixture.service.pushedModels.last(), "$name: the renderer is on the committed model")
			}
		}
	}

	/** Canceling or interrupting a stroke restores model and renderer state and ignores trailing drag events. */
	@Test
	fun aDroppedStrokeLeavesNothingBehind() {
		val endings =
			listOf<Triple<String, Boolean, ComposeUiTest.(GizmoOverlayFixture) -> Unit>>(
				Triple("a right-click", true) {
					pressIn(LEFT_AREA, tenUnitsDown, MouseButton.Secondary)
					releaseIn(LEFT_AREA, MouseButton.Secondary)
				},
				Triple("Escape", true) { fixture -> fixture.session.requestMeshGestureCancel() },
				Triple("the overlay leaving", true) { fixture -> fixture.mountedAreas.value = setOf(RIGHT_AREA) },
				Triple("the brush put down", false) { fixture -> fixture.session.clearBrush() },
				Triple("a tool begun over it", true) { fixture -> fixture.session.beginCircleSelect(RIGHT_AREA) },
				Triple("the mode left", false) { fixture -> fixture.session.setMode(EditorMode.Object) },
			)

		for ((name, staysArmed, end) in endings) {
			runComposeUiTest {
				val fixture = mountBrushing(gizmoEditSession())
				val session = fixture.session
				val modelBefore = session.model.value
				pressIn(LEFT_AREA, onVertexOne)
				moveIn(LEFT_AREA, listOf(tenUnitsDown))
				assertNotEquals(modelBefore, fixture.service.pushedModels.last(), "$name: fixture: the stroke shows")
				end(fixture)
				waitForIdle()

				assertSame(modelBefore, fixture.service.pushedModels.last(), "$name: the renderer is on the committed model")
				assertNull(fixture.livePreview.restByDrawable, name)
				assertFalse(session.brushStrokeRunning.value, name)
				assertFalse(session.viewportGestureActive.value, name)
				assertEquals(if (staysArmed) ArmedBrush(BrushKind.Grab, LEFT_AREA) else null, session.armedBrush.value, name)
				assertNull(session.cursor2d.value, name)

				if (session.activeSelectTool.value == null) {
					val pushesBefore = fixture.service.pushedModels.size
					moveIn(LEFT_AREA, listOf(tenUnitsDown + Offset(20f, 0f)))
					releaseIn(LEFT_AREA)
					assertEquals(pushesBefore, fixture.service.pushedModels.size, "$name: the button still held drags nothing")
				}

				assertSame(modelBefore, session.model.value, name)
			}
		}
	}

	/** Going from Edit to Pose over a lattice keeps the brush armed and drops the stroke, which was a reshape at rest. */
	@Test
	fun aModeSwitchDropsTheStrokeAndKeepsTheBrush() =
		runComposeUiTest {
			val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
			session.setMode(EditorMode.Edit)
			mountBrushing(session)
			val modelBefore = session.model.value
			pressIn(LEFT_AREA, Offset(160f, 110f))
			moveIn(LEFT_AREA, listOf(Offset(160f, 150f)))
			assertTrue(session.brushStrokeRunning.value, "fixture: the stroke is held")

			session.setMode(EditorMode.Pose)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(Offset(180f, 150f)))
			releaseIn(LEFT_AREA)

			assertEquals(EditorMode.Pose, session.mode.value)
			assertSame(modelBefore, session.model.value)
			assertTrue(session.pendingDeformerForms.value.isEmpty)
			assertFalse(session.viewportGestureActive.value)
			assertEquals(ArmedBrush(BrushKind.Grab, LEFT_AREA), session.armedBrush.value)
		}

	/** Releasing while a drive is queued commits at the release position and discards the stale queued result. */
	@Test
	fun aReleaseLandsTheStrokeWhereItEnded() =
		runComposeUiTest {
			val fixture = mountBrushing(gizmoEditSession())
			val session = fixture.session
			pressIn(LEFT_AREA, onVertexOne)
			moveIn(LEFT_AREA, listOf(onVertexOne + Offset(0f, 20f)))
			fixture.driveDispatcher.hold()
			moveIn(LEFT_AREA, listOf(tenUnitsDown))
			releaseIn(LEFT_AREA)

			assertEquals(listOf(0f, 0f, 20f, 10f, 20f, 20f, 0f, 20f), rigPositionsOf(session, RIG_QUAD))
			val pushesAfterTheRelease = fixture.service.pushedModels.size
			fixture.driveDispatcher.release()
			waitForIdle()
			assertEquals(pushesAfterTheRelease, fixture.service.pushedModels.size)
			assertSame(session.model.value, fixture.service.pushedModels.last())
		}

	/** Plain wheel resizes the armed brush before a stroke while Shift+wheel zooms the viewport. */
	@Test
	fun theWheelResizesTheBrushAndShiftZooms() =
		runComposeUiTest {
			val fixture = mountBrushing(gizmoEditSession())
			moveIn(LEFT_AREA, listOf(onVertexOne))
			scrollIn(LEFT_AREA, -2f)
			assertEquals(40f + 2 * ViewportSettings.BRUSH_SIZE_STEP, fixture.brushSettings[BrushKind.Grab].size)
			scrollIn(LEFT_AREA, 1f)
			assertEquals(40f + ViewportSettings.BRUSH_SIZE_STEP, fixture.brushSettings[BrushKind.Grab].size)
			assertTrue(fixture.service.zoomRequests.isEmpty())

			shiftScrollIn(LEFT_AREA, -1f)
			assertEquals(listOf(LEFT_AREA), fixture.service.zoomRequests)

			moveIn(RIGHT_AREA, listOf(onVertexOne))
			scrollIn(RIGHT_AREA, -1f)
			assertEquals(listOf(LEFT_AREA, RIGHT_AREA), fixture.service.zoomRequests, "the other viewport's wheel still zooms")
		}

	/** Ctrl+wheel adjusts brush strength within [0, 1] without changing brush size or viewport zoom. */
	@Test
	fun ctrlAndTheWheelSetTheStrength() =
		runComposeUiTest {
			val fixture = mountBrushing(gizmoEditSession())
			val session = fixture.session

			/** Turns the wheel [notches] down with Ctrl held, or up below zero, and reads the strength it leaves. */
			fun strengthAfter(notches: Float): Float {
				withKeyHeld(LEFT_AREA, Key.CtrlLeft) { scrollIn(LEFT_AREA, notches) }

				return fixture.brushSettings[BrushKind.Grab].strength
			}
			moveIn(LEFT_AREA, listOf(onVertexOne))
			assertEquals(1f, strengthAfter(-1f), "it is at its full strength already")
			assertEquals(0.5f, strengthAfter(10f))
			dragIn(LEFT_AREA, onVertexOne, listOf(tenUnitsDown))
			assertEquals(5f, rigPositionsOf(session, RIG_QUAD)[3], 1e-4f, "the next stroke is half as strong")

			val stepsBefore = stepsOf(session)
			assertEquals(0f, strengthAfter(30f))
			dragIn(LEFT_AREA, tenUnitsDown, listOf(onVertexOne))
			assertEquals(stepsBefore, stepsOf(session), "a brush of no strength records no step")

			assertEquals(0.05f, strengthAfter(-1f))
			assertEquals(EVEN_BRUSH.copy(strength = 0.05f), fixture.brushSettings[BrushKind.Grab], "nothing else of the brush changed")
			assertTrue(fixture.service.zoomRequests.isEmpty())
		}

	/**
	 * A size changed during a stroke, by the wheel with Shift, with Ctrl, or without or by anything else, counts at once from the press:
	 * the stroke starts 30 px beside the quad's corner.
	 */
	@Test
	fun aRunningStrokeFollowsItsSize() {
		val changes =
			listOf<Pair<String, ComposeUiTest.(GizmoOverlayFixture, Float) -> Unit>>(
				"the wheel" to { _, notches -> scrollIn(LEFT_AREA, -notches) },
				"the wheel with Shift" to { _, notches -> shiftScrollIn(LEFT_AREA, -notches) },
				"the wheel with Ctrl" to { _, notches -> withKeyHeld(LEFT_AREA, Key.CtrlLeft) { scrollIn(LEFT_AREA, -notches) } },
				"the settings" to { fixture, notches ->
					fixture.brushSettings.stepBrushSize(BrushKind.Grab, notches)
					waitForIdle()
				},
			)

		for ((name, change) in changes) {
			runComposeUiTest {
				val fixture = mountBrushing(gizmoEditSession(), EVEN_BRUSH.copy(size = 24f))
				val session = fixture.session

				/** The height the stroke shows vertex 1 at. */
				fun shownHeight(): Float = fixture.service.pushedModels.last().drawables.first { drawable -> drawable.id == RIG_QUAD }.mesh!!.positions[3]

				pressIn(LEFT_AREA, onVertexOne + Offset(30f, 0f))
				moveIn(LEFT_AREA, listOf(tenUnitsDown + Offset(30f, 0f)))
				assertTrue(fixture.service.pushedModels.none { pushed -> pushed !== session.model.value }, "$name: 24 px do not reach the corner")
				change(fixture, 2f)
				assertEquals(10f, shownHeight(), "$name: 40 px do")
				change(fixture, -2f)
				assertEquals(0f, shownHeight(), "$name: and made smaller again they let it go")
				change(fixture, 2f)
				releaseIn(LEFT_AREA)

				assertEquals(listOf(0f, 0f, 20f, 10f, 20f, 20f, 0f, 20f), rigPositionsOf(session, RIG_QUAD), name)
				assertTrue(fixture.service.zoomRequests.isEmpty(), "$name: a held stroke keeps the wheel to itself")
				assertEquals(EVEN_BRUSH.strength, fixture.brushSettings[BrushKind.Grab].strength, "$name: and it is the size's alone")
			}
		}
	}

	/** Selected Only moves the selected points alone, and nothing when none is selected. */
	@Test
	fun selectedOnlyMovesTheSelectedPoints() {
		val whole = EVEN_BRUSH.copy(size = 200f)

		for ((elements, expected) in listOf(listOf(MeshElement.Vertex(2)) to listOf(0f, 0f, 20f, 0f, 20f, 30f, 0f, 20f), emptyList<MeshElement>() to quadAtRest)) {
			runComposeUiTest {
				val session = mountBrushing(gizmoEditSession(elements = elements), whole.copy(selectedOnly = true)).session
				dragIn(LEFT_AREA, onVertexOne, listOf(tenUnitsDown))
				assertEquals(expected, rigPositionsOf(session, RIG_QUAD))
			}
		}
	}

	/** Connected Only moves the piece nearest the press alone. */
	@Test
	fun connectedOnlyMovesTheNearestPiece() =
		runComposeUiTest {
			val session = mountBrushing(gizmoEditSession(editing = listOf(RIG_QUAD, RIG_OTHER)), EVEN_BRUSH.copy(size = 60f, connectedOnly = true)).session
			val nearerTheTriangle = betweenTheMeshes + Offset(10f, 0f)
			dragIn(LEFT_AREA, nearerTheTriangle, listOf(nearerTheTriangle + Offset(0f, 40f)))

			assertEquals(quadAtRest, rigPositionsOf(session, RIG_QUAD))
			assertEquals(listOf(40f, 10f, 60f, 0f, 40f, 20f), rigPositionsOf(session, RIG_OTHER))
		}

	/** With the brush armed a click selects nothing here, and the other viewport works as it always does. */
	@Test
	fun anArmedBrushTakesTheClicksOfItsViewportAlone() =
		runComposeUiTest {
			val session = mountBrushing(gizmoEditSession(elements = listOf(MeshElement.Vertex(3)))).session
			clickIn(LEFT_AREA, onVertexOne)
			clickIn(LEFT_AREA, Offset(330f, 250f))
			assertEquals(setOf<MeshElement>(MeshElement.Vertex(3)), session.meshSelection.value.elementsOf(RIG_QUAD))

			clickIn(RIGHT_AREA, onVertexOne)
			assertEquals(setOf<MeshElement>(MeshElement.Vertex(1)), session.meshSelection.value.elementsOf(RIG_QUAD))
			assertEquals(ArmedBrush(BrushKind.Grab, LEFT_AREA), session.armedBrush.value)
		}

	/** Shift+Right-click places the 2D cursor and the middle button pans, both with the brush still armed. */
	@Test
	fun theCursorAndTheViewStayInReach() =
		runComposeUiTest {
			val fixture = mountBrushing(gizmoEditSession())
			val session = fixture.session
			withKeyHeld(LEFT_AREA, Key.ShiftLeft) { clickIn(LEFT_AREA, onVertexOne, MouseButton.Secondary) }
			val cursor = assertNotNull(session.cursor2d.value)
			assertEquals(20f, cursor.worldX, 1e-3f)
			assertEquals(0f, cursor.worldZ, 1e-3f)

			pressIn(LEFT_AREA, onVertexOne, MouseButton.Tertiary)
			moveIn(LEFT_AREA, listOf(tenUnitsDown))
			releaseIn(LEFT_AREA, MouseButton.Tertiary)
			assertTrue(LEFT_AREA in fixture.service.panRequests)
			assertEquals(quadAtRest, rigPositionsOf(session, RIG_QUAD))
			assertEquals(ArmedBrush(BrushKind.Grab, LEFT_AREA), session.armedBrush.value)
		}

	/** The session stays quiescent while a brush is only armed, becoming busy only during an active stroke. */
	@Test
	fun onlyAHeldStrokeKeepsTheSessionBusy() =
		runComposeUiTest {
			val session = mountBrushing(gizmoEditSession()).session
			moveIn(LEFT_AREA, listOf(onVertexOne))
			assertTrue(session.isQuiescent)

			pressIn(LEFT_AREA, onVertexOne)
			assertFalse(session.isQuiescent)
			assertTrue(session.brushStrokeRunning.value)
			releaseIn(LEFT_AREA)
			assertTrue(session.isQuiescent)
		}

	/** The brush ring renders only in its armed viewport, tracks radius, and yields to Circle select. */
	@Test
	fun theRingShowsTheBrushAtThePointer() =
		runComposeUiTest {
			val fixture = mountBrushing(gizmoEditSession())
			val session = fixture.session
			val bare = captureArea(LEFT_AREA)
			moveIn(LEFT_AREA, listOf(ringCenter))
			val shown = captureArea(LEFT_AREA)
			assertFalse(bare.contentEquals(shown), "nothing is drawn before the pointer is over the viewport")
			assertContentEquals(bare, captureArea(RIGHT_AREA))
			assertTrue(ringAt(shown, bare, 40))
			assertFalse(ringAt(shown, bare, 25), "the ring is not filled")

			scrollIn(LEFT_AREA, -2f)
			val larger = captureArea(LEFT_AREA)
			assertTrue(ringAt(larger, bare, 56))
			assertFalse(ringAt(larger, bare, 40))
			scrollIn(LEFT_AREA, 2f)
			assertContentEquals(shown, captureArea(LEFT_AREA))

			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()
			val underCircle = captureArea(LEFT_AREA)
			session.clearBrush()
			waitForIdle()
			assertContentEquals(captureArea(LEFT_AREA), underCircle, "Circle select's ring alone")
		}

	/** An inner ring scales with brush strength and is omitted at 0 and 1. */
	@Test
	fun theInnerRingShowsTheStrength() =
		runComposeUiTest {
			mountBrushing(gizmoEditSession())
			val bare = captureArea(LEFT_AREA)
			moveIn(LEFT_AREA, listOf(ringCenter))
			val atFull = captureArea(LEFT_AREA)

			/** Turns the wheel [notches] down with Ctrl held, or up below zero, and takes the viewport. */
			fun afterStrengthTurn(notches: Float): IntArray {
				withKeyHeld(LEFT_AREA, Key.CtrlLeft) { scrollIn(LEFT_AREA, notches) }

				return captureArea(LEFT_AREA)
			}

			/** Asserts which of the radii this case uses have a ring in [pixels]. */
			fun assertRings(pixels: IntArray, vararg radii: Int) = assertEquals(radii.toList(), listOf(20, 28, 40, 56).filter { radius -> ringAt(pixels, bare, radius) })
			assertRings(atFull, 40)

			val atHalf = afterStrengthTurn(10f)
			assertRings(atHalf, 20, 40)

			scrollIn(LEFT_AREA, -2f)
			assertRings(captureArea(LEFT_AREA), 28, 56)
			scrollIn(LEFT_AREA, 2f)
			assertContentEquals(atHalf, captureArea(LEFT_AREA))

			assertRings(afterStrengthTurn(-4f), 28, 40)
			assertContentEquals(atFull, afterStrengthTurn(20f), "no strength")
			assertContentEquals(atFull, afterStrengthTurn(-20f), "full strength")
		}

	/** The history names a stroke by its brush, whether it reshaped a mesh, a lattice, or a pose. */
	@Test
	fun theHistoryNamesTheBrush() =
		runComposeUiTest {
			var named = emptyMap<String, List<String>>()
			var expected = emptyMap<String, List<String>>()
			setContent {
				named = listOf("grabBrush", "pushBrush", "smoothBrush", "pinchBrush").associateWith { brush -> listOf("mesh", "lattice", "pose").map { owner -> changeLabel("change.$owner.$brush") } }
				expected =
					mapOf("grabBrush" to Res.string.history_brush_grab, "pushBrush" to Res.string.history_brush_push, "smoothBrush" to Res.string.history_brush_smooth, "pinchBrush" to Res.string.history_brush_pinch)
						.mapValues { (_, name) -> List(3) { stringResource(name) } }
			}
			waitForIdle()

			assertEquals(expected, named)
		}

	private companion object {
		/** A drawable's points in its parent's space. */
		fun localPositionsOf(session: EditorSession, drawableId: DrawableId): List<Float> =
			session.model.value.drawables.first { drawable -> drawable.id == drawableId }.mesh!!.localPositions.toList()
	}
}