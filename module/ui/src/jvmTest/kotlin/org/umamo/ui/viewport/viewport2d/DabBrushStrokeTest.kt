package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.ArmedBrush
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.meshAfter
import org.umamo.edit.brush.nearestPiece
import org.umamo.edit.brush.unfinishedStep
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.screenToWorld
import org.umamo.ui.viewport.gizmo.scrollIn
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
	private val brushes = mapOf(BrushKind.Push to "pushBrush")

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
		val meshes = pressed.geometries.map { owner -> BrushMesh(owner.worldPosed, owner.topology) }
		val press = stroke.samples.first()
		val piece = if (stroke.connectedOnly) assertNotNull(nearestPiece(meshes, press.x, press.y)) else null
		val dabs = stroke.dabs()

		return meshes.withIndex().flatMap { (meshIndex, mesh) ->
			val isReached = piece == null || piece.meshIndex == meshIndex
			(if (isReached) stroke.meshAfter(brush, mesh, dabs + listOfNotNull(stroke.unfinishedStep(dabs)), piece) else mesh).positions.toList()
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

	/** A stroke resized partway lands as its whole path, whichever of its events were computed. */
	@Test
	fun whatLandsIsTheWholePath() {
		for (brush in brushes.keys) {
			for (edited in EVERY_BRUSHED_OWNERS) {
				for (computed in Computed.entries) {
					for (connectedOnly in listOf(false, true)) {
						runComposeUiTest {
							val name = "$brush over ${edited.name}, $computed, connected $connectedOnly"
							val fixture = mountBrushing(edited.session(), painted.copy(connectedOnly = connectedOnly), brush = brush)
							val session = fixture.session
							val pressed = captureEditGeometry(session)

							pressIn(LEFT_AREA, edited.press)
							moveIn(LEFT_AREA, listOf(edited.press + path[0]))

							if (computed != Computed.EachEvent) {
								fixture.driveDispatcher.hold()
							}

							moveIn(LEFT_AREA, listOf(edited.press + path[1], edited.press + path[2]))
							scrollIn(LEFT_AREA, -1f)
							val largerSize = fixture.brushSettings[brush].size
							assertTrue(largerSize > painted.size, "$name: fixture: the wheel resizes")
							moveIn(LEFT_AREA, listOf(edited.press + path[3]))

							if (computed == Computed.WithSomeSkipped) {
								assertEquals(1, fixture.driveDispatcher.queuedCount, "$name: fixture: one drive is in flight and the rest wait")
								fixture.driveDispatcher.release()
								waitForIdle()
							}

							moveIn(LEFT_AREA, listOf(edited.press + path[4]))
							releaseIn(LEFT_AREA)

							val samples =
								listOf(sampleAt(edited.press, painted.size)) +
									path.take(3).map { step -> sampleAt(edited.press + step, painted.size) } +
									path.drop(2).map { step -> sampleAt(edited.press + step, largerSize) }
							val expected = atOnce(brush, pressed, BrushStroke(samples, painted.strength, painted.falloff, connectedOnly))
							assertNotEquals(pressed.geometries.flatMap { owner -> owner.worldPosed.toList() }, expected, "$name: fixture: the stroke moves something")
							assertPoints(expected, worldPointsOf(session), name)

							if (computed == Computed.AtTheRelease) {
								val pushes = fixture.service.pushedModels.size
								fixture.driveDispatcher.release()
								waitForIdle()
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

	/** A stroke that reaches nothing, a click with Push, and a stroke without strength record no step. */
	@Test
	fun aStrokeThatChangesNothingRecordsNoStep() {
		val strokes =
			listOf<Triple<String, BrushSettings, ComposeUiTest.(BrushedOwners) -> Unit>>(
				Triple("over nothing", painted.copy(size = 10f)) { edited -> dragIn(LEFT_AREA, edited.press, listOf(edited.press + Offset(4f, 4f))) },
				Triple("a click", painted) { edited -> clickIn(LEFT_AREA, edited.press) },
				Triple("no strength", painted.copy(strength = 0f)) { edited -> dragIn(LEFT_AREA, edited.press, path.map { step -> edited.press + step }) },
			)

		for (edited in EVERY_BRUSHED_OWNERS) {
			for ((stroke, settings, paint) in strokes) {
				runComposeUiTest {
					val name = "$stroke over ${edited.name}"
					val session = mountBrushing(edited.session(), settings, brush = BrushKind.Push).session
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
		for (brush in brushes.keys) {
			for (edited in EVERY_BRUSHED_OWNERS) {
				runComposeUiTest {
					val name = "$brush over ${edited.name}"
					val session = mountBrushing(edited.session(), painted, brush = brush).session
					val end = edited.press + path[1]
					val stroke = BrushStroke(listOf(sampleAt(edited.press, painted.size), sampleAt(end, painted.size)), painted.strength, painted.falloff)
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