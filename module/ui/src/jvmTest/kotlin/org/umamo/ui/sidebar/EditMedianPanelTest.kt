package org.umamo.ui.sidebar

import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.ParameterSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.depthAt
import org.umamo.ui.kit.field.LocalScrubCancel
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.LocalPuppetRenderSync
import org.umamo.ui.model.PuppetRenderSync
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.properties_field_depth
import org.umamo.ui.resources.properties_field_position_z
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.RIGHT_AREA
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.uv.RecordingPuppetRenderSync
import org.umamo.ui.viewport.viewport2d.GizmoOverlayFixture
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_PARAMETER
import org.umamo.ui.viewport.viewport2d.RIG_QUAD
import org.umamo.ui.viewport.viewport2d.gizmoEditSession
import org.umamo.ui.viewport.viewport2d.latticeRigModelWithBodyDepth
import org.umamo.ui.viewport.viewport2d.mountGizmoOverlays
import org.umamo.ui.viewport.viewport2d.rigPositionsOf
import org.umamo.ui.viewport.viewport2d.selectLatticePoints
import org.umamo.ui.workspace.sidebar.SidebarState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The area the sidebar belongs to, where its strip registrations show. */
private const val SIDEBAR_AREA = "sidebar-area"

/**
 * The Item tab in Edit mode: it names one covered vertex or their median, typing moves the covered vertices,
 * a cancelled scrub hands the renderer back, and while a modal Grab runs in a viewport the numbers follow the
 * frames it publishes, falling back to the committed ones when the gesture is abandoned.  The rig's quad has
 * vertex 0 at world (0, 0) and vertex 1 at (20, 0).
 */
@OptIn(ExperimentalTestApi::class)
class EditMedianPanelTest {
	/** Where the pointer rests before a Grab latches. */
	private val gestureStart = Offset(200f, 150f)

	/** Forty pixels right of [gestureStart]: ten world units at the rig's zoom. */
	private val tenUnitsRight = Offset(240f, 150f)

	/**
	 * Mounts the rig's two viewport areas over [session] with an open sidebar beside them, on its Item tab.
	 *
	 * @param EditorSession         session     The Edit-mode session.
	 * @param PuppetRenderSync?     renderSync  The render sync a scrub previews through, or null for none.
	 * @param ScrubCancelController scrubCancel The shell's scrub seam, so a case can cancel the way Escape does.
	 * @return GizmoOverlayFixture The overlays' fixture.
	 */
	private fun ComposeUiTest.mountWithSidebar(
		session: EditorSession,
		renderSync: PuppetRenderSync? = null,
		scrubCancel: ScrubCancelController = ScrubCancelController(),
	): GizmoOverlayFixture {
		val sidebarRegistry = builtInSidebarRegistry()

		return mountGizmoOverlays(session) {
			ProvideSidebarLocals(session, sidebarRegistry, LocalPuppetRenderSync provides renderSync, LocalScrubCancel provides scrubCancel) {
				SidebarDrawerInArea(SIDEBAR_AREA, SidebarState(), width = 420.dp, height = 300.dp)
			}
		}
	}

	/**
	 * Selects [vertices] on the quad, replacing the mesh selection.
	 *
	 * @param EditorSession session  The session.
	 * @param List<Int>     vertices The quad's vertices to select.
	 */
	private fun ComposeUiTest.selectQuadVertices(session: EditorSession, vertices: List<Int>) {
		runOnIdle {
			session.setMeshSelection(
				session.meshSelection.value.copy(
					elementsByOwner = mapOf(ElementOwner.Drawable(RIG_QUAD) to vertices.map { vertexIndex -> MeshElement.Vertex(vertexIndex) }.toSet()),
					activeElement = null,
				),
			)
		}
		waitForIdle()
	}

	/** One covered vertex reads as the vertex, several as their median, and none as nothing selected. */
	@Test
	fun theLabelNamesTheVertexOrTheMedian() =
		runComposeUiTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(1)))
			mountWithSidebar(session)
			onNodeWithText("Vertex:").assertExists()
			onNodeWithText("20.0").assertExists()

			selectQuadVertices(session, listOf(0, 1))
			onNodeWithText("Median:").assertExists()
			onNodeWithText("10.0").assertExists()

			selectQuadVertices(session, emptyList())
			onNodeWithText("Nothing selected.").assertExists()
		}

	/** A typed X moves the covered vertices together and registers the strip in the sidebar's area. */
	@Test
	fun aTypedValueMovesTheCoveredVertices() =
		runComposeUiTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(0), MeshElement.Vertex(1)))
			mountWithSidebar(session)

			onNodeWithText("10.0").performMouseInput { click() }
			waitForIdle()
			onNode(hasSetTextAction() and isFocused()).performTextReplacement("50")
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()

			assertEquals(listOf(40f, 0f, 60f, 0f, 20f, 20f, 0f, 20f), rigPositionsOf(session, RIG_QUAD))
			assertEquals(SIDEBAR_AREA, assertNotNull(session.adjustableOperation.value).areaId)
			onNodeWithText("50.0").assertExists()
		}

	/** A scrub previews through the render sync, and cancelling it through the shell's seam resyncs and commits nothing. */
	@Test
	fun aCancelledScrubResyncsAndCommitsNothing() =
		runComposeUiTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(0), MeshElement.Vertex(1)))
			val renderSync = RecordingPuppetRenderSync()
			val scrubCancel = ScrubCancelController()
			mountWithSidebar(session, renderSync, scrubCancel)
			val before = session.model.value

			onNodeWithText("10.0").performMouseInput {
				advanceEventTime(GESTURE_GAP_MILLIS)
				moveTo(center)
				press()

				for (stepIndex in 1..SCRUB_STEPS) {
					advanceEventTime(GESTURE_STEP_MILLIS)
					moveTo(center + Offset(SCRUB_PIXELS * stepIndex / SCRUB_STEPS, 0f))
				}
			}
			waitForIdle()
			assertTrue(renderSync.previewed.isNotEmpty(), "precondition: the scrub previewed")
			val parked = assertNotNull(scrubCancel.cancel, "the scrub parks its cancel for Escape")
			runOnIdle { parked() }
			waitForIdle()

			assertEquals(1, renderSync.resyncs, "the cancel hands the renderer back")
			assertSame(before, session.model.value, "a cancelled scrub commits nothing")
			onNodeWithText("10.0").assertExists()
		}

	/**
	 * While a Grab runs in a viewport the fields show each frame it publishes, not the pointer: with the drive held
	 * they keep the committed value, and once it lands they show the moved one.
	 */
	@Test
	fun theFieldsFollowALiveGrab() =
		runComposeUiTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(0)))
			val fixture = mountWithSidebar(session)
			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			fixture.driveDispatcher.hold()

			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			onAllNodesWithText("0.0").assertCountEquals(2)
			fixture.driveDispatcher.release()
			waitForIdle()

			onNodeWithText("10.0").assertExists()
			onAllNodesWithText("0.0").assertCountEquals(1)
			assertEquals(0f, rigPositionsOf(session, RIG_QUAD)[0], "nothing is committed yet")
		}

	/** A gesture abandoned mid-drag takes its preview with it, and the fields fall back to the committed median. */
	@Test
	fun anAbandonedGrabFallsBackToTheCommittedMedian() =
		runComposeUiTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(0)))
			val fixture = mountWithSidebar(session)
			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			waitForIdle()
			onNodeWithText("10.0").assertExists()

			fixture.mountedAreas.value = setOf(RIGHT_AREA)
			waitForIdle()

			onAllNodesWithText("0.0").assertCountEquals(2)
			assertEquals(0f, rigPositionsOf(session, RIG_QUAD)[0])
		}

	/**
	 * A Pose session over the lattice rig with the body warp deep, its point 3 selected: at the rest pose it sits
	 * 26 deep (the blend of its keys' 12 and 40).
	 *
	 * @return EditorSession The session.
	 */
	private fun deepPoseSession(): EditorSession {
		val session = EditorSession(latticeRigModelWithBodyDepth())
		session.setSelection(Selection(setOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)), SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		session.setParameterSelection(ParameterSelection(setOf(LATTICE_RIG_PARAMETER), LATTICE_RIG_PARAMETER))
		session.togglePoseMode()
		assertEquals(EditorMode.Pose, session.mode.value)
		session.selectLatticePoints(ElementOwner.Deformer(LATTICE_RIG_BODY), setOf(3), 3)

		return session
	}

	/** A lattice point shows its depth below Position Z, and a typed depth holds the point pending that deep. */
	@Test
	fun aLatticePointShowsItsDepthAndATypedDepthLands() =
		runComposeUiTest {
			val session = deepPoseSession()
			mountWithSidebar(session)
			onNodeWithText(getString(Res.string.properties_field_depth)).assertExists()

			onNodeWithText("26.0").performMouseInput { click() }
			waitForIdle()
			onNode(hasSetTextAction() and isFocused()).performTextReplacement("30")
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()

			val pending = assertNotNull(session.pendingDeformerForms.value.lattices[LATTICE_RIG_BODY])
			assertEquals(30f, pending.depth.depthAt(3), 1e-4f, "the point is held 30 deep")
			assertEquals("change.pose.move", session.historyView.value.steps.last().labelKey)
			onNodeWithText("30.0").assertExists()
		}

	/**
	 * A parameter scrub moves the panel's numbers with each frame, before the release commits the pose: the point's
	 * depth runs from the rest pose's 26 to the second key's 40.
	 */
	@Test
	fun theFieldsFollowAParameterScrub() =
		runComposeUiTest {
			val session = deepPoseSession()
			val fixture = mountWithSidebar(session)
			val committed = session.pose.value
			onNodeWithText("26.0").assertExists()
			onAllNodesWithText("40.0").assertCountEquals(1)

			runOnIdle { fixture.liveParamsHandle.preview(LATTICE_RIG_PARAMETER, 1f) }
			waitForIdle()

			// The point's Position X is 40 at every pose; its depth joins it there.
			onAllNodesWithText("40.0").assertCountEquals(2)
			onAllNodesWithText("26.0").assertCountEquals(0)
			assertEquals(committed, session.pose.value, "the scrub has committed nothing yet")
		}

	/** A mesh's vertices carry no depth, so their median has no Depth row. */
	@Test
	fun aMeshHasNoDepthRow() =
		runComposeUiTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(0)))
			mountWithSidebar(session)
			onNodeWithText(getString(Res.string.properties_field_position_z)).assertExists()

			onAllNodesWithText(getString(Res.string.properties_field_depth)).assertCountEquals(0)
		}

	/** While a depth rotation runs, the Depth row shows each frame it publishes. */
	@Test
	fun theDepthFollowsALiveDepthRotation() =
		runComposeUiTest {
			val session = deepPoseSession()
			val modelBefore = session.model.value
			val fixture = mountWithSidebar(session)
			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginMeshOperator(MeshOperatorKind.Rotate, LEFT_AREA)
			waitForIdle()
			session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
			waitForIdle()
			fixture.driveDispatcher.hold()

			moveIn(LEFT_AREA, listOf(gestureStart + Offset(1f, 0f), tenUnitsRight))
			onNodeWithText("26.0").assertExists()
			fixture.driveDispatcher.release()
			waitForIdle()

			onAllNodesWithText("26.0").assertCountEquals(0)
			assertSame(modelBefore, session.model.value, "nothing is committed yet")
			assertTrue(session.pendingDeformerForms.value.lattices.isEmpty(), "nothing is held pending yet")
		}

	private companion object {
		const val GESTURE_GAP_MILLIS = 1000L
		const val GESTURE_STEP_MILLIS = 16L
		const val SCRUB_PIXELS = 90f
		const val SCRUB_STEPS = 6
	}
}