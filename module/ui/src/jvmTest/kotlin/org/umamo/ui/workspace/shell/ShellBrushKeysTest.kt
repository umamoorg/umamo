package org.umamo.ui.workspace.shell

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.beginBrush
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.brush_options_strength
import org.umamo.ui.resources.history_brush_grab
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.StubPuppetViewportService
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.viewport.viewport2d.RIG_CAMERA
import org.umamo.ui.viewport.viewport2d.RIG_QUAD
import org.umamo.ui.viewport.viewport2d.ViewportEditGizmoOverlay
import org.umamo.ui.viewport.viewport2d.gizmoEditSession
import org.umamo.ui.viewport.viewport2d.rigPositionsOf
import org.umamo.ui.workspace.ViewportHost
import org.umamo.ui.workspace.commands.inMemorySettings
import org.umamo.ui.workspace.spaces.parameters.GESTURE_GAP_MILLIS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The brushed viewport's test tag. */
private const val BRUSHED_VIEWPORT = "brushedViewport"

/** Escape, Enter, the right button, and the operation strip with a brush armed, through the whole shell. */
@OptIn(ExperimentalTestApi::class)
class ShellBrushKeysTest {
	/** A viewport of the shell with the Edit overlay in it and nothing drawn beneath. */
	private class OverlayViewportHost(private val session: EditorSession) : ViewportHost {
		/** The area the shell shows the viewport in. */
		var areaId: String? = null
		private val service = StubPuppetViewportService()

		@Composable
		override fun Viewport2D(areaId: String, modifier: Modifier) {
			this.areaId = areaId
			BoxWithConstraints(modifier.testTag(BRUSHED_VIEWPORT)) {
				ViewportEditGizmoOverlay(
					areaId = areaId,
					service = service,
					session = session,
					camera = RIG_CAMERA,
					widthPx = constraints.maxWidth,
					heightPx = constraints.maxHeight,
					areaPointer = remember { mutableStateOf(Offset.Zero) },
					onOverlapRequest = { _, _ -> },
				)
			}
		}
	}

	/** Mounts the shell over an Edit-mode session with a Grab brush armed that covers the whole quad. */
	private fun ComposeUiTest.mountArmed(): EditorSession {
		val session = gizmoEditSession()
		val host = OverlayViewportHost(session)
		val settings = inMemorySettings(runBlocking { defaultSettingsJson() })
		val brushSettings = bundledBrushSettings()
		brushSettings.update(BrushKind.Grab) { BrushSettings(size = 100f, strength = 1f, falloff = ProportionalFalloff.Constant) }
		setContent {
			CompositionLocalProvider(
				LocalSettings provides settings,
				LocalBrushSettings provides brushSettings,
				LocalEditorSession provides session,
				LocalPuppet provides session.model.value,
			) {
				EditorShell(viewportHost = host, commandRegistry = CommandRegistry())
			}
		}
		waitForIdle()
		session.beginBrush(BrushKind.Grab, assertNotNull(host.areaId, "fixture: the shell shows a viewport"))
		waitForIdle()
		assertNotNull(session.armedBrush.value, "fixture: the brush is armed")

		return session
	}

	/** Presses the primary button at the viewport's middle, where the quad is, and drags. */
	private fun ComposeUiTest.beginStroke(session: EditorSession) {
		onNodeWithTag(BRUSHED_VIEWPORT).performMouseInput {
			moveTo(center)
			press()
			moveTo(center + Offset(20f, 0f))
		}
		waitForIdle()
		assertTrue(session.brushStrokeRunning.value, "fixture: the stroke is held")
	}

	/** Presses and releases a key wherever the keyboard is. */
	private fun ComposeUiTest.typeKey(key: Key) {
		onRoot().performKeyInput { pressKey(key) }
		waitForIdle()
	}

	/** Clicks [node], long enough after the last press not to be its double-click. */
	private fun ComposeUiTest.clickOn(node: SemanticsNodeInteraction) {
		node.performMouseInput {
			advanceEventTime(GESTURE_GAP_MILLIS)
			click()
		}
		waitForIdle()
	}

	/** Escape drops a held stroke with the brush still armed, and the next Escape puts the brush down. */
	@Test
	fun escapeDropsTheStrokeAndThenTheBrush() =
		runComposeUiTest {
			val session = mountArmed()
			val modelBefore = session.model.value
			beginStroke(session)

			typeKey(Key.Escape)
			assertEquals(false, session.brushStrokeRunning.value)
			assertNotNull(session.armedBrush.value)
			onNodeWithTag(BRUSHED_VIEWPORT).performMouseInput { release() }
			waitForIdle()
			assertSame(modelBefore, session.model.value)

			typeKey(Key.Escape)
			assertNull(session.armedBrush.value)
			assertEquals(EditorMode.Edit, session.mode.value)
		}

	/** Enter puts an armed brush down as Escape does. */
	@Test
	fun enterPutsTheBrushDown() =
		runComposeUiTest {
			val session = mountArmed()
			typeKey(Key.Enter)
			assertNull(session.armedBrush.value)
		}

	/**
	 * The strip a stroke leaves takes clicks and typing while the brush is still armed: Enter confirms the field and
	 * leaves the brush up, and the next Enter puts it down.
	 */
	@Test
	fun theStripIsEditedWithTheBrushStillArmed() =
		runComposeUiTest {
			val session = mountArmed()
			val pointsBefore = rigPositionsOf(session, RIG_QUAD)
			beginStroke(session)
			onNodeWithTag(BRUSHED_VIEWPORT).performMouseInput { release() }
			waitForIdle()
			val moved = rigPositionsOf(session, RIG_QUAD)[0] - pointsBefore[0]
			assertNotEquals(0f, moved, "fixture: the stroke moved the quad")

			clickOn(onNodeWithText(getString(Res.string.history_brush_grab)))
			val strengthRow = onNodeWithText(getString(Res.string.brush_options_strength)).fetchSemanticsNode().boundsInRoot
			clickOn(onNode(hasText("1.00") and SemanticsMatcher("on the Strength row") { node -> node.boundsInRoot.center.y in strengthRow.top..strengthRow.bottom }))
			onNode(hasSetTextAction() and isFocused()).performTextReplacement("0.5")
			typeKey(Key.Enter)

			assertEquals(moved / 2f, rigPositionsOf(session, RIG_QUAD)[0] - pointsBefore[0], 1e-3f)
			assertNotNull(session.armedBrush.value)

			typeKey(Key.Enter)
			assertNull(session.armedBrush.value)
		}

	/** A right-click drops a held stroke and opens no menu, and one with no stroke held opens it. */
	@Test
	fun aRightClickDropsTheStrokeAndOtherwiseOpensTheMenu() =
		runComposeUiTest {
			val session = mountArmed()
			val modelBefore = session.model.value
			beginStroke(session)
			onNodeWithTag(BRUSHED_VIEWPORT).performMouseInput {
				press(MouseButton.Secondary)
				release(MouseButton.Secondary)
				release()
			}
			waitForIdle()
			assertEquals(false, session.brushStrokeRunning.value)
			assertSame(modelBefore, session.model.value)
			assertNotNull(session.armedBrush.value)
			assertEquals(0, onAllNodes(isPopup()).fetchSemanticsNodes().size)

			onNodeWithTag(BRUSHED_VIEWPORT).performMouseInput {
				press(MouseButton.Secondary)
				release(MouseButton.Secondary)
			}
			waitForIdle()
			assertEquals(1, onAllNodes(isPopup()).fetchSemanticsNodes().size)
			assertNotNull(session.armedBrush.value)
		}
}