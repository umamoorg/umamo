package org.umamo.ui.sidebar

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.brush_options_size
import org.umamo.ui.resources.brush_options_strength
import org.umamo.ui.resources.brush_settings_selected
import org.umamo.ui.resources.cmd_brush_grab
import org.umamo.ui.resources.cmd_mesh_box_select
import org.umamo.ui.resources.cmd_mesh_circle_select
import org.umamo.ui.resources.cmd_view_zoom_region
import org.umamo.ui.resources.falloff_sharp
import org.umamo.ui.resources.falloff_smooth
import org.umamo.ui.resources.sidebar_tool_settings_hint
import org.umamo.ui.resources.transform_options_connected
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.viewport.viewport2d.gizmoEditSession
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.commands.SessionAvailability
import org.umamo.ui.workspace.commands.brushCommands
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.sidebar.SidebarState
import kotlin.test.Test
import kotlin.test.assertEquals

/** The area the sidebar is in. */
private const val AREA_ID = "viewport-1"

/** Pins the Tool tab's Active Tool panel: the settings of the armed brush and of Circle select, and which tool has the panel. */
@OptIn(ExperimentalTestApi::class)
class ActiveToolPanelTest {
	/** The Grab brush's settings before a case changes any, each a value no other brush has. */
	private val grabAtFirst = BrushSettings(size = 120f, strength = 0.8f, falloff = ProportionalFalloff.Smooth)

	private val brushSettings = bundledBrushSettings().also { store -> store.update(BrushKind.Grab) { grabAtFirst } }

	/** Mounts an open sidebar over [session] on its Tool tab, at density 1. */
	private fun ComposeUiTest.mount(session: EditorSession) {
		val registry = builtInSidebarRegistry()
		val routing = CommandRouting { HoveredSurface(AREA_ID, SpaceKind.Viewport2D) }
		val commands = CommandRegistry().also { table -> table.registerAll(brushCommands(session, routing, brushSettings, SessionAvailability(session))) }
		val state = SidebarState().also { sidebar -> sidebar.activeTabId = TOOL_SIDEBAR_TAB_ID }
		setContent {
			UmamoTheme {
				ProvideSidebarLocals(session, registry, LocalDensity provides Density(1f), LocalBrushSettings provides brushSettings) {
					CompositionLocalProvider(LocalCommands provides commands) {
						SidebarDrawerInArea(AREA_ID, state, width = 420.dp, height = 700.dp)
					}
				}
			}
		}
		waitForIdle()
	}

	/** Mounts the sidebar over a session with the Grab brush armed in its area. */
	private fun ComposeUiTest.mountArmed(): EditorSession {
		val session = gizmoEditSession()
		session.beginBrush(BrushKind.Grab, AREA_ID)
		mount(session)

		return session
	}

	/** Opens the field showing [text] and replaces what it holds. */
	private fun ComposeUiTest.typeInto(text: String, typed: String) {
		onNodeWithText(text).performMouseInput { click() }
		waitForIdle()
		onNode(hasSetTextAction() and isFocused()).performTextReplacement(typed)
		waitForIdle()
	}

	/** Confirms the field being typed in. */
	private fun ComposeUiTest.confirm() {
		onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
		waitForIdle()
	}

	/** Runs [change] on the session and lets the panel follow it. */
	private fun ComposeUiTest.after(change: () -> Unit) {
		runOnIdle { change() }
		waitForIdle()
	}

	/** Asserts whether the panel shows [text]. */
	private suspend fun ComposeUiTest.assertShown(text: StringResource, shown: Boolean) {
		onAllNodesWithText(getString(text)).assertCountEquals(if (shown) 1 else 0)
	}

	/** The settings of the brushes that are not armed. */
	private fun BrushSettingsStore.ofTheOthers(): List<BrushSettings> = BrushKind.entries.filter { brush -> brush != BrushKind.Grab }.map { brush -> this[brush] }

	/** The rows show the armed brush's settings under its name, and each changes that brush and no other. */
	@Test
	fun eachRowChangesTheArmedBrushAlone() =
		runComposeUiTest {
			mountArmed()
			val othersAtFirst = brushSettings.ofTheOthers()
			assertShown(Res.string.cmd_brush_grab, true)
			assertShown(Res.string.sidebar_tool_settings_hint, false)

			typeInto("120.00", "64.5")
			confirm()
			assertEquals(grabAtFirst.copy(size = 64.5f), brushSettings[BrushKind.Grab])

			typeInto("0.80", "0.25")
			confirm()
			assertEquals(grabAtFirst.copy(size = 64.5f, strength = 0.25f), brushSettings[BrushKind.Grab])

			onNodeWithText(getString(Res.string.brush_settings_selected)).performClick()
			waitForIdle()
			assertEquals(grabAtFirst.copy(size = 64.5f, strength = 0.25f, selectedOnly = true), brushSettings[BrushKind.Grab])

			onNodeWithText(getString(Res.string.transform_options_connected)).performClick()
			waitForIdle()
			assertEquals(grabAtFirst.copy(size = 64.5f, strength = 0.25f, selectedOnly = true, connectedOnly = true), brushSettings[BrushKind.Grab])
			assertEquals(othersAtFirst, brushSettings.ofTheOthers())
		}

	/** A typed value out of a row's range comes back as the nearer end of it. */
	@Test
	fun aTypedValueIsHeldToTheRange() =
		runComposeUiTest {
			mountArmed()
			typeInto("120.00", "9000")
			confirm()
			typeInto("0.80", "4")
			confirm()
			assertEquals(grabAtFirst.copy(size = 500f, strength = 1f), brushSettings[BrushKind.Grab])
		}

	/** The size row follows the wheel and the size keys, which change the brush outside the panel. */
	@Test
	fun theRowsFollowAChangeMadeElsewhere() =
		runComposeUiTest {
			mountArmed()
			after { brushSettings.stepBrushSize(BrushKind.Grab, 1f) }
			onNodeWithText("128.00").assertExists()
		}

	/** A falloff button gives the brush its curve and lights up, and proportional editing keeps its own. */
	@Test
	fun aFalloffButtonIsTheBrushsAlone() =
		runComposeUiTest {
			val session = mountArmed()
			val proportionalAtFirst = session.proportionalSettings.value
			val othersAtFirst = brushSettings.ofTheOthers()
			val smooth = onNode(isSelectable() and hasText(getString(Res.string.falloff_smooth)))
			val sharp = onNode(isSelectable() and hasText(getString(Res.string.falloff_sharp)))
			smooth.assertIsSelected()
			sharp.assertIsNotSelected()

			sharp.performClick()
			waitForIdle()
			assertEquals(grabAtFirst.copy(falloff = ProportionalFalloff.Sharp), brushSettings[BrushKind.Grab])
			assertEquals(othersAtFirst, brushSettings.ofTheOthers())
			assertEquals(proportionalAtFirst, session.proportionalSettings.value)
			sharp.assertIsSelected()
			smooth.assertIsNotSelected()
		}

	/** A brush armed in another viewport leaves this one's sidebar with its note, and so does putting the brush down. */
	@Test
	fun onlyTheAreaTheBrushIsArmedInShowsItsSettings() =
		runComposeUiTest {
			val session = mountArmed()
			assertShown(Res.string.brush_options_size, true)

			after { session.beginBrush(BrushKind.Grab, "viewport-2") }
			assertShown(Res.string.sidebar_tool_settings_hint, true)
			assertShown(Res.string.cmd_brush_grab, false)
			assertShown(Res.string.brush_options_size, false)

			after { session.beginBrush(BrushKind.Grab, AREA_ID) }
			assertShown(Res.string.brush_options_size, true)

			after { session.clearBrush() }
			assertShown(Res.string.sidebar_tool_settings_hint, true)
			assertShown(Res.string.brush_options_size, false)
		}

	/** A tool over the brush has the panel until it is done, and the brush has it again after. */
	@Test
	fun aToolOverTheBrushTakesThePanelUntilItIsDone() =
		runComposeUiTest {
			val session = mountArmed()
			val tools =
				listOf(
					Triple(Res.string.cmd_mesh_box_select, { session.beginBoxSelect(AREA_ID) }, { session.clearSelectTool() }),
					Triple(Res.string.cmd_mesh_circle_select, { session.beginCircleSelect(AREA_ID) }, { session.clearSelectTool() }),
					Triple(Res.string.cmd_view_zoom_region, { session.armZoomRegion(AREA_ID) }, { session.disarmZoomRegion() }),
				)

			for ((name, arm, putDown) in tools) {
				after(arm)
				assertShown(name, true)
				assertShown(Res.string.cmd_brush_grab, false)
				assertShown(Res.string.brush_options_strength, false)

				after(putDown)
				assertShown(name, false)
				assertShown(Res.string.cmd_brush_grab, true)
				assertShown(Res.string.brush_options_strength, true)
			}
		}

	/** Circle select's row shows the size of its ring in the area it is armed in, and changes that and no brush. */
	@Test
	fun circleSelectShowsItsSize() =
		runComposeUiTest {
			val session = gizmoEditSession()
			session.beginCircleSelect(AREA_ID)
			mount(session)
			val brushesAtFirst = BrushKind.entries.map { brush -> brushSettings[brush] }
			assertShown(Res.string.cmd_mesh_circle_select, true)
			assertShown(Res.string.brush_options_size, true)

			typeInto("40.00", "64.5")
			confirm()
			assertEquals(64.5f, brushSettings.circleSelectSize)

			after { brushSettings.stepCircleSelectSize(1f) }
			typeInto("72.50", "9000")
			confirm()
			assertEquals(500f, brushSettings.circleSelectSize, "a size past the range is the end of it")
			assertEquals(brushesAtFirst, BrushKind.entries.map { brush -> brushSettings[brush] })

			after { session.beginCircleSelect("viewport-2") }
			assertShown(Res.string.sidebar_tool_settings_hint, true)
			assertShown(Res.string.brush_options_size, false)
		}

	/** A strength being typed for one brush is not given to the next one armed. */
	@Test
	fun aHalfTypedValueStaysWithItsBrush() =
		runComposeUiTest {
			val session = mountArmed()
			val smoothAtFirst = brushSettings[BrushKind.Smooth]
			typeInto("0.80", "0.1")

			after { session.beginBrush(BrushKind.Smooth, AREA_ID) }
			assertEquals(smoothAtFirst, brushSettings[BrushKind.Smooth])
			onAllNodes(hasSetTextAction()).assertCountEquals(0)
		}
}