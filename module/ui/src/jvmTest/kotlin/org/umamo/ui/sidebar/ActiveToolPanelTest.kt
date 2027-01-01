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
import org.umamo.edit.brush.RelaxMethod
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.brush_method_geometry
import org.umamo.ui.resources.brush_method_hc
import org.umamo.ui.resources.brush_method_laplacian
import org.umamo.ui.resources.brush_options_lock_borders
import org.umamo.ui.resources.brush_options_method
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
	/** Initial Grab brush settings, chosen so every field differs from the other brushes. */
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

	/** Opens the field displaying [text] and replaces its value. */
	private fun ComposeUiTest.typeInto(text: String, typed: String) {
		onNodeWithText(text).performMouseInput { click() }
		waitForIdle()
		onNode(hasSetTextAction() and isFocused()).performTextReplacement(typed)
		waitForIdle()
	}

	/** Confirms the focused text field with Enter. */
	private fun ComposeUiTest.confirm() {
		onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
		waitForIdle()
	}

	/** Runs [change] on the session and waits for the panel to update. */
	private fun ComposeUiTest.after(change: () -> Unit) {
		runOnIdle { change() }
		waitForIdle()
	}

	/** Asserts whether the panel shows [text]. */
	private suspend fun ComposeUiTest.assertShown(text: StringResource, shown: Boolean) {
		onAllNodesWithText(getString(text)).assertCountEquals(if (shown) 1 else 0)
	}

	/** Settings for all brushes other than Grab. */
	private fun BrushSettingsStore.ofTheOthers(): List<BrushSettings> = BrushKind.entries.filter { brush -> brush != BrushKind.Grab }.map { brush -> this[brush] }

	/** Each row edits the armed brush's settings without affecting other brushes. */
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

	/** Lock Borders appears only for the Relax brush and updates only its settings. */
	@Test
	fun onlyRelaxHasLockBorders() =
		runComposeUiTest {
			val session = mountArmed()
			val relaxAtFirst = brushSettings[BrushKind.Relax]
			val othersAtFirst = (BrushKind.entries - BrushKind.Relax).associateWith { brush -> brushSettings[brush] }

			for (brush in BrushKind.entries) {
				after { session.beginBrush(brush, AREA_ID) }
				assertShown(Res.string.brush_options_lock_borders, brush == BrushKind.Relax)
			}

			after { session.beginBrush(BrushKind.Relax, AREA_ID) }
			onNodeWithText(getString(Res.string.brush_options_lock_borders)).performClick()
			waitForIdle()
			assertEquals(relaxAtFirst.copy(lockBorders = true), brushSettings[BrushKind.Relax])
			assertEquals(othersAtFirst, othersAtFirst.mapValues { (brush, _) -> brushSettings[brush] })
		}

	/** Method appears only for the Relax brush and updates only its settings. */
	@Test
	fun onlyRelaxHasAMethod() =
		runComposeUiTest {
			val session = mountArmed()
			val relaxAtFirst = brushSettings[BrushKind.Relax]
			val othersAtFirst = (BrushKind.entries - BrushKind.Relax).associateWith { brush -> brushSettings[brush] }

			for (brush in BrushKind.entries) {
				after { session.beginBrush(brush, AREA_ID) }
				assertShown(Res.string.brush_options_method, brush == BrushKind.Relax)
			}

			after { session.beginBrush(BrushKind.Relax, AREA_ID) }
			val names = listOf(Res.string.brush_method_laplacian, Res.string.brush_method_hc, Res.string.brush_method_geometry)

			for ((methodIndex, method) in RelaxMethod.entries.withIndex().drop(1)) {
				onNodeWithText(getString(names[methodIndex - 1])).performClick()
				waitForIdle()
				onNodeWithText(getString(names[methodIndex])).performClick()
				waitForIdle()
				assertEquals(relaxAtFirst.copy(relaxMethod = method), brushSettings[BrushKind.Relax])
			}

			assertEquals(othersAtFirst, othersAtFirst.mapValues { (brush, _) -> brushSettings[brush] })
		}

	/** Out-of-range typed values clamp to the row's bounds. */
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

	/** The size row reflects external changes from the wheel or size shortcuts. */
	@Test
	fun theRowsFollowAChangeMadeElsewhere() =
		runComposeUiTest {
			mountArmed()
			after { brushSettings.stepBrushSize(BrushKind.Grab, 1f) }
			onNodeWithText("128.00").assertExists()
		}

	/** Selecting a falloff updates only the armed brush and leaves proportional editing unchanged. */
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

	/** Only the area where the brush is armed shows its settings; other areas and disarmed state show the hint. */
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

	/** An active overlay tool temporarily replaces the brush settings in the panel. */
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

	/** Circle select's size row edits only its own radius in its armed area. */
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

	/** An uncommitted typed value does not leak to the next armed brush. */
	@Test
	fun aHalfTypedValueStaysWithItsBrush() =
		runComposeUiTest {
			val session = mountArmed()
			val relaxAtFirst = brushSettings[BrushKind.Relax]
			typeInto("0.80", "0.1")

			after { session.beginBrush(BrushKind.Relax, AREA_ID) }
			assertEquals(relaxAtFirst, brushSettings[BrushKind.Relax])
			onAllNodes(hasSetTextAction()).assertCountEquals(0)
		}
}