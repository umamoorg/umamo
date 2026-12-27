package org.umamo.ui.properties

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Pose
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.transform.MeshBounds
import org.umamo.render.eval.DeformerPlacement
import org.umamo.render.eval.deformerPlacement
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.defaultKeymap
import org.umamo.ui.kit.field.LocalScrubCancel
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.kit.field.formatDecimals
import org.umamo.ui.model.LiveParamsHandle
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalLiveParams
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.LocalPuppetRenderSync
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.transform.ShownPlacement
import org.umamo.ui.transform.drawableWorldTransform
import org.umamo.ui.viewport.LiveMeshPreview
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.LiveParamsAdapter
import org.umamo.ui.viewport.LocalLiveMeshPreview
import org.umamo.ui.viewport.uv.RecordingPuppetRenderSync
import org.umamo.ui.workspace.KeyableHover
import org.umamo.ui.workspace.LocalKeyableHover
import org.umamo.ui.workspace.operationstrip.LocalOperationStripArea
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The Object tab's Transform rows under real pointer input: a scrub reaches the renderer frame by frame and
 * the session once, at release; a locked Size scrub carries its partner field along; a warp's Position scrub
 * moves the whole warp; a drawable's and a warp's rows write only in Object mode at rest - posed, and in Edit and
 * Pose mode, they are inert, Edit mode showing the rig at rest; and a bone's rows also write in Edit mode, as a
 * rest, and in Pose mode, as a pose held unkeyed.  The Data tab's Envelope rows scrub through the same helper, and
 * show as an outline alone.
 *
 * Driven through a composition because each half lives somewhere different - the preview in the row's
 * scrub helper over the render-sync seam, the partner in the Size stack's own state, the pose and mode in
 * the session's flows - and only a real drag runs them in the order they meet.
 */
@OptIn(ExperimentalTestApi::class)
class TransformRowsScrubTest {
	private val drawableId = DrawableId("d")
	private val rotationId = DeformerId("rot")
	private val parameterId = ParameterId("Param")
	private val warpId = DeformerId("w")
	private val drawableTarget = SelectionTarget.Drawable(drawableId)
	private val rotationTarget = SelectionTarget.Deformer(rotationId)
	private val warpTarget = SelectionTarget.Deformer(warpId)
	private val spineId = DeformerId("spine")
	private val spineTarget = SelectionTarget.Deformer(spineId)

	/** At the parameter's maximum the square sits 100 right of rest, so a posed rig shows a shape rest does not. */
	private val posed: Pose = mapOf(parameterId to 1f)

	/**
	 * A 100 x 100 square centered on world (500, -500) at rest, keyed to move 100 right at the parameter's
	 * maximum, beside a rotation deformer for the Base Angle row, a 1 x 1 warp over canvas 100..200 (centered
	 * on world (150, -150)), keyed the same at every key, and a bone 50 long with its head on world (300, -300),
	 * turned 20 degrees at every key.
	 *
	 * @return PuppetModel The model.
	 */
	private fun model(): PuppetModel {
		val square = floatArrayOf(450f, 450f, 550f, 450f, 550f, 550f, 450f, 550f)
		val atRest = FloatArray(square.size)
		val movedRight = FloatArray(square.size) { componentIndex -> if (componentIndex % 2 == 0) 100f else 0f }

		return PuppetModel(
			parameters = listOf(Parameter(parameterId, "Param", min = -1f, max = 1f, default = 0f)),
			parts = emptyList(),
			deformers =
				listOf(
					Deformer.Rotation(id = rotationId, name = "rot", parent = null, partId = null, baseAngle = 15f, geometryGrid = null),
					Deformer.Rotation(
						id = spineId,
						name = "spine",
						parent = null,
						partId = null,
						baseAngle = 0f,
						length = 50f,
						geometryGrid =
							KeyformGrid(
								axes = listOf(KeyformAxis(parameterId, floatArrayOf(-1f, 1f))),
								cells = listOf(0, 1).map { keyIndex -> KeyformCell(intArrayOf(keyIndex), RotationPivotForm(300f, 300f, 20f, 1f)) },
							),
					),
					Deformer.Warp(
						id = warpId,
						name = "w",
						parent = null,
						partId = null,
						rows = 1,
						columns = 1,
						isQuadTransform = true,
						geometryGrid =
							KeyformGrid(
								axes = listOf(KeyformAxis(parameterId, floatArrayOf(-1f, 1f))),
								cells =
									listOf(-1, 1).mapIndexed { keyIndex, _ ->
										KeyformCell(intArrayOf(keyIndex), WarpLatticeForm(floatArrayOf(100f, 100f, 200f, 100f, 100f, 200f, 200f, 200f)))
									},
							),
					),
				),
			drawables =
				listOf(
					Drawable(
						id = drawableId,
						name = "d",
						parentDeformerId = null,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = DrawableMesh.withLocalEqualToCanvas(square, FloatArray(square.size), intArrayOf(0, 1, 2, 0, 2, 3)),
						geometryGrid =
							KeyformGrid(
								axes = listOf(KeyformAxis(parameterId, floatArrayOf(-1f, 0f, 1f))),
								cells =
									listOf(
										KeyformCell(intArrayOf(0), MeshDeltaForm(atRest.copyOf())),
										KeyformCell(intArrayOf(1), MeshDeltaForm(atRest.copyOf())),
										KeyformCell(intArrayOf(2), MeshDeltaForm(movedRight)),
									),
							),
					),
				),
			rootChildren = emptyList(),
			rootPartId = null,
		)
	}

	/**
	 * A session over [model] with [target] selected, as the Properties panel only shows it.
	 *
	 * @param SelectionTarget target The active item.
	 * @param Pose            pose   The rig's pose.
	 * @param PuppetModel     rig    The rig.
	 * @return EditorSession The session, in Object mode.
	 */
	private fun sessionSelecting(target: SelectionTarget, pose: Pose = emptyMap(), rig: PuppetModel = model()): EditorSession {
		val session = EditorSession(rig, initialPose = pose)
		session.setSelection(Selection(setOf(target), target))

		return session
	}

	/** A Position scrub moves the render with every frame, and only the release reaches the session - once. */
	@Test
	fun aPositionScrubPreviewsEachFrameAndCommitsOnceOnRelease() =
		runComposeUiTest {
			val session = sessionSelecting(drawableTarget)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, drawableTarget, renderSync)
			val before = session.model.value

			pressAndScrub(pointOfText(REST_POSITION_X))

			assertTrue(renderSync.previewed.isNotEmpty(), "the renderer has to see the scrub as it happens")
			assertSame(before, session.model.value, "a preview must never reach the session")
			assertEquals(0, renderSync.resyncs, "nothing hands the renderer back mid-drag")
			val lastFrame = worldBoundsOf(renderSync.previewed.last())
			assertTrue(lastFrame.centerX > 500f, "a rightward scrub moves the mesh right")

			releaseScrub()

			assertEquals(lastFrame.centerX, worldBoundsOf(session.model.value).centerX, 1e-3f, "the release lands what the last frame showed")
			assertEquals(1, renderSync.resyncs, "the release hands the renderer back to the session")
			assertEquals(STRIP_AREA, session.adjustableOperation.value?.areaId, "and registers the strip where the shell's routing says")
			runOnIdle { session.undo() }
			assertSame(before, session.model.value, "the whole drag is one undo step")
		}

	/** With the aspect locked, scrubbing one Size field moves the other while the drag is still held. */
	@Test
	fun aLockedSizeScrubCarriesItsPartnerAlong() =
		runComposeUiTest {
			val session = sessionSelecting(drawableTarget)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, drawableTarget, renderSync)
			onNodeWithContentDescription(LOCK_ASPECT).performClick()

			pressAndScrub(pointOfText(REST_SIZE, index = 0))

			val lastFrame = worldBoundsOf(renderSync.previewed.last())
			assertTrue(lastFrame.width > 100f, "a rightward scrub grows the width")
			assertEquals(lastFrame.width, lastFrame.height, 1e-3f, "the locked height scales with it")
			onAllNodesWithText(formatDecimals(lastFrame.width, 1)).assertCountEquals(2)
			onAllNodesWithText(REST_SIZE).assertCountEquals(0)

			releaseScrub()

			val committed = worldBoundsOf(session.model.value)
			assertEquals(lastFrame.width, committed.width, 1e-3f)
			assertEquals(lastFrame.height, committed.height, 1e-3f)
		}

	/** Unlocked, the partner holds still while the other field is scrubbed. */
	@Test
	fun anUnlockedSizeScrubLeavesItsPartnerAlone() =
		runComposeUiTest {
			val session = sessionSelecting(drawableTarget)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, drawableTarget, renderSync)

			pressAndScrub(pointOfText(REST_SIZE, index = 0))

			assertEquals(100f, worldBoundsOf(renderSync.previewed.last()).height, 1e-3f)
			onAllNodesWithText(REST_SIZE).assertCountEquals(1)
			releaseScrub()
		}

	/** Posed, the rows show the posed shape and are inert; Edit mode shows the rest shape and is inert too. */
	@Test
	fun editModeShowsTheRestShapeButOnlyObjectModeWrites() =
		runComposeUiTest {
			val session = sessionSelecting(drawableTarget, posed)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, drawableTarget, renderSync)
			val before = session.model.value

			pressAndScrub(pointOfText(POSED_POSITION_X))
			releaseScrub()
			assertTrue(renderSync.previewed.isEmpty(), "posed, the fields are inert")
			assertSame(before, session.model.value)

			runOnIdle { session.setMode(EditorMode.Edit) }
			waitForIdle()
			onNodeWithText(REST_POSITION_X).assertExists()

			pressAndScrub(pointOfText(REST_POSITION_X))
			releaseScrub()

			assertTrue(renderSync.previewed.isEmpty(), "Edit mode shapes interiors, so the rows do not write")
			assertSame(before, session.model.value)
			assertEquals(posed, session.pose.value, "the pinned pose is held as it is")
		}

	/**
	 * A warp's Position scrub moves the whole warp in the render as it goes, and commits once on release.  Each frame
	 * is the moved lattice shown in place of the warp's keys, never a model, so an unkeyed lattice the warp holds
	 * cannot hide it.
	 */
	@Test
	fun aWarpPositionScrubMovesTheWholeWarpAndCommitsOnce() =
		runComposeUiTest {
			val session = sessionSelecting(warpTarget)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, warpTarget, renderSync)
			val before = session.model.value

			pressAndScrub(pointOfText(WARP_POSITION_X))

			assertTrue(renderSync.posed.isNotEmpty(), "the renderer sees the scrub as it happens")
			assertTrue(renderSync.previewed.isEmpty(), "as the warp's lattice, with no model pushed")
			assertSame(before, session.model.value, "a preview never reaches the session")
			val lastFrame = warpCenterX(before, renderSync.posed.last())
			assertTrue(lastFrame > 150f, "a rightward scrub moves the warp right")

			releaseScrub()

			assertEquals(lastFrame, warpCenterX(session.model.value), 1e-3f, "the release lands what the last frame showed")
			assertEquals(STRIP_AREA, session.adjustableOperation.value?.areaId, "and registers the strip")
			assertEquals("change.object.move", session.historyView.value.steps.last().labelKey)
			runOnIdle { session.undo() }
			assertSame(before, session.model.value, "the whole drag is one undo step")
		}

	/** A warp's rows move it only in Object mode at rest: posed they are inert, and so they are in Edit mode. */
	@Test
	fun aWarpsRowsAreInertPosedAndInEditMode() =
		runComposeUiTest {
			val session = sessionSelecting(warpTarget, posed)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, warpTarget, renderSync)
			val before = session.model.value

			pressAndScrub(pointOfText(WARP_POSITION_X))
			releaseScrub()
			assertTrue(renderSync.previewed.isEmpty() && renderSync.posed.isEmpty(), "posed, the fields are inert")

			runOnIdle { session.setMode(EditorMode.Edit) }
			waitForIdle()
			pressAndScrub(pointOfText(WARP_POSITION_X))
			releaseScrub()
			assertTrue(renderSync.previewed.isEmpty() && renderSync.posed.isEmpty(), "Edit mode shapes a lattice without moving the art, so the rows do not move the warp")
			assertSame(before, session.model.value)
		}

	/** A warp the pose does not draw has no box: one note stands for the pair of rows, not one each. */
	@Test
	fun aWarpThePoseHidesShowsOneNoteForBothRows() =
		runComposeUiTest {
			// The range reaches past the warp's last key: a pose outside the range would clamp back onto that key.
			val widened = model().let { rig -> rig.copy(parameters = rig.parameters.map { parameter -> parameter.copy(max = 3f) }) }
			val session = sessionSelecting(warpTarget, mapOf(parameterId to 2f), widened)
			mountTransformRows(session, warpTarget, RecordingPuppetRenderSync())

			onAllNodesWithText(UNAVAILABLE_NOTE).assertCountEquals(1)
		}

	/** Pose mode poses the warp rather than moving it, so its rows are inert there as in Edit mode. */
	@Test
	fun aWarpsRowsAreInertInPoseMode() =
		runComposeUiTest {
			val session = sessionSelecting(warpTarget)
			runOnIdle { session.setMode(EditorMode.Pose) }
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, warpTarget, renderSync)
			val before = session.model.value

			pressAndScrub(pointOfText(WARP_POSITION_X))
			releaseScrub()

			assertTrue(renderSync.previewed.isEmpty() && renderSync.posed.isEmpty(), "Pose mode poses the warp, so the rows do not move it")
			assertSame(before, session.model.value)
		}

	/** A Base Angle scrub turns the deformer in the render as it goes, and commits once. */
	@Test
	fun aBaseAngleScrubPreviewsEachFrameAndCommitsOnce() =
		runComposeUiTest {
			val session = sessionSelecting(rotationTarget)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, rotationTarget, renderSync)
			val before = session.model.value

			pressAndScrub(pointOfText(BASE_ANGLE))

			val lastFrameAngle = baseAngleOf(renderSync.previewed.last())
			assertTrue(lastFrameAngle > 15f, "a rightward scrub turns the deformer")
			assertSame(before, session.model.value, "a preview must never reach the session")

			releaseScrub()

			assertEquals(lastFrameAngle, baseAngleOf(session.model.value))
			assertEquals(1, renderSync.resyncs)
			runOnIdle { session.undo() }
			assertSame(before, session.model.value, "the whole drag is one undo step")
		}

	/** A row that leaves the composition mid-drag cancels its scrub: the renderer goes back, nothing lands. */
	@Test
	fun unmountingMidScrubCancelsTheScrub() =
		runComposeUiTest {
			val session = sessionSelecting(drawableTarget)
			val renderSync = RecordingPuppetRenderSync()
			val mounted = mutableStateOf(true)
			mountTransformRows(session, drawableTarget, renderSync, mounted)
			val before = session.model.value

			pressAndScrub(pointOfText(REST_POSITION_X))
			assertTrue(renderSync.previewed.isNotEmpty(), "precondition: the scrub previewed")
			runOnIdle { mounted.value = false }
			waitForIdle()

			assertEquals(1, renderSync.resyncs, "the renderer goes back to the session exactly once")
			assertNull(renderSync.preview.value, "and is not left on the preview")
			releaseScrub()
			assertSame(before, session.model.value, "a drag taken from under its field lands nothing")
		}

	/** Cancelling through the shell's seam mid-drag resyncs, commits nothing, and the locked partner snaps back. */
	@Test
	fun cancellingThroughTheSeamRestoresBothSizeFields() =
		runComposeUiTest {
			val session = sessionSelecting(drawableTarget)
			val renderSync = RecordingPuppetRenderSync()
			val scrubCancel = ScrubCancelController()
			mountTransformRows(session, drawableTarget, renderSync, scrubCancel = scrubCancel)
			onNodeWithContentDescription(LOCK_ASPECT).performClick()
			val before = session.model.value

			pressAndScrub(pointOfText(REST_SIZE, index = 0))
			assertEquals(0, onAllNodesWithText(REST_SIZE).fetchSemanticsNodes().size, "precondition: both fields moved")
			val parked = scrubCancel.cancel
			assertNotNull(parked, "the scrub parks its cancel for Escape")
			runOnIdle { parked() }
			waitForIdle()

			onAllNodesWithText(REST_SIZE).assertCountEquals(2)
			assertEquals(1, renderSync.resyncs)
			assertNull(scrubCancel.cancel, "the slot is released with the scrub")
			releaseScrub()

			assertSame(before, session.model.value, "a cancelled scrub commits nothing")
			assertEquals(1, renderSync.resyncs, "and its release resyncs nothing more")
		}

	/** Leaving Object mode mid-drag disables the field; its preview goes and nothing lands. */
	@Test
	fun leavingObjectModeMidScrubDropsThePreview() =
		runComposeUiTest {
			val session = sessionSelecting(drawableTarget)
			val renderSync = RecordingPuppetRenderSync()
			val scrubCancel = ScrubCancelController()
			mountTransformRows(session, drawableTarget, renderSync, scrubCancel = scrubCancel)
			val before = session.model.value

			pressAndScrub(pointOfText(REST_POSITION_X))
			assertTrue(renderSync.previewed.isNotEmpty(), "precondition: the scrub previewed")
			runOnIdle { session.setMode(EditorMode.Edit) }
			waitForIdle()

			assertEquals(1, renderSync.resyncs, "the disabled field's preview must go")
			assertNull(scrubCancel.cancel, "and its cancel, or Escape would go on cancelling a scrub that ended")
			releaseScrub()
			assertSame(before, session.model.value, "a field disabled mid-drag commits nothing")
		}

	/** A typed entry commits without ever previewing, so it never resyncs over another surface's preview. */
	@Test
	fun aTypedEntryNeverTouchesTheRenderSync() =
		runComposeUiTest {
			val session = sessionSelecting(drawableTarget)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, drawableTarget, renderSync)

			clickAt(pointOfText(REST_POSITION_X))
			onNode(hasSetTextAction() and isFocused()).performTextReplacement("42")
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()

			assertEquals(42f, worldBoundsOf(session.model.value).centerX, 1e-3f, "the entry commits")
			assertTrue(renderSync.previewed.isEmpty())
			assertEquals(0, renderSync.resyncs)
		}

	/** A bone's Scale past what the field takes shows as it is, and opening the field and leaving it sets nothing. */
	@Test
	fun openingABonesScaleFieldAndLeavingItChangesNothing() =
		runComposeUiTest {
			val rig = model()
			val large =
				rig.copy(
					deformers =
						rig.deformers.map { deformer ->
							if (deformer is Deformer.Rotation && deformer.id == spineId) {
								deformer.copy(geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(300f, 300f, 20f, 200f)))))
							} else {
								deformer
							}
						},
				)
			val session = sessionSelecting(spineTarget, rig = large)
			mountTransformRows(session, spineTarget, RecordingPuppetRenderSync())
			val before = session.model.value
			val steps = session.historyView.value.steps.size

			clickAt(pointOfText(formatDecimals(200f, 2)))
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()

			assertSame(before, session.model.value)
			assertTrue(session.pendingDeformerForms.value.pivots.isEmpty())
			assertEquals(steps, session.historyView.value.steps.size)
		}

	/** A posed bone's Angle scrub shows the pivot at the pose with each frame, and holds it unkeyed once on release. */
	@Test
	fun aPosedBonesAngleScrubPreviewsThePivotAndHoldsItOnce() =
		runComposeUiTest {
			val session = sessionSelecting(spineTarget)
			session.togglePoseMode()
			assertEquals(EditorMode.Pose, session.mode.value)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, spineTarget, renderSync)
			val before = session.model.value

			pressAndScrub(pointOfText(SPINE_ANGLE))

			assertTrue(renderSync.posed.isNotEmpty(), "the renderer sees the pivot as the scrub goes")
			assertTrue(renderSync.previewed.isEmpty(), "and no model: a pose is not an edit of the document")
			assertTrue(session.pendingDeformerForms.value.isEmpty, "a preview never reaches the session")
			val lastFrame = assertNotNull(renderSync.posed.last().pivots[spineId])
			assertTrue(lastFrame.angle > 20f, "a rightward scrub raises the angle")

			releaseScrub()

			val held = assertNotNull(session.pendingDeformerForms.value.pivots[spineId], "the bone holds the pose unkeyed")
			assertEquals(lastFrame.angle, held.angle, 1e-3f, "the release holds what the last frame showed")
			assertSame(before, session.model.value)
			assertEquals("change.pose.bone.rotate", session.historyView.value.steps.last().labelKey)
			assertEquals(1, renderSync.resyncs, "and hands the renderer back to the session")
			runOnIdle { session.undo() }
			assertTrue(session.pendingDeformerForms.value.isEmpty, "the whole drag is one undo step")
		}

	/**
	 * In the app a posed bone's rows read the pivot a scrub previews, so the scrubbed field's own number moves under
	 * it with every frame.  The scrub still measures from where it began: it holds the angle a scrub with no such
	 * echo holds.
	 */
	@Test
	fun aPosedBonesScrubIsNotMovedByItsOwnPreview() {
		val held = ArrayList<Float>()

		for (echoes in listOf(false, true)) {
			runComposeUiTest {
				val session = sessionSelecting(spineTarget)
				session.togglePoseMode()
				val liveParams = LiveParams(session.pose.value)
				val renderSync = RecordingPuppetRenderSync(onPose = { forms -> liveParams.formPreview = forms ?: DeformerFormOverrides.Empty })
				mountTransformRows(session, spineTarget, renderSync, liveParams = liveParams.takeIf { echoes }?.let { echoed -> LiveParamsAdapter(echoed, session) })

				pressAndScrub(pointOfText(SPINE_ANGLE))

				if (echoes) {
					onAllNodesWithText(SPINE_ANGLE).assertCountEquals(0)
				}

				releaseScrub()
				held.add(assertNotNull(session.pendingDeformerForms.value.pivots[spineId]).angle)
			}
		}

		assertTrue(held[0] > 20f, "precondition: the scrub turned the bone")
		assertEquals(held[0], held[1], 1e-3f, "the rows showing the preview changes nothing about where the scrub lands")
	}

	/** An Edit-mode Tail scrub moves the cage alone, and the release rests the tail there once with the head kept. */
	@Test
	fun anEditModeTailScrubMovesTheCageAndLandsTheRestOnce() =
		runComposeUiTest {
			val session = sessionSelecting(spineTarget)
			session.setMode(EditorMode.Edit)
			assertEquals(EditorMode.Edit, session.mode.value)
			val renderSync = RecordingPuppetRenderSync()
			val livePreview = LiveMeshPreview()
			mountTransformRows(session, spineTarget, renderSync, livePreview = livePreview)
			val before = session.model.value
			val rest = spinePlacement(before)

			pressAndScrub(pointOfText(formatDecimals(rest.worldTailX, 1)))

			val cage = assertNotNull(livePreview.boneWorldByDeformer?.get(spineId), "the cage shows the tail moving")
			assertTrue(cage[2] > rest.worldTailX, "a rightward scrub moves the tail right")
			assertTrue(renderSync.previewed.isEmpty() && renderSync.posed.isEmpty(), "and nothing else moves: editing a rest holds the art")
			assertSame(before, session.model.value, "a preview never reaches the session")

			releaseScrub()

			val landed = spinePlacement(session.model.value)
			assertEquals(cage[2], landed.worldTailX, 1e-2f, "the release rests the tail where the last frame showed it")
			assertEquals(rest.worldPivotX, landed.worldPivotX, 1e-3f, "with the head where it was")
			assertNull(livePreview.boneWorldByDeformer, "and the cage is back on what is committed")
			assertEquals("change.bone.move", session.historyView.value.steps.last().labelKey)
			runOnIdle { session.undo() }
			assertSame(before, session.model.value, "the whole drag is one undo step")
		}

	/**
	 * An Object-mode Head scrub moves the whole bone in the render as it goes, commits once, and registers the strip.
	 * Each frame is the moved bone's pivot shown in place of its keys, never a model, so an unkeyed pose the bone holds
	 * cannot hide it.
	 */
	@Test
	fun anObjectModeHeadScrubMovesTheWholeBoneAndCommitsOnce() =
		runComposeUiTest {
			val session = sessionSelecting(spineTarget)
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, spineTarget, renderSync)
			val before = session.model.value

			pressAndScrub(pointOfText(SPINE_HEAD_X))

			assertTrue(renderSync.posed.isNotEmpty(), "the renderer sees the scrub as it happens")
			assertTrue(renderSync.previewed.isEmpty(), "as the bone's pivot, with no model pushed")
			assertSame(before, session.model.value, "a preview never reaches the session")
			val lastFrame = spinePlacement(before, renderSync.posed.last()).worldPivotX
			assertTrue(lastFrame > 300f, "a rightward scrub moves the bone right")

			releaseScrub()

			assertEquals(lastFrame, spinePlacement(session.model.value).worldPivotX, 1e-3f, "the release lands what the last frame showed")
			assertEquals(STRIP_AREA, session.adjustableOperation.value?.areaId, "and registers the strip")
			assertEquals("change.object.move", session.historyView.value.steps.last().labelKey)
			runOnIdle { session.undo() }
			assertSame(before, session.model.value, "the whole drag is one undo step")
		}

	/**
	 * A bone that holds an unkeyed pose of its own, moved by its Head row in Object mode: the scrub's frames lie over the
	 * held pose, and the release lands where the last one showed the bone and gives the pose up.
	 */
	@Test
	fun anObjectModeHeadScrubShowsOverThePoseTheBoneHolds() =
		runComposeUiTest {
			val session = sessionSelecting(spineTarget)
			session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(spineId), MeshOperatorKind.Rotate), DeformerFormOverrides(pivots = mapOf(spineId to RotationPivotForm(300f, 300f, 65f, 1f))))
			val held = session.pendingDeformerForms.value
			assertTrue(held.pivots.containsKey(spineId), "precondition: the bone holds an unkeyed pose")
			val renderSync = RecordingPuppetRenderSync()
			mountTransformRows(session, spineTarget, renderSync)
			val before = session.model.value

			pressAndScrub(pointOfText(SPINE_HEAD_X))

			val lastFrame = spinePlacement(before, held + assertNotNull(renderSync.posed.lastOrNull(), "the scrub shows as a pivot"))
			assertTrue(lastFrame.worldPivotX > 300f, "over the held pose, the bone is where the scrub has it")

			releaseScrub()

			assertTrue(session.pendingDeformerForms.value.isEmpty, "the move gave the held pose up")
			assertEquals(lastFrame.worldPivotX, spinePlacement(session.model.value).worldPivotX, 1e-3f, "and landed what the last frame showed")
			assertEquals(lastFrame.angleDegrees, spinePlacement(session.model.value).angleDegrees, 1e-3f)
		}

	/**
	 * A Head Radius scrub shows the envelope at each frame's sizes, the other two as they are, and the release sets it
	 * once.  It moves no art, so no model and no pose is pushed.
	 */
	@Test
	fun aHeadRadiusScrubShowsTheEnvelopeAndSetsItOnce() =
		runComposeUiTest {
			val session = sessionSelecting(spineTarget)
			val renderSync = RecordingPuppetRenderSync()
			val livePreview = LiveMeshPreview()
			mountTransformRows(session, spineTarget, renderSync, livePreview = livePreview, section = BoneEnvelopeSection)
			val before = session.model.value

			pressAndScrub(pointOfText(SPINE_HEAD_RADIUS))

			val shown = assertNotNull(livePreview.envelopeByBone?.get(spineId), "the envelope shows while it is scrubbed")
			assertTrue(shown.headRadius > 5f, "a rightward scrub widens the head")
			assertEquals(BoneEnvelope(shown.headRadius, 2.5f, 12.5f), shown, "and leaves the tail and the falloff at their defaults")
			assertTrue(renderSync.previewed.isEmpty() && renderSync.posed.isEmpty(), "nothing else moves")
			assertSame(before, session.model.value, "a preview never reaches the session")

			releaseScrub()

			assertEquals(shown, (session.model.value.deformerById.getValue(spineId) as Deformer.Rotation).envelope, "the release sets what the last frame showed")
			assertNull(livePreview.envelopeByBone, "and the outline is back on what is committed")
			assertEquals("change.deformer.boneEnvelope", session.historyView.value.steps.last().labelKey)
			runOnIdle { session.undo() }
			assertSame(before, session.model.value, "the whole drag is one undo step")
		}

	/** A scrub called off, or cut short by the rows going away, takes its outline down and changes nothing. */
	@Test
	fun aCancelledRadiusScrubTakesItsOutlineDown() =
		runComposeUiTest {
			val session = sessionSelecting(spineTarget)
			val livePreview = LiveMeshPreview()
			val scrubCancel = ScrubCancelController()
			val mounted = mutableStateOf(true)
			mountTransformRows(session, spineTarget, RecordingPuppetRenderSync(), mounted, scrubCancel, livePreview, section = BoneEnvelopeSection)
			val before = session.model.value

			pressAndScrub(pointOfText(SPINE_HEAD_RADIUS))
			assertNotNull(livePreview.envelopeByBone, "precondition: the scrub shows its outline")
			runOnIdle { assertNotNull(scrubCancel.cancel, "the scrub parks its cancel for Escape").invoke() }
			waitForIdle()
			assertNull(livePreview.envelopeByBone, "Escape takes it down")
			releaseScrub()
			assertSame(before, session.model.value)

			pressAndScrub(pointOfText(SPINE_HEAD_RADIUS))
			assertNotNull(livePreview.envelopeByBone, "precondition: a second scrub shows its outline")
			mounted.value = false
			waitForIdle()
			assertNull(livePreview.envelopeByBone, "and so does the panel leaving mid-scrub")
			assertSame(before, session.model.value)
		}

	/** The Envelope rows show the sizes a drag in the viewport is previewing, and what is committed once it ends. */
	@Test
	fun theEnvelopeRowsFollowADragInTheViewport() =
		runComposeUiTest {
			val livePreview = LiveMeshPreview()
			mountTransformRows(sessionSelecting(spineTarget), spineTarget, RecordingPuppetRenderSync(), livePreview = livePreview, section = BoneEnvelopeSection)
			onNodeWithText("7.3").assertDoesNotExist()

			runOnIdle { livePreview.envelopeByBone = mapOf(spineId to BoneEnvelope(7.3f, 2.5f, 12.5f)) }
			waitForIdle()
			onNodeWithText("7.3").assertExists()

			runOnIdle { livePreview.envelopeByBone = mapOf(DeformerId("another") to BoneEnvelope(7.3f, 2.5f, 12.5f)) }
			waitForIdle()
			onNodeWithText("7.3").assertDoesNotExist()
			onNodeWithText(SPINE_HEAD_RADIUS).assertExists()
		}

	/** In Pose mode the Envelope rows only show. */
	@Test
	fun theEnvelopeRowsAreInertWhereTheLengthIs() =
		runComposeUiTest {
			val session = sessionSelecting(spineTarget)
			session.setMode(EditorMode.Pose)
			val livePreview = LiveMeshPreview()
			mountTransformRows(session, spineTarget, RecordingPuppetRenderSync(), livePreview = livePreview, section = BoneEnvelopeSection)
			val before = session.model.value

			pressAndScrub(pointOfText(SPINE_HEAD_RADIUS))
			assertNull(livePreview.envelopeByBone, "a dimmed row shows no outline")
			releaseScrub()
			assertSame(before, session.model.value, "and writes nothing")
		}

	/**
	 * The rows that show a bone's pivot, its Head and its Angle and Scale, hand the key commands the bone's own track
	 * while the pointer is over them; its Length, which no key holds, does not.
	 */
	@Test
	fun aBonesPivotRowsAimTheKeyCommandsAtTheBone() =
		runComposeUiTest {
			val session = sessionSelecting(spineTarget)
			val hover = KeyableHover()
			mountTransformRows(session, spineTarget, RecordingPuppetRenderSync(), keyableHover = hover)
			val track = KeyformTrackRef.Geometry(KeyformOwner.Deformer(spineId))

			for ((text, aimed) in listOf(SPINE_HEAD_X to track, SPINE_LENGTH to null, SPINE_ANGLE to track)) {
				val point = pointOfText(text)
				onNodeWithTag(ROWS_TAG).performMouseInput { moveTo(point) }
				waitForIdle()

				assertEquals(aimed, hover.hovered?.track, "over the field showing $text")
			}
		}

	/**
	 * Mounts a section's rows for [target] the way the Properties panel draws them.
	 *
	 * @param EditorSession             session      The session the rows edit.
	 * @param SelectionTarget           target       The active item.
	 * @param RecordingPuppetRenderSync renderSync   The render-sync stand-in the previews reach.
	 * @param MutableState              mounted      Whether the rows are in the composition; flipping it unmounts them.
	 * @param ScrubCancelController     scrubCancel  The shell's scrub seam, so a test can cancel the way Escape does.
	 * @param LiveMeshPreview?          livePreview  The window's live mesh preview, which a rest edit's cage frames reach.
	 * @param KeyableHover?             keyableHover The shell's keyable hover, which a keyable row publishes to.
	 * @param LiveParamsHandle?         liveParams   The live hand-off the rows read what is shown from, or null for the
	 *   session alone.
	 * @param PropertySection           section      The section; Transform by default.
	 */
	private fun ComposeUiTest.mountTransformRows(
		session: EditorSession,
		target: SelectionTarget,
		renderSync: RecordingPuppetRenderSync,
		mounted: MutableState<Boolean> = mutableStateOf(true),
		scrubCancel: ScrubCancelController = ScrubCancelController(),
		livePreview: LiveMeshPreview? = null,
		keyableHover: KeyableHover? = null,
		liveParams: LiveParamsHandle? = null,
		section: PropertySection = TransformSection,
	) {
		setContent {
			UmamoTheme {
				val puppet by session.model.collectAsState()
				CompositionLocalProvider(
					LocalPuppet provides puppet,
					LocalEditorSession provides session,
					LocalPuppetRenderSync provides renderSync,
					LocalScrubCancel provides scrubCancel,
					LocalOperationStripArea provides { STRIP_AREA },
					// A keyable row's menu reads its commands from the registry.
					LocalCommands provides CommandRegistry(),
					LocalKeymap provides defaultKeymap(),
					LocalLiveMeshPreview provides livePreview,
					LocalKeyableHover provides keyableHover,
					LocalLiveParams provides liveParams,
				) {
					Column(modifier = Modifier.size(width = 400.dp, height = 400.dp).testTag(ROWS_TAG)) {
						if (mounted.value) {
							val context = PropertyContext(puppet, Selection(setOf(target), target), target, session)

							for (row in section.rows(context)) {
								row.content(context)
							}
						}
					}
				}
			}
		}
		waitForIdle()
	}

	/**
	 * The center of the [index]th node showing [text], in the rows' own pixels.
	 *
	 * @param String text  The text the node shows.
	 * @param Int    index Which of the nodes showing it, in composition order.
	 * @return Offset The point.
	 */
	private fun ComposeUiTest.pointOfText(text: String, index: Int = 0): Offset {
		val rows = onNodeWithTag(ROWS_TAG).fetchSemanticsNode().boundsInRoot
		val field = onAllNodesWithText(text)[index].fetchSemanticsNode().boundsInRoot

		return field.center - rows.topLeft
	}

	/**
	 * Presses at [from] and drags [SCRUB_PIXELS] right, leaving the button held.
	 *
	 * @param Offset from Where the press lands, in the rows' pixels.
	 */
	private fun ComposeUiTest.pressAndScrub(from: Offset) {
		onNodeWithTag(ROWS_TAG).performMouseInput {
			advanceEventTime(GESTURE_GAP_MILLIS)
			moveTo(from)
			press()

			for (stepIndex in 1..SCRUB_STEPS) {
				advanceEventTime(GESTURE_STEP_MILLIS)
				moveTo(from + Offset(SCRUB_PIXELS * stepIndex / SCRUB_STEPS, 0f))
			}
		}
		waitForIdle()
	}

	/** Releases the button a [pressAndScrub] left held. */
	private fun ComposeUiTest.releaseScrub() {
		onNodeWithTag(ROWS_TAG).performMouseInput {
			advanceEventTime(GESTURE_STEP_MILLIS)
			release()
		}
		waitForIdle()
	}

	/**
	 * A single click at [point].
	 *
	 * @param Offset point Where to click, in the rows' pixels.
	 */
	private fun ComposeUiTest.clickAt(point: Offset) {
		onNodeWithTag(ROWS_TAG).performMouseInput {
			advanceEventTime(GESTURE_GAP_MILLIS)
			moveTo(point)
			press()
			advanceEventTime(GESTURE_STEP_MILLIS)
			release()
		}
		waitForIdle()
	}

	/**
	 * The drawable's world bounds in [model] at rest, which is where every frame these tests check is shown.
	 *
	 * @param PuppetModel model The model.
	 * @return MeshBounds The bounds.
	 */
	private fun worldBoundsOf(model: PuppetModel): MeshBounds = drawableWorldTransform(model, ShownPlacement(emptyMap()), drawableId, EditorMode.Object)!!.bounds

	/**
	 * The rotation deformer's base angle in [model].
	 *
	 * @param PuppetModel model The model.
	 * @return Float The angle in degrees.
	 */
	private fun baseAngleOf(model: PuppetModel): Float =
		(model.deformers.first { deformer -> deformer.id == rotationId } as Deformer.Rotation).baseAngle

	/**
	 * The world x of the warp's lattice center at rest in [model], with [forms] shown in place of its keys.
	 *
	 * @param PuppetModel           model The model.
	 * @param DeformerFormOverrides forms The forms a scrub's frame shows; none for the model's own keys.
	 * @return Float The center's world x.
	 */
	private fun warpCenterX(model: PuppetModel, forms: DeformerFormOverrides = DeformerFormOverrides.Empty): Float {
		val world = assertNotNull(warpLatticeAt(model, emptyMap(), warpId, forms)).world

		return (0 until world.size / 2).sumOf { pointIndex -> world[pointIndex * 2].toDouble() }.toFloat() / (world.size / 2)
	}

	/**
	 * The bone as [model] draws it at the default pose, with [forms] shown in place of its keys.
	 *
	 * @param PuppetModel           model The model.
	 * @param DeformerFormOverrides forms The forms a scrub's frame shows; none for the model's own keys.
	 * @return DeformerPlacement.Rotation The bone's placement.
	 */
	private fun spinePlacement(model: PuppetModel, forms: DeformerFormOverrides = DeformerFormOverrides.Empty): DeformerPlacement.Rotation =
		assertNotNull(deformerPlacement(model, emptyMap(), spineId, forms) as? DeformerPlacement.Rotation)

	private companion object {
		const val ROWS_TAG = "transformRows"

		/** The bone's Head X and its Length, each shown by one field. */
		const val SPINE_HEAD_X = "300.0"
		const val SPINE_LENGTH = "50.0"

		/** The spine's default head radius, a tenth of its length, at its row's one decimal. */
		const val SPINE_HEAD_RADIUS = "5.0"

		/** The bone's own Angle, shown by one field. */
		const val SPINE_ANGLE = "20.0"
		const val STRIP_AREA = "viewport-1"
		const val LOCK_ASPECT = "Lock Aspect Ratio"

		/** Position X at rest, and with the rig posed 100 to the right. */
		const val REST_POSITION_X = "500.0"
		const val POSED_POSITION_X = "600.0"

		/** Both Size fields at rest. */
		const val REST_SIZE = "100.0"

		const val BASE_ANGLE = "15.0"

		/** The warp's Position X: its lattice's center, at rest and posed alike. */
		const val WARP_POSITION_X = "150.0"

		/** The note a Transform row shows for an item with no box at the pose. */
		const val UNAVAILABLE_NOTE = "This item has no placement to show."

		/** Far enough past the drag slop to move every field by several steps. */
		const val SCRUB_PIXELS = 90f
		const val SCRUB_STEPS = 6

		const val GESTURE_STEP_MILLIS = 16L
		const val GESTURE_GAP_MILLIS = 1_000L
	}
}