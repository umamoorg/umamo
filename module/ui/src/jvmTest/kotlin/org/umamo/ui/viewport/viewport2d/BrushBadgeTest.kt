package org.umamo.ui.viewport.viewport2d

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_brush_grab
import org.umamo.ui.resources.cmd_mesh_circle_select
import org.umamo.ui.resources.hud_brush
import org.umamo.ui.resources.hud_circle_select
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.LocalAreaOverlays
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.RIGHT_AREA
import org.umamo.ui.viewport.gizmo.gizmoAreaTag
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.PickKind
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.commands.SessionAvailability
import org.umamo.ui.workspace.commands.brushCommands
import org.umamo.ui.workspace.commands.registerAll
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tests the active brush and Circle select HUD badge text, area scoping, and overlay visibility. */
@OptIn(ExperimentalTestApi::class)
class BrushBadgeTest {
	private val brushSettings = bundledBrushSettings()
	private val relationPick = RelationPickController()

	/** Mounts the HUD of two viewports over [session], showing [overlays], with the Grab brush armed in the left one. */
	private fun ComposeUiTest.mountArmed(session: EditorSession, overlays: ViewportOverlayState? = null) {
		val routing = CommandRouting { HoveredSurface(LEFT_AREA, SpaceKind.Viewport2D) }
		val commands = CommandRegistry().also { table -> table.registerAll(brushCommands(session, routing, brushSettings, SessionAvailability(session))) }
		session.beginBrush(BrushKind.Grab, LEFT_AREA)
		setContent {
			UmamoTheme {
				CompositionLocalProvider(LocalCommands provides commands, LocalBrushSettings provides brushSettings, LocalAreaOverlays provides overlays, LocalRelationPick provides relationPick) {
					Column {
						for (areaId in listOf(LEFT_AREA, RIGHT_AREA)) {
							Box(Modifier.size(600.dp, 200.dp).testTag(gizmoAreaTag(areaId))) {
								ViewportHudOverlay(areaId = areaId, session = session, liveCamera = RIG_CAMERA)
							}
						}
					}
				}
			}
		}
		waitForIdle()
	}

	/** How many badges [areaId]'s viewport shows for a Grab brush of [size] pixels and [strength]. */
	private suspend fun ComposeUiTest.badgesIn(areaId: String, size: Int = 40, strength: String = "1.00"): Int {
		val text = getString(Res.string.hud_brush, getString(Res.string.cmd_brush_grab), size, strength)

		return onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(gizmoAreaTag(areaId)))).fetchSemanticsNodes().size
	}

	/** How many badges [areaId]'s viewport shows for Circle select with a ring of [size] pixels. */
	private suspend fun ComposeUiTest.circleBadgesIn(areaId: String, size: Int = 40): Int {
		val text = getString(Res.string.hud_circle_select, getString(Res.string.cmd_mesh_circle_select), size)

		return onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(gizmoAreaTag(areaId)))).fetchSemanticsNodes().size
	}

	/** Runs [change] and waits for the HUD to update. */
	private fun ComposeUiTest.after(change: () -> Unit) {
		runOnIdle { change() }
		waitForIdle()
	}

	/** The brush badge appears only in its armed viewport, tracks size and strength, and hides when disarmed. */
	@Test
	fun theBadgeNamesTheBrushAndFollowsItsSettings() =
		runComposeUiTest {
			val session = gizmoEditSession()
			mountArmed(session)
			assertEquals(1, badgesIn(LEFT_AREA))
			assertEquals(0, badgesIn(RIGHT_AREA))

			after {
				brushSettings.stepBrushSize(BrushKind.Grab, 1.2f)
				brushSettings.stepBrushStrength(BrushKind.Grab, -3f)
			}
			assertEquals(1, badgesIn(LEFT_AREA, size = 50, strength = "0.85"))

			after { session.setBrushStrokeRunning(true) }
			assertEquals(1, badgesIn(LEFT_AREA, size = 50, strength = "0.85"), "a stroke leaves it up")

			after {
				session.setBrushStrokeRunning(false)
				session.beginBrush(BrushKind.Grab, RIGHT_AREA)
			}
			assertEquals(0 to 1, badgesIn(LEFT_AREA, size = 50, strength = "0.85") to badgesIn(RIGHT_AREA, size = 50, strength = "0.85"))

			after { session.clearBrush() }
			assertEquals(0, badgesIn(RIGHT_AREA, size = 50, strength = "0.85"))
		}

	/** An active overlay tool hides the brush badge until the tool is cleared. */
	@Test
	fun theBadgeGivesWayToAnotherTool() =
		runComposeUiTest {
			val session = gizmoEditSession()
			mountArmed(session)
			val tools =
				listOf(
					Triple("Box Select", { session.beginBoxSelect(LEFT_AREA) }, { session.clearSelectTool() }),
					Triple("Circle Select", { session.beginCircleSelect(LEFT_AREA) }, { session.clearSelectTool() }),
					Triple("Zoom Region", { session.armZoomRegion(LEFT_AREA) }, { session.disarmZoomRegion() }),
					Triple("an eyedropper", { relationPick.arm(setOf(PickKind.Deformer)) {} }, { relationPick.cancel() }),
				)

			for ((name, arm, putDown) in tools) {
				after(arm)
				assertEquals(0, badgesIn(LEFT_AREA), name)
				after(putDown)
				assertEquals(1, badgesIn(LEFT_AREA), name)
			}
		}

	/** The Circle select badge shows its radius in its armed viewport (including Object mode) and hides when disarmed. */
	@Test
	fun circleSelectsBadgeFollowsItsSize() =
		runComposeUiTest {
			val session = gizmoEditSession()
			mountArmed(session)
			assertEquals(0, circleBadgesIn(LEFT_AREA))

			after { session.beginCircleSelect(LEFT_AREA) }
			assertEquals(1 to 0, circleBadgesIn(LEFT_AREA) to circleBadgesIn(RIGHT_AREA))
			after { brushSettings.stepCircleSelectSize(1.2f) }
			assertEquals(1, circleBadgesIn(LEFT_AREA, size = 50))

			after { session.beginCircleSelect(RIGHT_AREA) }
			assertEquals(0 to 1, circleBadgesIn(LEFT_AREA, size = 50) to circleBadgesIn(RIGHT_AREA, size = 50))
			after { session.clearSelectTool() }
			assertEquals(0, circleBadgesIn(RIGHT_AREA, size = 50))

			after {
				session.setMode(EditorMode.Object)
				session.beginCircleSelect(LEFT_AREA)
			}
			assertEquals(1, circleBadgesIn(LEFT_AREA, size = 50))
		}

	/** Tool badges remain visible even when General Information or all overlays are disabled. */
	@Test
	fun theBadgeShowsWithTheInformationTurnedOff() {
		val infoOff = ViewportOverlayState(OverlaySurface.Viewport2D).also { state -> state[OverlayToggle.Info] = false }
		val masterOff = ViewportOverlayState(OverlaySurface.Viewport2D).also { state -> state.showOverlays = false }

		for (overlays in listOf(infoOff, masterOff)) {
			runComposeUiTest {
				val session = gizmoEditSession()
				mountArmed(session, overlays)
				assertEquals(1, badgesIn(LEFT_AREA))
				after { session.beginCircleSelect(LEFT_AREA) }
				assertEquals(1, circleBadgesIn(LEFT_AREA))
			}
		}
	}
}