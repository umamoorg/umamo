package org.umamo.ui.viewport.uv

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.ArmedBrush
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.BrushParameterKeys
import org.umamo.edit.brush.BrushPass
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.RelaxMethod
import org.umamo.edit.brush.choiceKey
import org.umamo.edit.hasRelaxMethods
import org.umamo.edit.transform.UvEditFrame
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.edit.transform.choiceKey
import org.umamo.edit.transform.displayToUv
import org.umamo.edit.withParameter
import org.umamo.edit.worksInPlace
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.meshOf
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.history_brush_grab
import org.umamo.ui.resources.history_brush_pinch
import org.umamo.ui.resources.history_brush_push
import org.umamo.ui.resources.history_brush_relax
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.RIGHT_AREA
import org.umamo.ui.viewport.gizmo.captureArea
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.gizmoAreaTag
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.screenToWorld
import org.umamo.ui.viewport.gizmo.scrollIn
import org.umamo.ui.viewport.gizmo.shiftScrollIn
import org.umamo.ui.workspace.changeLabel
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The points of the quad over the page in texels, three by three, with the middle one off center. */
private val GRID_ON_PAGE = floatArrayOf(100f, 100f, 110f, 100f, 120f, 100f, 100f, 110f, 113f, 108f, 120f, 110f, 100f, 120f, 110f, 120f, 120f, 120f)

/** The quad's points in the puppet, which have other proportions than its UVs. */
private val GRID_IN_PUPPET = floatArrayOf(0f, 0f, 14f, 0f, 40f, 0f, 0f, 12f, 10f, 16f, 40f, 12f, 0f, 30f, 14f, 30f, 40f, 30f)

/** The quad's two triangles in each of its four cells. */
private val GRID_TRIANGLES = intArrayOf(0, 1, 4, 0, 4, 3, 1, 2, 5, 1, 5, 4, 3, 4, 7, 3, 7, 6, 4, 5, 8, 4, 8, 7)

/** The quad's middle point, the only one inside its outline. */
private const val MIDDLE_POINT = 4

/**
 * Brush strokes in the UV editor, over an atlas page and over a source layer: what they move, how they land, and what the
 * pointer still does while a brush is armed there.  Forty pixels are ten texels.
 */
@OptIn(ExperimentalTestApi::class)
class UvBrushStrokeTest {
	private val painted = BrushSettings(size = 80f, strength = 0.8f, falloff = ProportionalFalloff.Smooth)

	/** The brushes, with the last part of their history keys. */
	private val brushes = mapOf(BrushKind.Grab to "grabBrush", BrushKind.Push to "pushBrush", BrushKind.Relax to "relaxBrush", BrushKind.Pinch to "pinchBrush")

	/** The brushes with every method each of them has. */
	private val brushesAndMethods = BrushKind.entries.flatMap { brush -> (if (brush.hasRelaxMethods) RelaxMethod.entries else listOf(RelaxMethod.Laplacian)).map { method -> brush to method } }

	/** What a UV editor shows, by name: the page with both meshes, and the layer with the quad alone. */
	private val surfaces = mapOf("a page" to UvRigSurface(), "a layer" to UV_RIG_LAYER_SURFACE)

	/** Eight texels right of the quad's lower right corner on screen, which on the page is twelve left of the triangle. */
	private val besideTheQuad = uvRigScreenOf(128f, 105f)

	/** Where a stroke goes after its press, from there. */
	private val path = listOf(Offset(-10f, 14f), Offset(-40f, 20f), Offset(-60f, 10f), Offset(-20f, 30f), Offset(-45f, 5f))

	/** When the drives of a stroke are computed. */
	private enum class Computed {
		/** As each event arrives. */
		EachEvent,

		/** With the worker busy partway, so the events in between are skipped. */
		WithSomeSkipped,

		/** With the worker still busy when the button is released. */
		AtTheRelease,
	}

	/** The rig with the quad replaced by a mesh of nine points that has the given UVs, in texels of the page. */
	private fun gridModel(onPage: FloatArray = GRID_ON_PAGE, inPuppet: FloatArray = GRID_IN_PUPPET): PuppetModel {
		val rig = uvRigModel()
		val mesh = DrawableMesh.withLocalEqualToCanvas(inPuppet.copyOf(), displayToUv(onPage, UV_RIG_PAGE_SIDE, UV_RIG_PAGE_SIDE), GRID_TRIANGLES)

		return rig.copy(drawables = rig.drawables.map { drawable -> if (drawable.id == UV_RIG_QUAD) drawable.copy(mesh = mesh) else drawable })
	}

	/** An Edit session over both meshes. */
	private fun gridSession(editing: List<DrawableId> = listOf(UV_RIG_QUAD, UV_RIG_OTHER), elements: List<MeshElement> = emptyList(), model: PuppetModel = gridModel()): EditorSession =
		uvEditSession(editing, elements, model)

	/** Mounts the UV editors with a brush armed in the left one, which shows [surface]. */
	private fun ComposeUiTest.mountUvBrushing(
		session: EditorSession,
		settings: BrushSettings = painted,
		brush: BrushKind = BrushKind.Grab,
		surface: UvRigSurface = UvRigSurface(),
	): UvGizmoOverlayFixture {
		val fixture = mountUvGizmoOverlays(session)
		fixture.show(LEFT_AREA, surface)
		fixture.brushSettings.update(brush) { settings }
		session.beginBrush(brush, LEFT_AREA, editsUvs = true)
		waitForIdle()
		assertEquals(armed(brush), session.armedBrush.value, "fixture: the brush is armed")

		return fixture
	}

	/** [brush] as it is armed in the left UV editor. */
	private fun armed(brush: BrushKind): ArmedBrush = ArmedBrush(brush, LEFT_AREA, editsUvs = true)

	/** How many steps the session's history holds. */
	private fun stepsOf(session: EditorSession): Int = session.historyView.value.steps.size

	/** How many of those steps changed UVs, which a switch of mode does not. */
	private fun uvStepsOf(session: EditorSession): Int = session.historyView.value.steps.count { step -> step.labelKey?.startsWith("change.uv") == true }

	/** The mesh of a drawable in the committed model. */
	private fun meshIn(session: EditorSession, drawableId: DrawableId): DrawableMesh = assertNotNull(session.model.value.meshOf(drawableId))

	/** A drawable's committed UVs in the texels of [frame]. */
	private fun texelsOf(session: EditorSession, drawableId: DrawableId, frame: UvEditFrame): List<Float> = frame.displayPositions(meshIn(session, drawableId).uvs).toList()

	/** What the brush's math alone makes of the meshes [surface] shows when a stroke is run at once, in the surface's texels. */
	private fun atOnce(brush: BrushKind, model: PuppetModel, surface: UvRigSurface, frame: UvEditFrame, stroke: BrushStroke): Map<DrawableId, List<Float>> {
		val meshes =
			surface.shown.map { drawableId ->
				val mesh = assertNotNull(model.meshOf(drawableId))
				BrushMesh(frame.displayPositions(mesh.uvs), ElementTopology.ofMesh(mesh)) { mesh.positions }
			}
		val pass = BrushPass(brush, stroke, meshes)
		val reached = pass.progress.meshes.associate { mesh -> mesh.meshIndex to pass.computed(mesh).positions }

		return surface.shown.withIndex().associate { (meshIndex, drawableId) -> drawableId to (reached[meshIndex] ?: meshes[meshIndex].positions).toList() }
	}

	/** Asserts that two sets of points agree, in texels. */
	private fun assertPoints(expected: List<Float>, actual: List<Float>, message: String) {
		assertEquals(expected.size, actual.size, message)

		for ((slot, value) in expected.withIndex()) {
			assertEquals(value, actual[slot], 1e-3f, "$message, component $slot")
		}
	}

	/** Lets the drive worker take what was submitted and publish what it has, with the clock stopped and hardly any time passing. */
	private fun ComposeUiTest.letTheWorkerRun() {
		mainClock.advanceTimeBy(1L, ignoreFrameDuration = true)
		waitForIdle()
	}

	/** Sets one row of the strip, as the strip does. */
	private fun EditorSession.setRow(key: String, value: Any) {
		val record = assertNotNull(adjustableOperation.value, "the strip shows the stroke")
		assertEquals(AdjustableOperationKind.BrushStroke, record.kind)
		val edited =
			when (val row = record.parameters.first { row -> row.key == key }) {
				is OperatorParameter.FloatParameter -> row.copy(value = value as Float)
				is OperatorParameter.ChoiceParameter -> row.copy(value = value as String)
				is OperatorParameter.BooleanParameter -> row.copy(value = value as Boolean)
				is OperatorParameter.IntParameter -> error("no brush row is a whole number")
			}
		adjustLastOperation(record.parameters.withParameter(key, edited), adjustedKey = key)
	}

	/** A stroke resized partway lands as its whole path, whichever of its events were computed. */
	@Test
	fun whatLandsIsTheWholePath() {
		for ((surfaceName, surface) in surfaces) {
			for ((brush, method) in brushesAndMethods) {
				for (computed in Computed.entries) {
					for (connectedOnly in listOf(false, true)) {
						runComposeUiTest {
							val name = "$brush over $surfaceName, $method, $computed, connected $connectedOnly"
							val session = gridSession()
							val fixture = mountUvBrushing(session, painted.copy(connectedOnly = connectedOnly, relaxMethod = method), brush, surface)
							val frame = fixture.frameOf(surface)
							val camera = fixture.cameraOf(surface)
							val pressed = session.model.value
							// With the clock stopped, a brush that works in place puts down no dabs for the time the case takes.
							mainClock.autoAdvance = false

							pressIn(LEFT_AREA, besideTheQuad)
							moveIn(LEFT_AREA, listOf(besideTheQuad + path[0]))
							letTheWorkerRun()
							assertNotNull(fixture.renderSync.preview.value, "$name: fixture: the first event is computed")

							if (computed != Computed.EachEvent) {
								fixture.driveDispatcher.hold()
							}

							for (step in path.subList(1, 3)) {
								moveIn(LEFT_AREA, listOf(besideTheQuad + step))
								letTheWorkerRun()
							}

							scrollIn(LEFT_AREA, -1f)
							letTheWorkerRun()
							val largerSize = fixture.brushSettings[brush].size
							assertTrue(largerSize > painted.size, "$name: fixture: the wheel resizes")
							moveIn(LEFT_AREA, listOf(besideTheQuad + path[3]))
							letTheWorkerRun()

							if (computed == Computed.WithSomeSkipped) {
								assertEquals(1, fixture.driveDispatcher.queuedCount, "$name: fixture: one drive is in flight and the rest wait")
								fixture.driveDispatcher.release()
								letTheWorkerRun()
							}

							moveIn(LEFT_AREA, listOf(besideTheQuad + path[4]))
							releaseIn(LEFT_AREA)

							val sampleAt = { step: Offset, size: Float ->
								val (x, y) = screenToWorld(besideTheQuad.x + step.x, besideTheQuad.y + step.y, camera, UV_RIG_AREA_SIZE)
								BrushSample(x, y, size / camera.zoom)
							}
							val samples = (listOf(Offset.Zero) + path.take(3)).map { step -> sampleAt(step, painted.size) } + path.drop(2).map { step -> sampleAt(step, largerSize) }
							val expected = atOnce(brush, pressed, surface, frame, BrushStroke(samples, painted.strength, painted.falloff, connectedOnly, relaxMethod = method))
							assertNotEquals(frame.displayPositions(assertNotNull(pressed.meshOf(UV_RIG_QUAD)).uvs).toList(), expected.getValue(UV_RIG_QUAD), "$name: fixture: the stroke moves something")

							for ((drawableId, points) in expected) {
								assertPoints(points, texelsOf(session, drawableId, frame), "$name, ${drawableId.raw}")
							}

							if (computed == Computed.AtTheRelease) {
								val landed = session.model.value
								fixture.driveDispatcher.release()
								letTheWorkerRun()
								assertNull(fixture.renderSync.preview.value, "$name: the late drive shows nothing")
								assertSame(landed, session.model.value, name)
							}
						}
					}
				}
			}
		}
	}

	/**
	 * What is shown is what lands, as one step named for its brush that one undo takes back.  The points out of reach keep
	 * their UVs to the bit, and the mesh itself is never touched.
	 */
	@Test
	fun aStrokeIsOneStepThatLeavesTheRestAlone() {
		for ((surfaceName, surface) in surfaces) {
			for ((brush, key) in brushes) {
				runComposeUiTest {
					val name = "$brush over $surfaceName"
					val session = gridSession()
					val fixture = mountUvBrushing(session, painted.copy(size = 50f), brush, surface)
					val before = surface.shown.associateWith { drawableId -> meshIn(session, drawableId) }
					val stepsBefore = stepsOf(session)
					// With the clock stopped, a brush that works in place puts down no dab between what is shown and the release.
					mainClock.autoAdvance = false
					val insideTheQuad = besideTheQuad + Offset(-40f, 0f)
					pressIn(LEFT_AREA, insideTheQuad)
					moveIn(LEFT_AREA, listOf(insideTheQuad + Offset(-4f, 20f), insideTheQuad + path[0]))
					letTheWorkerRun()
					assertEquals(stepsBefore, stepsOf(session), "$name: nothing is committed while the stroke is held")
					val shown = assertNotNull(fixture.renderSync.preview.value, "$name: fixture: the stroke shows").meshOf(UV_RIG_QUAD)
					releaseIn(LEFT_AREA)

					val landed = meshIn(session, UV_RIG_QUAD)
					assertContentEquals(assertNotNull(shown).uvs, landed.uvs, "$name: what is shown lands")
					assertNull(fixture.renderSync.preview.value, "$name: the renderer is on the committed model")
					assertEquals(stepsBefore + 1, stepsOf(session), name)
					assertEquals("change.uv.$key", session.historyView.value.steps.last().labelKey, name)
					assertSame(before.getValue(UV_RIG_QUAD).positions, landed.positions, "$name: the mesh stays as it is")

					val farColumn = listOf(0, 3, 6)
					assertEquals(farColumn.map { point -> uvBitsOf(before.getValue(UV_RIG_QUAD), point) }, farColumn.map { point -> uvBitsOf(landed, point) }, "$name: out of reach")

					session.undo()
					waitForIdle()

					for ((drawableId, mesh) in before) {
						assertSame(mesh, meshIn(session, drawableId), "$name: undo, ${drawableId.raw}")
					}
				}
			}
		}
	}

	/** The exact stored UV of one point. */
	private fun uvBitsOf(mesh: DrawableMesh, pointIndex: Int): Pair<Int, Int> = mesh.uvs[2 * pointIndex].toRawBits() to mesh.uvs[2 * pointIndex + 1].toRawBits()

	/** A stroke begun before the overlay has recomposed after the last one keeps what that one did. */
	@Test
	fun strokesWithNoFrameBetweenThemAllCount() {
		for ((surfaceName, surface) in surfaces) {
			runComposeUiTest {
				val session = gridSession()
				val fixture = mountUvBrushing(session, BrushSettings(size = 20f, strength = 1f, falloff = ProportionalFalloff.Constant), surface = surface)
				val before = texelsOf(session, UV_RIG_QUAD, fixture.frameOf(surface))
				mainClock.autoAdvance = false
				onNodeWithTag(gizmoAreaTag(LEFT_AREA)).performMouseInput {
					// The second stroke picks the point up where the first left it, and the third takes another one.
					for ((from, to) in listOf(uvRigScreenOf(100f, 100f) to uvRigScreenOf(100f, 90f), uvRigScreenOf(100f, 90f) to uvRigScreenOf(95f, 90f), uvRigScreenOf(120f, 100f) to uvRigScreenOf(120f, 90f))) {
						// A move takes a frame's time unless told otherwise, and the overlay would recompose in it.
						moveTo(from, delayMillis = 0)
						press()
						moveTo(to, delayMillis = 0)
						release()
					}
				}

				val landed = texelsOf(session, UV_RIG_QUAD, fixture.frameOf(surface))
				val movedBy = mapOf(0 to -5f, 1 to -10f, 5 to -10f)
				assertPoints(before.mapIndexed { slot, value -> value + (movedBy[slot] ?: 0f) }, landed, "over $surfaceName")
			}
		}
	}

	/** A stroke that reaches nothing, one without strength, and a click with a brush that carries points record no step. */
	@Test
	fun aStrokeThatChangesNothingRecordsNoStep() {
		val strokes =
			listOf<Triple<String, BrushSettings, ComposeUiTest.() -> Unit>>(
				Triple("over nothing", painted.copy(size = 10f)) { dragIn(LEFT_AREA, besideTheQuad, listOf(besideTheQuad + Offset(4f, 4f))) },
				Triple("no strength", painted.copy(strength = 0f)) { dragIn(LEFT_AREA, besideTheQuad, path.map { step -> besideTheQuad + step }) },
			)
		val click = Triple<String, BrushSettings, ComposeUiTest.() -> Unit>("a click", painted) { clickIn(LEFT_AREA, besideTheQuad) }

		for (brush in BrushKind.entries) {
			for ((stroke, settings, paint) in if (brush.worksInPlace) strokes else strokes + click) {
				runComposeUiTest {
					val name = "$brush, $stroke"
					val session = gridSession()
					val fixture = mountUvBrushing(session, settings, brush)
					val modelBefore = session.model.value
					val stepsBefore = stepsOf(session)
					paint()

					assertSame(modelBefore, session.model.value, name)
					assertEquals(stepsBefore, stepsOf(session), name)
					assertNull(session.adjustableOperation.value, name)
					assertNull(fixture.renderSync.preview.value, name)
					assertTrue(session.isQuiescent, "$name: the stroke is over")
				}
			}
		}
	}

	/** Canceling or interrupting a stroke leaves the UVs, the preview, and the history as they were, and the rest of the drag does nothing. */
	@Test
	fun aDroppedStrokeLeavesNothingBehind() {
		val endings =
			listOf<Triple<String, Boolean, ComposeUiTest.(UvGizmoOverlayFixture) -> Unit>>(
				Triple("a right-click", true) {
					pressIn(LEFT_AREA, besideTheQuad + path[1], MouseButton.Secondary)
					releaseIn(LEFT_AREA, MouseButton.Secondary)
				},
				Triple("Escape", true) { fixture -> fixture.session.requestMeshGestureCancel() },
				Triple("the overlay leaving", true) { fixture -> fixture.mountedAreas.value = setOf(RIGHT_AREA) },
				Triple("the brush put down", false) { fixture -> fixture.session.clearBrush() },
				Triple("a tool begun over it", true) { fixture -> fixture.session.beginCircleSelect(RIGHT_AREA) },
				Triple("the mode left", false) { fixture -> fixture.session.setMode(EditorMode.Object) },
				Triple("the surface emptied", false) { fixture -> fixture.show(LEFT_AREA, UvRigSurface(shown = emptyList())) },
			)

		for ((name, staysArmed, end) in endings) {
			for (brush in listOf(BrushKind.Grab, BrushKind.Relax)) {
				runComposeUiTest {
					val session = gridSession()
					val fixture = mountUvBrushing(session, brush = brush)
					val modelBefore = session.model.value
					val stepsBefore = uvStepsOf(session)
					pressIn(LEFT_AREA, besideTheQuad)
					moveIn(LEFT_AREA, listOf(besideTheQuad + path[1]))
					assertNotNull(fixture.renderSync.preview.value, "$brush, $name: fixture: the stroke shows")
					end(fixture)
					waitForIdle()

					assertNull(fixture.renderSync.preview.value, "$brush, $name: the renderer is on the committed model")
					assertFalse(session.brushStrokeRunning.value, "$brush, $name")
					assertFalse(session.viewportGestureActive.value, "$brush, $name")
					assertEquals(if (staysArmed) armed(brush) else null, session.armedBrush.value, "$brush, $name")

					if (session.activeSelectTool.value == null) {
						moveIn(LEFT_AREA, listOf(besideTheQuad + path[2]))
						mainClock.advanceTimeBy(300L)
						releaseIn(LEFT_AREA)
						assertNull(fixture.renderSync.preview.value, "$brush, $name: the button still held drags nothing")
					}

					assertSame(modelBefore, session.model.value, "$brush, $name")
					assertEquals(stepsBefore, uvStepsOf(session), "$brush, $name")
				}
			}
		}
	}

	/** A brush over a page or layer with none of the edited meshes is put down with the notice, whether it was armed before or after. */
	@Test
	fun aBrushOverAnEmptySurfaceIsPutDown() =
		runComposeUiTest {
			val session = gridSession()
			val fixture = mountUvBrushing(session)
			fixture.show(LEFT_AREA, UvRigSurface(shown = emptyList()))
			waitForIdle()
			assertNull(session.armedBrush.value, "as the surface empties")
			val notice = assertNotNull(session.notice.value)
			assertEquals("notice.uv.noEditableGeometry", notice.messageKey)

			session.beginBrush(BrushKind.Relax, LEFT_AREA, editsUvs = true)
			waitForIdle()
			assertNull(session.armedBrush.value, "armed over the empty surface")
			assertEquals(notice.serial + 1, session.notice.value?.serial)

			session.beginBrush(BrushKind.Relax, RIGHT_AREA, editsUvs = true)
			waitForIdle()
			assertEquals(RIGHT_AREA, session.armedBrush.value?.areaId, "the other editor still shows the meshes")
		}

	/** A stroke reaches the shown meshes that are in the edit, and no others. */
	@Test
	fun aStrokeMovesTheEditedMeshesAlone() {
		val wide = BrushSettings(size = 200f, strength = 1f, falloff = ProportionalFalloff.Constant)

		for ((editing, moves) in listOf(listOf(UV_RIG_QUAD) to setOf(UV_RIG_QUAD), listOf(UV_RIG_OTHER) to setOf(UV_RIG_OTHER), listOf(UV_RIG_QUAD, UV_RIG_OTHER) to setOf(UV_RIG_QUAD, UV_RIG_OTHER))) {
			runComposeUiTest {
				val session = gridSession(editing)
				mountUvBrushing(session, wide)
				val before = listOf(UV_RIG_QUAD, UV_RIG_OTHER).associateWith { drawableId -> meshIn(session, drawableId) }
				dragIn(LEFT_AREA, besideTheQuad, listOf(besideTheQuad + Offset(0f, 40f)))

				assertEquals(moves, before.filterTo(HashMap()) { (drawableId, mesh) -> meshIn(session, drawableId) !== mesh }.keys, "editing $editing")
			}
		}
	}

	/** Selected Only moves the selected points alone, and nothing when none is selected. */
	@Test
	fun selectedOnlyMovesTheSelectedPoints() {
		for ((elements, selectedPoints) in listOf(listOf(MeshElement.Vertex(2), MeshElement.Vertex(MIDDLE_POINT)) to setOf(2, MIDDLE_POINT), emptyList<MeshElement>() to emptySet())) {
			runComposeUiTest {
				val session = gridSession(listOf(UV_RIG_QUAD), elements)
				mountUvBrushing(session, BrushSettings(size = 200f, strength = 1f, falloff = ProportionalFalloff.Constant, selectedOnly = true))
				val before = meshIn(session, UV_RIG_QUAD)
				dragIn(LEFT_AREA, besideTheQuad, listOf(besideTheQuad + Offset(0f, 40f)))
				val after = meshIn(session, UV_RIG_QUAD)

				assertEquals(selectedPoints, (0 until 9).filterTo(HashSet()) { point -> uvBitsOf(before, point) != uvBitsOf(after, point) })
			}
		}
	}

	/** With Lock Borders, a stroke of Relax moves only what is inside the outline. */
	@Test
	fun lockBordersHoldsTheOutline() {
		for (method in RelaxMethod.entries) {
			runComposeUiTest {
				val session = gridSession()
				mountUvBrushing(session, painted.copy(size = 200f, lockBorders = true, relaxMethod = method), BrushKind.Relax)
				val before = meshIn(session, UV_RIG_QUAD)
				val otherBefore = meshIn(session, UV_RIG_OTHER)
				dragIn(LEFT_AREA, besideTheQuad, path.map { step -> besideTheQuad + step })
				val after = meshIn(session, UV_RIG_QUAD)

				assertEquals(setOf(MIDDLE_POINT), (0 until 9).filterTo(HashSet()) { point -> uvBitsOf(before, point) != uvBitsOf(after, point) }, "$method")
				assertSame(otherBefore, meshIn(session, UV_RIG_OTHER), "$method: a triangle is all outline")
			}
		}
	}

	/** Held over UVs stretched in their middle, the Geometry method brings the middle back to where the mesh has it. */
	@Test
	fun geometryUndoesStretchingByTheMesh() {
		// Texels go up and the puppet's own y goes down, so the mesh is the layout the other way up, at twice the size.
		val layout = GRID_ON_PAGE.copyOf().also { points -> floatArrayOf(106f, 112f).copyInto(points, 2 * MIDDLE_POINT) }
		val inPuppet = FloatArray(layout.size) { slot -> if (slot % 2 == 0) 2f * (layout[slot] - 100f) else 2f * (120f - layout[slot]) }
		val stretched = layout.copyOf().also { points -> floatArrayOf(115f, 104f).copyInto(points, 2 * MIDDLE_POINT) }

		for ((surfaceName, surface) in surfaces) {
			runComposeUiTest {
				val session = gridSession(model = gridModel(stretched, inPuppet))
				val settings = BrushSettings(size = 200f, strength = 1f, falloff = ProportionalFalloff.Constant, lockBorders = true, relaxMethod = RelaxMethod.Geometry)
				mountUvBrushing(session, settings, BrushKind.Relax, surface)
				pressIn(LEFT_AREA, uvRigScreenOf(110f, 110f))
				mainClock.advanceTimeBy(2000L)
				releaseIn(LEFT_AREA)

				assertPoints(layout.toList(), texelsOf(session, UV_RIG_QUAD, uvRigPageFrame()), "over $surfaceName")
			}
		}
	}

	/** Each row of the strip gives what a stroke painted with that setting gives, in the same step, and one undo takes it back. */
	@Test
	fun eachRowOfTheStripGivesWhatAStrokePaintedThatWayGives() {
		val changes =
			listOf(
				Triple(BrushParameterKeys.SIZE, 60f, painted.copy(size = 60f)),
				Triple(BrushParameterKeys.STRENGTH, 0.4f, painted.copy(strength = 0.4f)),
				Triple(BrushParameterKeys.FALLOFF, ProportionalFalloff.Sharp.choiceKey, painted.copy(falloff = ProportionalFalloff.Sharp)),
			)
		val onPageAlone = Triple(BrushParameterKeys.CONNECTED_ONLY, true, painted.copy(connectedOnly = true))
		val methods = (RelaxMethod.entries - painted.relaxMethod).map { method -> Triple(BrushParameterKeys.RELAX_METHOD, method.choiceKey, painted.copy(relaxMethod = method)) }

		for ((surfaceName, surface) in surfaces) {
			for (brush in BrushKind.entries) {
				runComposeUiTest {
					val session = gridSession()
					val fixture = mountUvBrushing(session, painted, brush, surface)
					val frame = fixture.frameOf(surface)
					val points = { surface.shown.flatMap { drawableId -> texelsOf(session, drawableId, frame) } }
					val stroke = { dragIn(LEFT_AREA, besideTheQuad, listOf(besideTheQuad + path[2])) }
					val before = surface.shown.map { drawableId -> meshIn(session, drawableId) }
					// The layer shows one mesh, so there is nothing a stroke could be kept off.
					val rows = changes + listOfNotNull(onPageAlone.takeIf { surface.shown.size > 1 }) + if (brush.hasRelaxMethods) methods else emptyList()

					for ((key, value, settings) in rows) {
						val name = "$brush over $surfaceName, $key $value"
						stroke()
						val asPainted = points()
						val steps = stepsOf(session)
						session.setRow(key, value)
						waitForIdle()
						val adjusted = points()
						assertNotEquals(asPainted, adjusted, "$name: fixture: the row matters here")
						assertEquals(steps, stepsOf(session), "$name: the same step")
						session.undo()
						waitForIdle()
						assertEquals(before, surface.shown.map { drawableId -> meshIn(session, drawableId) }, "$name: one undo takes it all back")

						fixture.brushSettings.update(brush) { settings }
						stroke()
						assertPoints(points(), adjusted, name)
						session.undo()
						fixture.brushSettings.update(brush) { painted }
						waitForIdle()
					}
				}
			}
		}
	}

	/** With a brush armed a click selects nothing here, and the other UV editor works as it always does. */
	@Test
	fun anArmedBrushTakesTheClicksOfItsEditorAlone() =
		runComposeUiTest {
			val session = gridSession(listOf(UV_RIG_QUAD), listOf(MeshElement.Vertex(6)))
			mountUvBrushing(session)
			clickIn(LEFT_AREA, uvRigScreenOf(120f, 100f))
			clickIn(LEFT_AREA, Offset(20f, 280f))
			assertEquals(setOf<MeshElement>(MeshElement.Vertex(6)), session.meshSelection.value.elementsOf(UV_RIG_QUAD))

			clickIn(RIGHT_AREA, uvRigScreenOf(120f, 100f))
			assertEquals(setOf<MeshElement>(MeshElement.Vertex(2)), session.meshSelection.value.elementsOf(UV_RIG_QUAD))
			assertEquals(armed(BrushKind.Grab), session.armedBrush.value)
		}

	/** The ring shows in the brush's editor alone and grows with the wheel, which Shift leaves to the view. */
	@Test
	fun theRingShowsTheBrushAtThePointer() =
		runComposeUiTest {
			val fixture = mountUvBrushing(gridSession())
			val bare = captureArea(LEFT_AREA)
			moveIn(LEFT_AREA, listOf(UV_RIG_GESTURE_START))
			val shown = captureArea(LEFT_AREA)
			assertFalse(bare.contentEquals(shown), "nothing is drawn before the pointer is over the editor")
			assertContentEquals(bare, captureArea(RIGHT_AREA))

			shiftScrollIn(LEFT_AREA, -2f)
			assertEquals(painted.size, fixture.brushSettings[BrushKind.Grab].size)
			assertContentEquals(shown, captureArea(LEFT_AREA))

			scrollIn(LEFT_AREA, -2f)
			assertTrue(fixture.brushSettings[BrushKind.Grab].size > painted.size)
			assertFalse(shown.contentEquals(captureArea(LEFT_AREA)))
			scrollIn(LEFT_AREA, 2f)
			assertContentEquals(shown, captureArea(LEFT_AREA))

			fixture.session.clearBrush()
			waitForIdle()
			assertContentEquals(bare, captureArea(LEFT_AREA))
		}

	/** The history names a stroke over UVs by its brush, as it does in a viewport. */
	@Test
	fun theHistoryNamesTheBrush() =
		runComposeUiTest {
			val names = mapOf("grabBrush" to Res.string.history_brush_grab, "pushBrush" to Res.string.history_brush_push, "relaxBrush" to Res.string.history_brush_relax, "pinchBrush" to Res.string.history_brush_pinch)
			var named = emptyList<String>()
			var expected = emptyList<String>()
			setContent {
				named = names.keys.map { brush -> changeLabel("change.uv.$brush") }
				expected = names.values.map { name -> stringResource(name) }
			}
			waitForIdle()

			assertEquals(expected, named)
		}

	/** Relax held still goes on past the dab of its press. */
	@Test
	fun holdingStillGoesOn() {
		val movedBy =
			listOf(0L, 1000L).map { heldMillis ->
				var moved = 0f
				runComposeUiTest {
					val session = gridSession()
					mountUvBrushing(session, painted.copy(lockBorders = true), BrushKind.Relax)
					val before = texelsOf(session, UV_RIG_QUAD, uvRigPageFrame())
					pressIn(LEFT_AREA, UV_RIG_GESTURE_START)
					mainClock.advanceTimeBy(heldMillis)
					releaseIn(LEFT_AREA)
					moved = abs(texelsOf(session, UV_RIG_QUAD, uvRigPageFrame())[2 * MIDDLE_POINT] - before[2 * MIDDLE_POINT])
				}
				moved
			}

		assertTrue(movedBy[0] > 0f, "the press is a dab of its own")
		assertTrue(movedBy[1] > 1.5f * movedBy[0], "and more follow while it is held, got $movedBy")
	}
}