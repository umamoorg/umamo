package org.umamo.ui.workspace.spaces.uv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.umamo.edit.ActiveOperator
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.ArmedBrush
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.model.LocalPuppetViewportService
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_brush_grab
import org.umamo.ui.resources.cmd_mesh_circle_select
import org.umamo.ui.resources.cmd_mesh_grab
import org.umamo.ui.resources.hud_brush
import org.umamo.ui.sidebar.ProvideSidebarLocals
import org.umamo.ui.sidebar.builtInSidebarRegistry
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.StubPuppetViewportService
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.viewport.uv.uvEditSession
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.AreaToolbarHub
import org.umamo.ui.workspace.LocalAreaToolbarHub
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.PickKind
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.commands.inMemorySettings
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.shellCommandTables
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The UV editor area under test. */
private const val UV_AREA = "uv-area"

/** The test tag on the UV editor area's box. */
private const val AREA_TAG = "uvArea"

/** A point on the open surface, clear of the toolbar and the sidebar. */
private val OPEN_SURFACE = Offset(200f, 200f)

/**
 * Tests that the UV editor hosts the shared toolbar, registers its visibility toggle, scopes tool actions to its area,
 * and blocks pointer input except during active gestures.
 */
@OptIn(ExperimentalTestApi::class)
class UvEditorToolbarTest {
	/**
	 * Mounts a UV editor area over [session] in a 600 by 400 dp box at density 1.
	 *
	 * @param EditorSession             session The Edit-mode session.
	 * @param AreaToolbarHub            hub     The hub the area registers its toolbar into.
	 * @param StubPuppetViewportService service The render service the area's navigation drives.
	 * @param RelationPickController    pick    The relation pick the window shares.
	 */
	private fun ComposeUiTest.mountUvEditor(
		session: EditorSession,
		hub: AreaToolbarHub = AreaToolbarHub(),
		service: StubPuppetViewportService = StubPuppetViewportService(),
		pick: RelationPickController = RelationPickController(),
	) {
		val registry = builtInSidebarRegistry()
		val settings = inMemorySettings()
		val commands = CommandRegistry().also { commands -> commands.registerAll(shellCommandTables(session)) }
		setContent {
			UmamoTheme {
				ProvideSidebarLocals(
					session,
					registry,
					LocalDensity provides Density(1f),
					LocalSettings provides settings,
					LocalBrushSettings provides bundledBrushSettings(),
					LocalPuppetViewportService provides service,
					LocalAreaToolbarHub provides hub,
					LocalCommands provides commands,
					LocalRelationPick provides pick,
				) {
					Box(modifier = Modifier.size(600.dp, 400.dp).testTag(AREA_TAG)) {
						UvEditorSpace(AreaScope(UV_AREA))
					}
				}
			}
		}
		waitForIdle()
	}

	/** Registers the toolbar with the area hub so toggling visibility hides and restores its buttons. */
	@Test
	fun theAreaRegistersItsToolbarAndHidesIt() =
		runComposeUiTest {
			val grab = getString(Res.string.cmd_mesh_grab)
			val hub = AreaToolbarHub()
			mountUvEditor(uvEditSession(), hub)
			val visibility = assertNotNull(hub.forArea(UV_AREA), "the area's toolbar is registered")
			onNodeWithContentDescription(grab).assertExists()

			runOnIdle { visibility.toggle(true) }
			waitForIdle()
			onNodeWithContentDescription(grab).assertDoesNotExist()

			runOnIdle { visibility.toggle(true) }
			waitForIdle()
			onNodeWithContentDescription(grab).assertExists()
		}

	/** Clicking a tool button arms the tool in this area; clicking it again disarms it. */
	@Test
	fun aButtonArmsItsToolInThisArea() =
		runComposeUiTest {
			val circleSelect = getString(Res.string.cmd_mesh_circle_select)
			val session = uvEditSession()
			mountUvEditor(session)

			onNodeWithContentDescription(circleSelect).performClick()
			waitForIdle()
			assertEquals(UV_AREA, assertIs<ActiveSelectTool.Circle>(session.activeSelectTool.value).areaId)

			onNodeWithContentDescription(circleSelect).performClick()
			waitForIdle()
			assertNull(session.activeSelectTool.value)
		}

	/** A transform begun from its button moves the texture coordinates of this area. */
	@Test
	fun aButtonBeginsItsTransformInThisArea() =
		runComposeUiTest {
			val grab = getString(Res.string.cmd_mesh_grab)
			val session = uvEditSession(elements = listOf(MeshElement.Vertex(0)))
			mountUvEditor(session)

			onNodeWithContentDescription(grab).performClick()

			assertEquals(ActiveOperator(MeshOperatorKind.Grab, UV_AREA), session.activeUvOperator.value)
			assertNull(session.activeMeshOperator.value)
		}

	/** Arming a brush from the toolbar edits this area's UVs and captures scroll-wheel resizing while middle-drag still pans. */
	@Test
	fun aBrushArmedFromItsButtonKeepsTheWheel() =
		runComposeUiTest {
			val grabBrush = getString(Res.string.cmd_brush_grab)
			val session = uvEditSession()
			val service = StubPuppetViewportService()
			mountUvEditor(session, service = service)

			onNodeWithContentDescription(grabBrush).performClick()
			waitForIdle()
			assertEquals(ArmedBrush(BrushKind.Grab, UV_AREA, editsUvs = true), session.armedBrush.value)
			turnTheWheelAndPanAt(OPEN_SURFACE)
			assertTrue(service.zoomRequests.isEmpty(), "the wheel does not zoom")
			assertTrue(service.panRequests.isNotEmpty(), "the middle drag pans")

			onNodeWithContentDescription(grabBrush).performClick()
			waitForIdle()
			assertNull(session.armedBrush.value)
			turnTheWheelAndPanAt(OPEN_SURFACE)
			assertEquals(listOf(UV_AREA), service.zoomRequests, "with the brush down it zooms again")
		}

	/** An eyedropper picks in the 2D viewport and not here, so a brush over the UVs keeps its badge and the wheel. */
	@Test
	fun anEyedropperLeavesABrushOverUvsInUse() =
		runComposeUiTest {
			val grabBrush = getString(Res.string.cmd_brush_grab)
			val service = StubPuppetViewportService()
			val pick = RelationPickController()
			mountUvEditor(uvEditSession(), service = service, pick = pick)
			onNodeWithContentDescription(grabBrush).performClick()
			runOnIdle { pick.arm(setOf(PickKind.Deformer)) {} }
			waitForIdle()

			onNodeWithText(getString(Res.string.hud_brush, grabBrush, 40, "1.00")).assertExists()
			turnTheWheelAndPanAt(OPEN_SURFACE)
			assertTrue(service.zoomRequests.isEmpty(), "the wheel does not zoom")
		}

	/** Scrolling or middle-dragging over the toolbar (including gaps) does not move the view; doing so on the surface does. */
	@Test
	fun thePointerOverTheToolbarNeverMovesTheView() =
		runComposeUiTest {
			val service = StubPuppetViewportService()
			mountUvEditor(uvEditSession(), service = service)
			val area = onNodeWithTag(AREA_TAG).fetchSemanticsNode().boundsInRoot
			val button = onNodeWithContentDescription(getString(Res.string.cmd_mesh_grab)).fetchSemanticsNode().boundsInRoot
			val onButton = button.center - area.topLeft

			for (point in listOf(onButton, onButton.copy(x = button.left - area.left - 2f))) {
				turnTheWheelAndPanAt(point)
			}

			assertTrue(service.zoomRequests.isEmpty(), "the toolbar kept the wheel")
			assertTrue(service.panRequests.isEmpty(), "and the middle drag")

			turnTheWheelAndPanAt(OPEN_SURFACE)
			assertEquals(listOf(UV_AREA), service.zoomRequests, "the surface beside it still zooms")
			assertTrue(service.panRequests.isNotEmpty(), "and pans")
		}

	/** While a gesture is active, clicks over toolbar buttons pass through to the gesture until it ends. */
	@Test
	fun aRunningGesturePassesThroughTheToolbar() =
		runComposeUiTest {
			val circleSelect = getString(Res.string.cmd_mesh_circle_select)
			val session = uvEditSession()
			mountUvEditor(session)

			runOnIdle { session.setViewportGestureActive(true) }
			waitForIdle()
			onNodeWithContentDescription(circleSelect).performClick()
			waitForIdle()
			assertNull(session.activeSelectTool.value, "the click under a running gesture arms nothing")

			runOnIdle { session.setViewportGestureActive(false) }
			waitForIdle()
			onNodeWithContentDescription(circleSelect).performClick()
			waitForIdle()
			assertIs<ActiveSelectTool.Circle>(session.activeSelectTool.value)
		}

	/**
	 * Turns the wheel one step at [point], then drags from it with the middle button.
	 *
	 * @param Offset point The point, in the area's px.
	 */
	private fun ComposeUiTest.turnTheWheelAndPanAt(point: Offset) {
		onNodeWithTag(AREA_TAG).performMouseInput {
			moveTo(point)
			scroll(1f)
			press(MouseButton.Tertiary)
			moveBy(Offset(0f, 12f))
			moveBy(Offset(0f, 12f))
			release(MouseButton.Tertiary)
		}
		waitForIdle()
	}
}