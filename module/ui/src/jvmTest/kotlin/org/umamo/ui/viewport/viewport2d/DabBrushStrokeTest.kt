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
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.RelaxMethod
import org.umamo.edit.brush.meshAfter
import org.umamo.edit.brush.nearestPiece
import org.umamo.edit.brush.unfinishedStep
import org.umamo.edit.hasRelaxMethods
import org.umamo.edit.worksInPlace
import org.umamo.render.DecodedImage
import org.umamo.render.PuppetTextures
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.gizmoAreaTag
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.screenToWorld
import org.umamo.ui.viewport.gizmo.scrollIn
import org.umamo.ui.viewport.gizmo.withKeyHeld
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Strokes of the brushes that build up dab by dab, over every kind of owner a brush works on
 * ([EVERY_BRUSHED_OWNERS]): what lands is the whole path, however few of its events were computed on the way.
 */
@OptIn(ExperimentalTestApi::class)
class DabBrushStrokeTest {
	private val painted = BrushSettings(size = 80f, strength = 0.8f, falloff = ProportionalFalloff.Smooth)

	/** The brushes, with the last part of their history keys. */
	private val brushes = mapOf(BrushKind.Push to "pushBrush", BrushKind.Relax to "relaxBrush", BrushKind.Pinch to "pinchBrush")

	/** The brushes with every method each of them has. */
	private val brushesAndMethods = brushes.keys.flatMap { brush -> (if (brush.hasRelaxMethods) RelaxMethod.entries else listOf(RelaxMethod.Laplacian)).map { method -> brush to method } }

	private val brushesInPlace = brushes.keys.filter { brush -> brush.worksInPlace }

	/** Where a stroke goes after its press, from there. */
	private val path = listOf(Offset(-10f, 14f), Offset(-40f, 30f), Offset(-60f, 10f), Offset(-20f, 50f), Offset(15f, 71f))

	/** When the drives of a stroke are computed. */
	private enum class Computed {
		/** As each event arrives. */
		EachEvent,

		/** With the worker busy partway, so the events in between are skipped. */
		WithSomeSkipped,

		/** With the worker still busy when the button is released. */
		AtTheRelease,
	}

	/** The points of every owner in world space, where the session edits them. */
	private fun worldPointsOf(session: EditorSession): List<Float> = captureEditGeometry(session).geometries.flatMap { owner -> owner.worldPosed.toList() }

	/** What [brush]'s math alone makes of the [pressed] owners when a stroke is run at once. */
	private fun atOnce(brush: BrushKind, pressed: EditGeometryCapture, stroke: BrushStroke): List<Float> {
		val meshes = brushMeshesOf(pressed)
		val press = stroke.samples.first()
		val piece = if (stroke.connectedOnly) assertNotNull(nearestPiece(meshes, press.x, press.y)) else null
		val dabs = stroke.dabs()
		val unfinished = if (brush.worksInPlace) null else stroke.unfinishedStep(dabs)

		return meshes.withIndex().flatMap { (meshIndex, mesh) ->
			val isReached = piece == null || piece.meshIndex == meshIndex
			(if (isReached) stroke.meshAfter(brush, mesh, dabs + listOfNotNull(unfinished), piece) else mesh).positions.toList()
		}
	}

	/** The sample recorded for a pointer at [position] with a brush of [size] pixels. */
	private fun sampleAt(position: Offset, size: Float): BrushSample = screenToWorld(position.x, position.y, RIG_CAMERA, RIG_AREA_SIZE).let { (worldX, worldZ) -> BrushSample(worldX, worldZ, size / RIG_CAMERA.zoom) }

	/** Asserts that two sets of points agree. */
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

	/** Whether a stroke's preview is on screen. */
	private fun GizmoOverlayFixture.isShowingAStroke(): Boolean = livePreview.restByDrawable != null || livePreview.latticeWorldByDeformer != null || livePreview.latticeFormsByDeformer != null

	/** A stroke resized partway lands as its whole path, whichever of its events were computed. */
	@Test
	fun whatLandsIsTheWholePath() {
		for ((brush, method) in brushesAndMethods) {
			for (edited in EVERY_BRUSHED_OWNERS) {
				for (computed in Computed.entries) {
					for (connectedOnly in listOf(false, true)) {
						runComposeUiTest {
							val name = "$brush over ${edited.name}, $method, $computed, connected $connectedOnly"
							val fixture = mountBrushing(edited.session(), painted.copy(connectedOnly = connectedOnly, relaxMethod = method), brush = brush)
							val session = fixture.session
							val pressed = captureEditGeometry(session)
							// With the clock stopped, a brush that works in place puts down no dabs for the time the case takes.
							mainClock.autoAdvance = false

							pressIn(LEFT_AREA, edited.press)
							moveIn(LEFT_AREA, listOf(edited.press + path[0]))
							letTheWorkerRun()
							assertTrue(fixture.isShowingAStroke(), "$name: fixture: the first event is computed")

							if (computed != Computed.EachEvent) {
								fixture.driveDispatcher.hold()
							}

							for (step in path.subList(1, 3)) {
								moveIn(LEFT_AREA, listOf(edited.press + step))
								letTheWorkerRun()
							}

							scrollIn(LEFT_AREA, -1f)
							letTheWorkerRun()
							val largerSize = fixture.brushSettings[brush].size
							assertTrue(largerSize > painted.size, "$name: fixture: the wheel resizes")
							moveIn(LEFT_AREA, listOf(edited.press + path[3]))
							letTheWorkerRun()

							if (computed == Computed.WithSomeSkipped) {
								assertEquals(1, fixture.driveDispatcher.queuedCount, "$name: fixture: one drive is in flight and the rest wait")
								fixture.driveDispatcher.release()
								letTheWorkerRun()
							}

							moveIn(LEFT_AREA, listOf(edited.press + path[4]))
							releaseIn(LEFT_AREA)

							val samples =
								listOf(sampleAt(edited.press, painted.size)) +
									path.take(3).map { step -> sampleAt(edited.press + step, painted.size) } +
									path.drop(2).map { step -> sampleAt(edited.press + step, largerSize) }
							val expected = atOnce(brush, pressed, BrushStroke(samples, painted.strength, painted.falloff, connectedOnly, relaxMethod = method))
							assertNotEquals(pressed.geometries.flatMap { owner -> owner.worldPosed.toList() }, expected, "$name: fixture: the stroke moves something")
							assertPoints(expected, worldPointsOf(session), name)

							if (computed == Computed.AtTheRelease) {
								val pushes = fixture.service.pushedModels.size
								fixture.driveDispatcher.release()
								letTheWorkerRun()
								assertEquals(pushes, fixture.service.pushedModels.size, "$name: the late drive shows nothing")
								assertPoints(expected, worldPointsOf(session), "$name, after the late drive")
							}
						}
					}
				}
			}
		}
	}

	/** The mesh on screen just before the release is the one that is committed. */
	@Test
	fun whatIsShownIsWhatLands() {
		for (brush in brushes.keys) {
			runComposeUiTest {
				val edited = EVERY_BRUSHED_OWNERS.first()
				val fixture = mountBrushing(edited.session(), painted, brush = brush)
				val session = fixture.session
				val before = rigPositionsOf(session, RIG_QUAD)
				pressIn(LEFT_AREA, edited.press)
				moveIn(LEFT_AREA, path.map { step -> edited.press + step })
				assertEquals(before, rigPositionsOf(session, RIG_QUAD), "$brush: nothing is committed while the stroke is held")
				val shown = fixture.service.pushedModels.last().drawables.first { drawable -> drawable.id == RIG_QUAD }.mesh!!.positions.toList()
				releaseIn(LEFT_AREA)

				assertNotEquals(before, shown, "$brush: fixture: the stroke shows")
				assertEquals(shown, rigPositionsOf(session, RIG_QUAD), "$brush")
				assertSame(session.model.value, fixture.service.pushedModels.last(), "$brush: the renderer is on the committed model")
				assertNull(fixture.livePreview.restByDrawable, "$brush")
			}
		}
	}

	/** A stroke is one step named for its brush, and one undo takes it all back. */
	@Test
	fun aStrokeIsOneStep() {
		for ((brush, key) in brushes) {
			for ((edited, owner) in EVERY_BRUSHED_OWNERS.zip(listOf("mesh", "lattice", "pose"))) {
				runComposeUiTest {
					val name = "$brush over ${edited.name}"
					val session = mountBrushing(edited.session(), painted, brush = brush).session
					val before = edited.points(session)
					val stepsBefore = session.historyView.value.steps.size
					dragIn(LEFT_AREA, edited.press, path.map { step -> edited.press + step })

					assertNotEquals(before, edited.points(session), "$name: fixture: the stroke moves something")
					assertEquals(stepsBefore + 1, session.historyView.value.steps.size, name)
					assertEquals("change.$owner.$key", session.historyView.value.steps.last().labelKey, name)

					session.undo()
					waitForIdle()
					assertPoints(before, edited.points(session), "$name: undo")
				}
			}
		}
	}

	/** Pushing out and back does not undo itself, so it is a step, where Grab's result only depends on the ends. */
	@Test
	fun aPushBackToItsStartIsAStep() =
		runComposeUiTest {
			val edited = EVERY_BRUSHED_OWNERS.first()
			val session = mountBrushing(edited.session(), painted, brush = BrushKind.Push).session
			val before = edited.points(session)
			val stepsBefore = session.historyView.value.steps.size
			dragIn(LEFT_AREA, edited.press, listOf(edited.press + Offset(0f, 60f), edited.press))

			assertNotEquals(before, edited.points(session))
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		}

	/** A stroke that reaches nothing, a stroke without strength, and a click with a brush that carries points record no step. */
	@Test
	fun aStrokeThatChangesNothingRecordsNoStep() {
		val strokes =
			listOf<Triple<String, BrushSettings, ComposeUiTest.(BrushedOwners) -> Unit>>(
				Triple("over nothing", painted.copy(size = 10f)) { edited -> dragIn(LEFT_AREA, edited.press, listOf(edited.press + Offset(4f, 4f))) },
				Triple("no strength", painted.copy(strength = 0f)) { edited -> dragIn(LEFT_AREA, edited.press, path.map { step -> edited.press + step }) },
			)
		val click = Triple<String, BrushSettings, ComposeUiTest.(BrushedOwners) -> Unit>("a click", painted) { edited -> clickIn(LEFT_AREA, edited.press) }
		val strokesByBrush = brushes.keys.flatMap { brush -> (if (brush.worksInPlace) strokes else strokes + click).map { stroke -> brush to stroke } }

		for (edited in EVERY_BRUSHED_OWNERS) {
			for ((brush, case) in strokesByBrush) {
				val (stroke, settings, paint) = case
				runComposeUiTest {
					val name = "$brush, $stroke over ${edited.name}"
					val session = mountBrushing(edited.session(), settings, brush = brush).session
					val modelBefore = session.model.value
					val pendingBefore = session.pendingDeformerForms.value
					val stepsBefore = session.historyView.value.steps.size
					paint(edited)

					assertSame(modelBefore, session.model.value, name)
					assertEquals(pendingBefore, session.pendingDeformerForms.value, name)
					assertEquals(stepsBefore, session.historyView.value.steps.size, name)
					assertNull(session.adjustableOperation.value, name)
					assertTrue(session.isQuiescent, "$name: the stroke is over")
				}
			}
		}
	}

	/** A click with Relax or Pinch is one dab, shown at the press and landed as a step at the release. */
	@Test
	fun aClickWithABrushThatWorksInPlaceIsOneDab() {
		for ((brush, edited) in brushesInPlace.flatMap { brush -> EVERY_BRUSHED_OWNERS.map { edited -> brush to edited } }) {
			runComposeUiTest {
				val name = "$brush over ${edited.name}"
				val fixture = mountBrushing(edited.session(), painted, brush = brush)
				val session = fixture.session
				val pressed = captureEditGeometry(session)
				val stepsBefore = session.historyView.value.steps.size
				pressIn(LEFT_AREA, edited.press)
				assertTrue(fixture.isShowingAStroke(), "$name: the press shows it")
				releaseIn(LEFT_AREA)

				assertPoints(atOnce(brush, pressed, heldStroke(edited.press, heldCount = 0)), worldPointsOf(session), name)
				assertEquals(stepsBefore + 1, session.historyView.value.steps.size, name)
			}
		}
	}

	/** A stroke pressed at [position] and held there for [heldCount] dabs more. */
	private fun heldStroke(position: Offset, heldCount: Int): BrushStroke {
		val press = sampleAt(position, painted.size)

		return BrushStroke(listOf(press) + List(heldCount) { press.copy(isHeld = true) }, painted.strength, painted.falloff)
	}

	/** How many held dabs of [brush] at [position] make [landed] of the [pressed] owners, of up to forty. */
	private fun heldCountsThatGive(brush: BrushKind, landed: List<Float>, pressed: EditGeometryCapture, position: Offset): List<Int> =
		(0..40).filter { heldCount -> atOnce(brush, pressed, heldStroke(position, heldCount)).zip(landed).all { (expected, actual) -> abs(expected - actual) <= 1e-4f } }

	/** Held where it was pressed, Relax or Pinch puts down a dab every 50 ms, and none after the release or once the stroke is dropped. */
	@Test
	fun holdingStillGoesOn() {
		for ((brush, edited) in brushesInPlace.flatMap { brush -> EVERY_BRUSHED_OWNERS.map { edited -> brush to edited } }) {
			runComposeUiTest {
				val name = "$brush over ${edited.name}"
				val session = mountBrushing(edited.session(), painted, brush = brush).session
				val pressed = captureEditGeometry(session)
				pressIn(LEFT_AREA, edited.press)
				mainClock.advanceTimeBy(1000L)
				releaseIn(LEFT_AREA)

				val landed = worldPointsOf(session)
				val heldCounts = heldCountsThatGive(brush, landed, pressed, edited.press)
				assertTrue(heldCounts.isNotEmpty() && heldCounts.all { heldCount -> heldCount in 17..21 }, "$name: a second is about nineteen dabs more, got $heldCounts")

				val steps = session.historyView.value.steps.size
				mainClock.advanceTimeBy(1000L)
				waitForIdle()
				assertEquals(landed, worldPointsOf(session), "$name: after the release")

				pressIn(LEFT_AREA, edited.press)
				mainClock.advanceTimeBy(300L)
				session.requestMeshGestureCancel()
				waitForIdle()
				mainClock.advanceTimeBy(300L)
				releaseIn(LEFT_AREA)
				assertEquals(landed, worldPointsOf(session), "$name: a dropped stroke")
				assertEquals(steps, session.historyView.value.steps.size, "$name: a dropped stroke")
			}
		}
	}

	/** Grab and Push carry points along with the pointer, so nothing happens while it rests. */
	@Test
	fun holdingStillWithGrabAndPushDoesNothing() {
		for (brush in listOf(BrushKind.Grab, BrushKind.Push)) {
			runComposeUiTest {
				val edited = EVERY_BRUSHED_OWNERS.first()
				val fixture = mountBrushing(edited.session(), painted, brush = brush)
				pressIn(LEFT_AREA, edited.press)
				moveIn(LEFT_AREA, listOf(edited.press + path[0], edited.press + path[1]))
				val shown = fixture.service.pushedModels.last()
				val pushes = fixture.service.pushedModels.size
				mainClock.advanceTimeBy(1000L)
				waitForIdle()

				assertEquals(pushes, fixture.service.pushedModels.size, "$brush")
				assertSame(shown, fixture.service.pushedModels.last(), "$brush")
			}
		}
	}

	/** A new size counts from where the stroke goes next, so turning the wheel over a held stroke puts nothing down by itself. */
	@Test
	fun aNewSizeWhileHeldIsNoDab() =
		runComposeUiTest {
			val edited = EVERY_BRUSHED_OWNERS.first()
			val fixture = mountBrushing(edited.session(), painted, brush = BrushKind.Relax)
			val pressed = captureEditGeometry(fixture.session)
			pressIn(LEFT_AREA, edited.press)
			// Right after a held dab, so the next one is not due before the release.
			mainClock.advanceTimeBy(190L)
			mainClock.autoAdvance = false
			onNodeWithTag(gizmoAreaTag(LEFT_AREA)).performMouseInput {
				scroll(-1f)
				release()
			}
			waitForIdle()
			assertTrue(fixture.brushSettings[BrushKind.Relax].size > painted.size, "fixture: the wheel resizes")

			val heldCounts = heldCountsThatGive(BrushKind.Relax, worldPointsOf(fixture.session), pressed, edited.press)
			assertTrue(heldCounts.isNotEmpty() && heldCounts.all { heldCount -> heldCount in 2..4 }, "only dabs of the size before the wheel, got $heldCounts")
		}

	/** The primary key at the press inverts a Pinch stroke to its release, and pressed or let go partway it changes nothing. */
	@Test
	fun thePrimaryKeyAtThePressInvertsPinch() {
		val holdings = listOf(Triple("held throughout", true, true), Triple("let go partway", true, false), Triple("pressed partway", false, true), Triple("not held", false, false))

		for (edited in EVERY_BRUSHED_OWNERS) {
			for ((holding, isHeldFirst, isHeldLast) in holdings) {
				runComposeUiTest {
					val name = "$holding over ${edited.name}"
					val session = mountBrushing(edited.session(), painted, brush = BrushKind.Pinch).session
					val pressed = captureEditGeometry(session)
					mainClock.autoAdvance = false
					val stops = listOf(edited.press) + path.take(2).map { step -> edited.press + step }
					val heldIf = { isHeld: Boolean, action: () -> Unit -> if (isHeld) withKeyHeld(LEFT_AREA, primaryKey, action) else action() }
					heldIf(isHeldFirst) {
						pressIn(LEFT_AREA, stops[0])
						moveIn(LEFT_AREA, listOf(stops[1]))
					}
					heldIf(isHeldLast) {
						moveIn(LEFT_AREA, listOf(stops[2]))
						releaseIn(LEFT_AREA)
					}

					val stroke = BrushStroke(stops.map { stop -> sampleAt(stop, painted.size) }, painted.strength, painted.falloff, isInverted = isHeldFirst)
					assertNotEquals(atOnce(BrushKind.Pinch, pressed, stroke), atOnce(BrushKind.Pinch, pressed, stroke.copy(isInverted = !isHeldFirst)), "$name: fixture: the direction matters")
					assertPoints(atOnce(BrushKind.Pinch, pressed, stroke), worldPointsOf(session), name)
				}
			}
		}
	}

	/** The primary key at the press makes no difference to a brush other than Pinch. */
	@Test
	fun thePrimaryKeyDoesNothingForTheOtherBrushes() {
		for (brush in BrushKind.entries - BrushKind.Pinch) {
			val landed =
				listOf(false, true).map { isHeld ->
					var points = emptyList<Float>()
					runComposeUiTest {
						val edited = EVERY_BRUSHED_OWNERS.first()
						val session = mountBrushing(edited.session(), painted, brush = brush).session
						mainClock.autoAdvance = false
						val drag = { dragIn(LEFT_AREA, edited.press, listOf(edited.press + path[1])) }

						if (isHeld) {
							withKeyHeld(LEFT_AREA, primaryKey, drag)
						} else {
							drag()
						}

						points = edited.points(session)
					}
					points
				}

			assertEquals(landed[0], landed[1], "$brush")
		}
	}

	/** Before a stroke, the primary key and the wheel still set Pinch's strength. */
	@Test
	fun theWheelStillSetsPinchsStrength() =
		runComposeUiTest {
			val fixture = mountBrushing(EVERY_BRUSHED_OWNERS.first().session(), painted, brush = BrushKind.Pinch)
			withKeyHeld(LEFT_AREA, primaryKey) { scrollIn(LEFT_AREA, 1f) }

			assertEquals(painted.strength - ViewportSettings.BRUSH_STRENGTH_STEP, fixture.brushSettings[BrushKind.Pinch].strength, 1e-4f)
			assertEquals(painted.size, fixture.brushSettings[BrushKind.Pinch].size)
		}

	/** With Lock Borders, what a stroke of Relax moves is inside the outline, which a mesh of four or three points has nothing of. */
	@Test
	fun lockBordersHoldsTheOutline() {
		for ((edited, movable) in EVERY_BRUSHED_OWNERS.zip(listOf(emptySet(), setOf(4, 13), setOf(4, 13)))) {
			runComposeUiTest {
				val session = mountBrushing(edited.session(), painted.copy(size = 300f, lockBorders = true), brush = BrushKind.Relax).session
				val before = edited.points(session).chunked(2)
				dragIn(LEFT_AREA, edited.press, path.map { step -> edited.press + step })
				val after = edited.points(session).chunked(2)

				assertEquals(movable, before.indices.filterTo(HashSet()) { pointIndex -> abs(before[pointIndex][0] - after[pointIndex][0]) + abs(before[pointIndex][1] - after[pointIndex][1]) > 1e-3f }, edited.name)
			}
		}
	}

	/** Held over art stretched in its middle, the Geometry method brings the middle back to where the UVs have it, whether the art is a layer or a page. */
	@Test
	fun geometryUndoesStretchingByTheUvs() {
		// Nine points of a 40 by 40 px layer, the middle one off center, on a page of 160 by 80 px.
		val layout = floatArrayOf(0f, 0f, 20f, 0f, 40f, 0f, 0f, 20f, 12f, 25f, 40f, 20f, 0f, 40f, 20f, 40f, 40f, 40f)
		val stretched = layout.copyOf().also { positions -> floatArrayOf(28f, 13f).copyInto(positions, 8) }
		val triangles = intArrayOf(0, 1, 4, 0, 4, 3, 1, 2, 5, 1, 5, 4, 3, 4, 7, 3, 7, 6, 4, 5, 8, 4, 8, 7)
		val uvsOver = { width: Float, height: Float -> FloatArray(18) { slot -> layout[slot] / if (slot % 2 == 0) width else height } }
		val tileId = AtlasTileId("art")
		val page = PuppetTextures(listOf(DecodedImage(ByteArray(0), 160, 80)), mapOf(RIG_QUAD.raw to 0), premultipliedAlpha = false)
		val arts =
			listOf(
				Triple("a layer", uvsOver(40f, 40f), PuppetAtlas(tiles = listOf(AtlasTile(tileId, "art", 40, 40)), storedUvsAddressPages = false) to null),
				Triple("a page", uvsOver(160f, 80f), PuppetAtlas.Empty to page),
			)

		for ((art, uvs, source) in arts) {
			val (atlas, textures) = source
			runComposeUiTest {
				val rig = gizmoRigModel()
				val model =
					rig.copy(
						atlas = atlas,
						drawables =
							rig.drawables.map { drawable ->
								if (drawable.id == RIG_QUAD) drawable.copy(mesh = DrawableMesh.withLocalEqualToCanvas(stretched, uvs, triangles), atlasTileId = if (atlas.isEmpty) null else tileId) else drawable
							},
					)
				val settings = BrushSettings(size = 300f, strength = 1f, falloff = ProportionalFalloff.Constant, lockBorders = true, relaxMethod = RelaxMethod.Geometry)
				val fixture = mountBrushing(gizmoEditSession(model = model), settings, brush = BrushKind.Relax)
				fixture.textures.value = textures
				waitForIdle()
				pressIn(LEFT_AREA, rigScreenOf(20f, -20f))
				mainClock.advanceTimeBy(2000L)
				releaseIn(LEFT_AREA)

				assertPoints(layout.toList(), rigPositionsOf(fixture.session, RIG_QUAD), art)
			}
		}
	}

	/** A canceled stroke leaves the points, the preview, and the history as they were, and the next one starts from there. */
	@Test
	fun aDroppedStrokeLeavesNothingBehind() {
		val endings =
			listOf<Pair<String, ComposeUiTest.(EditorSession, Offset) -> Unit>>(
				"a right-click" to { _, at ->
					pressIn(LEFT_AREA, at, MouseButton.Secondary)
					releaseIn(LEFT_AREA, MouseButton.Secondary)
				},
				"Escape" to { session, _ -> session.requestMeshGestureCancel() },
			)

		for (brush in brushes.keys) {
			for (edited in EVERY_BRUSHED_OWNERS) {
				for ((ending, end) in endings) {
					runComposeUiTest {
						val name = "$brush over ${edited.name}, $ending"
						val fixture = mountBrushing(edited.session(), painted, brush = brush)
						val session = fixture.session
						val pressed = captureEditGeometry(session)
						val before = edited.points(session)
						val stepsBefore = session.historyView.value.steps.size

						pressIn(LEFT_AREA, edited.press)
						moveIn(LEFT_AREA, path.map { step -> edited.press + step })
						assertTrue(session.brushStrokeRunning.value, "$name: fixture: the stroke is held")
						end(session, edited.press + path.last())
						waitForIdle()
						releaseIn(LEFT_AREA)

						assertEquals(before, edited.points(session), name)
						assertEquals(stepsBefore, session.historyView.value.steps.size, name)
						assertNull(fixture.livePreview.restByDrawable, name)
						assertNull(fixture.livePreview.latticeWorldByDeformer, name)
						assertNull(fixture.livePreview.latticeFormsByDeformer, name)
						assertFalse(session.brushStrokeRunning.value, name)
						assertEquals(ArmedBrush(brush, LEFT_AREA), session.armedBrush.value, name)

						val end = edited.press + path[1]
						dragIn(LEFT_AREA, edited.press, listOf(end))
						val samples = listOf(sampleAt(edited.press, painted.size), sampleAt(end, painted.size))
						assertPoints(atOnce(brush, pressed, BrushStroke(samples, painted.strength, painted.falloff)), worldPointsOf(session), "$name: the next stroke")
					}
				}
			}
		}
	}

	/** Two strokes in a row add up, each from what the one before it left. */
	@Test
	fun aSecondStrokeGoesOnFromTheFirst() {
		for ((brush, method) in brushesAndMethods) {
			for (edited in EVERY_BRUSHED_OWNERS) {
				runComposeUiTest {
					val name = "$brush over ${edited.name}, $method"
					val session = mountBrushing(edited.session(), painted.copy(relaxMethod = method), brush = brush).session
					val end = edited.press + path[1]
					val stroke = BrushStroke(listOf(sampleAt(edited.press, painted.size), sampleAt(end, painted.size)), painted.strength, painted.falloff, relaxMethod = method)
					dragIn(LEFT_AREA, edited.press, listOf(end))
					val afterTheFirst = captureEditGeometry(session)
					dragIn(LEFT_AREA, edited.press, listOf(end))

					assertPoints(atOnce(brush, afterTheFirst, stroke), worldPointsOf(session), name)
				}
			}
		}
	}

	/** With Selected Only, a stroke over the whole quad moves its one selected point. */
	@Test
	fun selectedOnlyHoldsTheOtherPoints() {
		for (brush in brushes.keys) {
			runComposeUiTest {
				val settings = BrushSettings(size = 200f, strength = 1f, falloff = ProportionalFalloff.Constant, selectedOnly = true)
				val session = mountBrushing(gizmoEditSession(elements = listOf(MeshElement.Vertex(1))), settings, brush = brush).session
				val before = rigPositionsOf(session, RIG_QUAD)
				val center = rigScreenOf(10f, -10f)
				dragIn(LEFT_AREA, center, listOf(center + Offset(20f, 0f)))
				val after = rigPositionsOf(session, RIG_QUAD)

				assertEquals(setOf(1), (0 until 4).filterTo(HashSet()) { pointIndex -> after[pointIndex * 2] != before[pointIndex * 2] || after[pointIndex * 2 + 1] != before[pointIndex * 2 + 1] }, "$brush")
			}
		}
	}
}