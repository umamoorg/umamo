package org.umamo.ui.workspace.toolbar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.SelectionTarget
import org.umamo.edit.switchEditOwner
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.edit.transform.beginUvOperator
import org.umamo.runtime.model.ElementOwner
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.recordingRegistryOf
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.uv.uvEditSession
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import org.umamo.ui.workspace.ChromeVisibility
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.commands.commandFixtureSession
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.shellCommandTables
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The 2D viewport most cases mount the toolbar in. */
private val VIEWPORT = HoveredSurface("viewport-area", SpaceKind.Viewport2D)

/** The UV editor the toolbar is mounted in. */
private val UV_EDITOR = HoveredSurface("uv-area", SpaceKind.UvEditor)

/**
 * Verifies the toolbar shows the tool family from the command registry, in both work surfaces, and that each button
 * stands for its own area.  Nothing is hovered as far as the commands know, so a button that acts does so by its own area.
 */
@OptIn(ExperimentalTestApi::class)
class WorkSurfaceToolbarTest {
	/**
	 * Mounts one toolbar per surface over [commands], with [session] as the open document.
	 *
	 * @param EditorSession?       session  The open document's session, or null for none.
	 * @param List<HoveredSurface> surfaces The surfaces that show a toolbar, each in a box tagged with its area id.
	 * @param CommandRegistry      commands The registry the toolbar lists its tools from: the shell's tables over
	 *                                      [session] unless a case hands in its own.
	 */
	private fun ComposeUiTest.mountToolbar(
		session: EditorSession?,
		surfaces: List<HoveredSurface> = listOf(VIEWPORT),
		commands: CommandRegistry = CommandRegistry().also { registry -> registry.registerAll(shellCommandTables(session)) },
	) {
		setContent {
			UmamoTheme {
				CompositionLocalProvider(LocalCommands provides commands, LocalEditorSession provides session) {
					Row {
						for (surface in surfaces) {
							Box(modifier = Modifier.testTag(surface.areaId)) {
								WorkSurfaceToolbar(surface.areaId, surface.kind, ChromeVisibility(), passPointerThrough = false)
							}
						}
					}
				}
			}
		}
		waitForIdle()
	}

	/**
	 * The tools whose buttons are lit in one toolbar, by accessible name.
	 *
	 * @param HoveredSurface surface The surface whose toolbar to read.
	 * @return List<String> The lit tools.
	 */
	private fun ComposeUiTest.litTools(surface: HoveredSurface = VIEWPORT): List<String> =
		TOOLS.filter { tool ->
			onAllNodes(isSelected() and hasAnyDescendant(hasContentDescription(tool)) and hasAnyAncestor(hasTestTag(surface.areaId))).fetchSemanticsNodes().isNotEmpty()
		}

	/**
	 * The tools whose buttons can be pressed, by accessible name.
	 *
	 * @return List<String> The enabled tools.
	 */
	private fun ComposeUiTest.enabledTools(): List<String> = TOOLS.filter { tool -> onAllNodes(isEnabled() and hasContentDescription(tool)).fetchSemanticsNodes().isNotEmpty() }

	@Test
	fun theStripIsTheToolFamilyTopToBottom() =
		runComposeUiTest {
			mountToolbar(commandFixtureSession(EditorMode.Edit))

			val tops = TOOLS.map { tool -> onNodeWithContentDescription(tool).assertIsEnabled().getUnclippedBoundsInRoot().top.value }

			assertEquals(tops.sorted(), tops, "the select tools, then Grab, Rotate, Scale, then the brushes")
			assertEquals(TOOLS.size, tops.toSet().size, "one button apiece")
		}

	/** A tool armed or begun in the toolbar's area by any route - its key, the palette - is the one the strip lights. */
	@Test
	fun theArmedToolIsTheOneLit() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			mountToolbar(session)

			assertEquals(emptyList(), litTools())

			runOnIdle { session.beginBoxSelect(VIEWPORT.areaId) }
			waitForIdle()

			assertEquals(listOf("Box Select"), litTools())

			runOnIdle {
				session.clearSelectTool()
				session.beginObjectOperator(MeshOperatorKind.Rotate, VIEWPORT.areaId)
			}
			waitForIdle()

			assertEquals(listOf("Rotate Vertices"), litTools())
		}

	/** An armed brush stays highlighted even while a select tool is active on top of it. */
	@Test
	fun theArmedBrushIsLit() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Edit)
			mountToolbar(session)
			assertEquals(emptyList(), litTools())

			runOnIdle { session.beginBrush(BrushKind.Grab, VIEWPORT.areaId) }
			waitForIdle()
			assertEquals(listOf("Grab Brush"), litTools())

			runOnIdle { session.beginBoxSelect(VIEWPORT.areaId) }
			waitForIdle()
			assertEquals(listOf("Box Select", "Grab Brush"), litTools())

			runOnIdle {
				session.clearSelectTool()
				session.clearBrush()
			}
			waitForIdle()
			assertEquals(emptyList(), litTools())
		}

	/** Brushes are disabled when there is nothing to brush, across mode and edit-owner changes. */
	@Test
	fun theBrushesAreGrayedWhereThereIsNothingToBrush() =
		runComposeUiTest {
			val session = latticeRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_ART)))
			mountToolbar(session)
			onNodeWithContentDescription("Grab Brush").assertIsNotEnabled()

			runOnIdle { session.setMode(EditorMode.Edit) }
			waitForIdle()
			onNodeWithContentDescription("Grab Brush").assertIsEnabled()

			runOnIdle { session.switchEditOwner(ElementOwner.Bone(LATTICE_RIG_TURN)) }
			waitForIdle()
			assertTrue(session.meshSelection.value.editsBones, "fixture: Edit mode has moved to a bone")
			onNodeWithContentDescription("Grab Brush").assertIsNotEnabled()
			onNodeWithContentDescription("Grab Vertices").assertIsEnabled()
		}

	/** Over texture coordinates the brushes are live while a mesh is edited, and grayed over a lattice, which has none. */
	@Test
	fun theUvEditorsBrushesAreGrayedWithoutAMesh() =
		runComposeUiTest {
			val session = latticeRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_ART)))
			session.setMode(EditorMode.Edit)
			mountToolbar(session, listOf(UV_EDITOR))
			assertEquals(TOOLS, enabledTools())

			runOnIdle { session.switchEditOwner(ElementOwner.Deformer(LATTICE_RIG_BODY)) }
			waitForIdle()
			assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(LATTICE_RIG_BODY)), session.meshSelection.value.owners, "fixture: Edit mode has moved to a lattice")

			for (brush in TOOLS.drop(5)) {
				onNodeWithContentDescription(brush).assertIsNotEnabled()
			}
		}

	/** The UV editor offers every tool in Edit mode, all but the brushes in Object mode, and nothing in Pose mode. */
	@Test
	fun theUvEditorsToolsFollowTheMode() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			mountToolbar(session, listOf(UV_EDITOR))
			assertEquals(TOOLS.take(5), enabledTools())

			runOnIdle { session.setMode(EditorMode.Edit) }
			waitForIdle()
			assertEquals(TOOLS, enabledTools())

			runOnIdle { session.setMode(EditorMode.Pose) }
			waitForIdle()
			assertEquals(EditorMode.Pose, session.mode.value, "fixture: the session is in Pose mode")
			assertEquals(emptyList(), enabledTools())
		}

	/** A transform over texture coordinates lights its button like one over the canvas. */
	@Test
	fun aUvTransformLightsItsButton() =
		runComposeUiTest {
			val session = uvEditSession(elements = listOf(MeshElement.Vertex(0)))
			mountToolbar(session, listOf(UV_EDITOR))

			runOnIdle { session.beginUvOperator(MeshOperatorKind.Grab, UV_EDITOR.areaId) }
			waitForIdle()
			assertEquals(listOf("Grab Vertices"), litTools(UV_EDITOR))

			runOnIdle { session.clearUvOperator() }
			waitForIdle()
			assertEquals(emptyList(), litTools(UV_EDITOR))
		}

	/** With several toolbars on screen, only the one whose area holds the tool lights, and a press arms it in that area. */
	@Test
	fun aToolIsLitInItsOwnAreaAlone() =
		runComposeUiTest {
			val secondViewport = HoveredSurface("second-viewport-area", SpaceKind.Viewport2D)
			val surfaces = listOf(VIEWPORT, secondViewport, UV_EDITOR)
			val session = commandFixtureSession(EditorMode.Edit)
			mountToolbar(session, surfaces)

			for (surface in surfaces) {
				onNode(hasContentDescription("Circle Select") and hasAnyAncestor(hasTestTag(surface.areaId))).performClick()
				waitForIdle()
				assertEquals(surface.areaId, session.activeSelectTool.value?.areaId)

				for (other in surfaces) {
					assertEquals(if (other == surface) listOf("Circle Select") else emptyList(), litTools(other), "armed in ${surface.areaId}, read in ${other.areaId}")
				}
			}

			onNode(hasContentDescription("Circle Select") and hasAnyAncestor(hasTestTag(UV_EDITOR.areaId))).performClick()
			waitForIdle()
			assertNull(session.activeSelectTool.value, "the lit button puts the tool down")

			onNode(hasContentDescription("Grab Brush") and hasAnyAncestor(hasTestTag(secondViewport.areaId))).performClick()
			waitForIdle()
			assertEquals(listOf(emptyList(), listOf("Grab Brush"), emptyList()), surfaces.map { surface -> litTools(surface) })

			onNode(hasContentDescription("Grab Brush") and hasAnyAncestor(hasTestTag(UV_EDITOR.areaId))).performClick()
			waitForIdle()
			assertEquals(listOf(emptyList(), emptyList(), listOf("Grab Brush")), surfaces.map { surface -> litTools(surface) })
		}

	/** Every button runs its tool's command with the surface it belongs to. */
	@Test
	fun aButtonRunsItsToolsCommand() =
		runComposeUiTest {
			val dispatched = ArrayList<String>()
			val session = commandFixtureSession(EditorMode.Edit)
			mountToolbar(session, commands = recordingRegistryOf(shellCommandTables(session), dispatched))

			for (tool in TOOLS) {
				onNodeWithContentDescription(tool).performClick()
			}

			waitForIdle()

			assertEquals(
				listOf("mesh.boxSelect", "mesh.circleSelect", "mesh.grab", "mesh.rotate", "mesh.scale", "brush.grab", "brush.push", "brush.relax", "brush.pinch").map { commandId -> "$commandId($VIEWPORT)" },
				dispatched,
			)
		}

	/** With no open document the strip still shows its tools, grayed: the chrome reads the same before the first file opens. */
	@Test
	fun withNoDocumentTheToolsAreShownGrayed() =
		runComposeUiTest {
			mountToolbar(session = null)

			for (tool in TOOLS) {
				onNodeWithContentDescription(tool).assertIsNotEnabled()
			}
		}

	private companion object {
		/** The tools' accessible names, their commands' titles, in the strip's order. */
		val TOOLS = listOf("Box Select", "Circle Select", "Grab Vertices", "Rotate Vertices", "Scale Vertices", "Grab Brush", "Push Brush", "Relax Brush", "Pinch Brush")
	}
}