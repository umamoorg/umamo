package org.umamo.ui.sidebar

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.setMeshSelectMode
import org.umamo.edit.weight.activeVertexGroupOf
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.weightsAt
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.kit.field.LocalScrubCancel
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.LocalPuppetRenderSync
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_weights_copy_vertex_row
import org.umamo.ui.resources.cmd_weights_normalize_vertex_row
import org.umamo.ui.resources.properties_vertex_group_parent
import org.umamo.ui.resources.sidebar_panel_vertex_weights
import org.umamo.ui.resources.sidebar_vertex_weight_copy
import org.umamo.ui.resources.sidebar_vertex_weight_locked
import org.umamo.ui.resources.sidebar_vertex_weight_remove
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.transform.SkinTestRig
import org.umamo.ui.viewport.uv.RecordingPuppetRenderSync
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.vertexGroupCommands
import org.umamo.ui.workspace.sidebar.SidebarState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The sidebar's Vertex Weights panel, mounted on the Item tab over the skin rig with the vertex group commands
 * registered: when it shows, a row per group of the active vertex under the parent's share, a weight typed and
 * scrubbed, a lock, the row's copy and remove buttons, and the two commands under the rows.
 *
 * The rig's strip has vertex 0 on the upper bone whole, vertex 1 half on the upper and a quarter on the lower, vertex
 * 2 the other way about, and vertex 3 on the lower bone whole; the cage above them keeps the quarters left over.
 */
@OptIn(ExperimentalTestApi::class)
class VertexWeightsPanelTest {
	private companion object {
		/** The upper bone's name in the mounted rig. */
		const val UPPER_NAME = "Upper Arm"

		const val GESTURE_GAP_MILLIS = 1000L
		const val GESTURE_STEP_MILLIS = 16L
		const val SCRUB_STEPS = 6
	}

	private val strip = SkinTestRig.strip
	private val upper = SkinTestRig.upper
	private val lower = SkinTestRig.lower

	/**
	 * A session in Edit mode over the strip and a drawable with no group, the given vertices of the strip selected and
	 * the last of them active.  The upper bone goes under a name of its own, so its row is seen to show the name.
	 *
	 * @param IntArray     vertices The strip's vertices, in the order they are clicked.
	 * @param SkinBinding? skin     The strip's skin, or null for the rig's own.
	 * @return EditorSession The session.
	 */
	private fun editing(vararg vertices: Int, skin: SkinBinding? = null): EditorSession {
		val rig = SkinTestRig.model()
		val session =
			EditorSession(
				rig.copy(
					deformers = rig.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == upper) deformer.copy(name = UPPER_NAME) else deformer },
					drawables = rig.drawables.map { drawable -> if (drawable.id == strip && skin != null) drawable.copy(skin = skin) else drawable },
					rootChildren = rig.drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
				),
			)
		val targets = listOf(strip, SkinTestRig.parentShare).map { drawableId -> SelectionTarget.Drawable(drawableId) }
		session.setSelection(Selection(targets.toSet(), targets.first()))
		session.setMode(EditorMode.Edit)

		for (vertexIndex in vertices) {
			click(session, vertexIndex)
		}

		return session
	}

	/**
	 * Adds a vertex to the selection and makes it the active one, as a Shift+click on it does.
	 *
	 * @param EditorSession session     The session.
	 * @param Int           vertexIndex The vertex.
	 * @param DrawableId    drawableId  The mesh it is of; the strip by default.
	 */
	private fun click(session: EditorSession, vertexIndex: Int, drawableId: DrawableId = strip) {
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, drawableId, MeshElement.Vertex(vertexIndex)))
	}

	/**
	 * Mounts an open sidebar over [session] on its Item tab, at density 1.
	 *
	 * @param EditorSession             session     The session.
	 * @param RecordingPuppetRenderSync renderSync  The render sync a scrub previews through.
	 * @param ScrubCancelController     scrubCancel The shell's scrub seam, so a case can cancel the way Escape does.
	 */
	private fun ComposeUiTest.mount(session: EditorSession, renderSync: RecordingPuppetRenderSync = RecordingPuppetRenderSync(), scrubCancel: ScrubCancelController = ScrubCancelController()) {
		val registry = builtInSidebarRegistry()
		val commands = CommandRegistry().also { table -> table.registerAll(vertexGroupCommands(session, CommandRouting { HoveredSurface("viewport-1", SpaceKind.Viewport2D) })) }
		setContent {
			UmamoTheme {
				ProvideSidebarLocals(session, registry, LocalDensity provides Density(1f), LocalPuppetRenderSync provides renderSync, LocalScrubCancel provides scrubCancel) {
					CompositionLocalProvider(LocalCommands provides commands) {
						SidebarDrawerInArea("viewport-1", SidebarState(), width = 420.dp, height = 600.dp)
					}
				}
			}
		}
		waitForIdle()
	}

	/**
	 * Each deformer's weight on one of the strip's vertices.
	 *
	 * @param PuppetModel model       The model.
	 * @param Int         vertexIndex The vertex.
	 * @return Map<DeformerId, Float> The weights by deformer.
	 */
	private fun weights(model: PuppetModel, vertexIndex: Int): Map<DeformerId, Float> =
		assertNotNull(model.drawables.first { drawable -> drawable.id == strip }.skin).weightsAt(vertexIndex).associate { held -> held.deformerId to held.weight }

	/**
	 * Presses on the field showing [text] and drags it right by [pixels], leaving the button down.
	 *
	 * @param String text   The field's text.
	 * @param Float  pixels How far to drag.
	 */
	private fun ComposeUiTest.dragField(text: String, pixels: Float) {
		onNodeWithText(text).performMouseInput {
			advanceEventTime(GESTURE_GAP_MILLIS)
			moveTo(center)
			press()

			for (stepIndex in 1..SCRUB_STEPS) {
				advanceEventTime(GESTURE_STEP_MILLIS)
				moveTo(center + Offset(pixels * stepIndex / SCRUB_STEPS, 0f))
			}
		}
		waitForIdle()
	}

	/**
	 * Clicks the field showing [text] to type in it, replaces the text, and confirms with Enter.
	 *
	 * @param String  text  The field's text.
	 * @param String? typed What to type, or null to confirm the text as it was.
	 */
	private fun ComposeUiTest.typeInto(text: String, typed: String?) {
		onNodeWithText(text).performMouseInput { click() }
		waitForIdle()

		if (typed != null) {
			onNode(hasSetTextAction() and isFocused()).performTextReplacement(typed)
		}

		onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
		waitForIdle()
	}

	/** The panel is up only while the active element is a vertex of a mesh with a group, in Edit mode. */
	@Test
	fun thePanelShowsForAnActiveVertexOfASkinnedMeshAlone() =
		runComposeUiTest {
			val session = editing()
			mount(session)
			val title = getString(Res.string.sidebar_panel_vertex_weights)
			onAllNodesWithText(title).assertCountEquals(0)

			click(session, 1)
			waitForIdle()
			onNodeWithText(title).assertExists()

			click(session, 0, SkinTestRig.parentShare)
			waitForIdle()
			onAllNodesWithText(title).assertCountEquals(0)

			click(session, 1)
			session.setMeshSelectMode(MeshSelectMode.Edge)
			session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, strip, MeshElement.Edge.of(0, 1)))
			waitForIdle()
			onAllNodesWithText(title).assertCountEquals(0)

			session.setMeshSelectMode(MeshSelectMode.Vertex)
			click(session, 1)
			waitForIdle()
			onNodeWithText(title).assertExists()

			session.setMode(EditorMode.Object)
			waitForIdle()
			onAllNodesWithText(title).assertCountEquals(0)
		}

	/** The parent's share comes first and cannot be set; then a row per group the vertex is in, and none for the others. */
	@Test
	fun theRowsAreTheParentsShareAndTheVertexsOwnGroups() =
		runComposeUiTest {
			val session = editing(1)
			mount(session)

			onNodeWithText(getString(Res.string.properties_vertex_group_parent)).assertExists()
			onNodeWithText(UPPER_NAME).assertExists()
			onNodeWithText(lower.raw).assertExists()
			onNodeWithText("0.500").assertExists()
			onAllNodesWithText("0.250").assertCountEquals(2)

			click(session, 0)
			waitForIdle()

			onNodeWithText("1.000").assertExists()
			onNodeWithText("0.000").assertExists()
			onAllNodesWithText(lower.raw).assertCountEquals(0)

			// The parent's number takes no typing.
			onNodeWithText("0.000").performMouseInput { click() }
			waitForIdle()
			onAllNodes(hasSetTextAction()).assertCountEquals(0)
		}

	/** A click on a name makes its group the drawable's active one, the parent's share included. */
	@Test
	fun aNameMakesItsGroupTheActiveOne() =
		runComposeUiTest {
			val session = editing(1)
			mount(session)
			assertEquals(1, onAllNodes(isSelected() and hasText(UPPER_NAME)).fetchSemanticsNodes().size, "the first group is active until another is chosen")

			onNodeWithText(lower.raw).performClick()
			waitForIdle()

			assertEquals(VertexGroupRef.OfDeformer(lower), session.activeVertexGroupOf(strip))
			assertEquals(1, onAllNodes(isSelected() and hasText(lower.raw)).fetchSemanticsNodes().size)
			assertEquals(0, onAllNodes(isSelected() and hasText(UPPER_NAME)).fetchSemanticsNodes().size)

			onNodeWithText(getString(Res.string.properties_vertex_group_parent)).performClick()
			waitForIdle()

			assertEquals(VertexGroupRef.ParentShare, session.activeVertexGroupOf(strip))
		}

	@Test
	fun aTypedWeightIsSetByAssignsRule() =
		runComposeUiTest {
			val session = editing(1)
			mount(session)
			val steps = session.historyView.value.steps.size

			typeInto("0.500", "0.8")

			assertEquals(0.8f, weights(session.model.value, 1).getValue(upper))
			assertEquals(0.2f, weights(session.model.value, 1).getValue(lower), 1e-6f)
			assertEquals(steps + 1, session.historyView.value.steps.size)
			onNodeWithText("0.800").assertExists()
			onNodeWithText("0.200").assertExists()
			onNodeWithText("0.000").assertExists()
		}

	/** A field confirmed as it was is no edit, though the number it shows is rounded. */
	@Test
	fun aFieldLeftAsItWasChangesNothing() =
		runComposeUiTest {
			val rigSkin = assertNotNull(SkinTestRig.model().drawables.first().skin)
			val thirds = SkinBinding(rigSkin.influences.map { influence -> if (influence.deformerId == upper) influence.copy(weights = floatArrayOf(1f, 1f / 3f, 0.25f)) else influence })
			val session = editing(1, skin = thirds)
			mount(session)
			val before = session.model.value

			typeInto("0.333", null)

			assertSame(before, session.model.value)
			onNodeWithText("0.333").assertExists()
		}

	/** While a weight is scrubbed the other rows move with it, and the release is one step holding what they showed. */
	@Test
	fun aScrubMovesTheOtherRowsAndLandsAsOneStep() =
		runComposeUiTest {
			val session = editing(1)
			val renderSync = RecordingPuppetRenderSync()
			mount(session, renderSync)
			val before = session.model.value
			val steps = session.historyView.value.steps.size

			dragField("0.500", 60f)

			val previewed = weights(assertNotNull(renderSync.previewed.lastOrNull(), "the scrub previews"), 1)
			val dragged = previewed.getValue(upper)
			assertTrue(dragged > 0.5f, "a drag to the right raises it, to $dragged")
			assertEquals(1f, dragged + previewed.getValue(lower), 1e-6f)
			assertSame(before, session.model.value, "nothing is committed yet")
			onAllNodesWithText("0.250").assertCountEquals(0)
			onNodeWithText("0.000").assertExists()

			onNodeWithText(UPPER_NAME).performMouseInput { release() }
			waitForIdle()

			assertEquals(previewed, weights(session.model.value, 1))
			assertEquals(steps + 1, session.historyView.value.steps.size, "one scrub is one step")
			assertEquals(1, renderSync.resyncs)
		}

	@Test
	fun aCancelledScrubPutsEveryRowBack() =
		runComposeUiTest {
			val session = editing(1)
			val renderSync = RecordingPuppetRenderSync()
			val scrubCancel = ScrubCancelController()
			mount(session, renderSync, scrubCancel)
			val before = session.model.value

			dragField("0.500", 60f)
			val parked = assertNotNull(scrubCancel.cancel, "the scrub parks its cancel for Escape")
			runOnIdle { parked() }
			waitForIdle()

			assertSame(before, session.model.value)
			assertEquals(1, renderSync.resyncs, "the cancel hands the renderer back")
			onNodeWithText("0.500").assertExists()
			onAllNodesWithText("0.250").assertCountEquals(2)
		}

	/** A lock holds its row: no typing, no copy, the lock where the remove button was, and no copying the vertex whole. */
	@Test
	fun aLockedGroupsRowOnlyShows() =
		runComposeUiTest {
			val session = editing(0, 1)
			mount(session)
			val copy = getString(Res.string.cmd_weights_copy_vertex_row)
			val copyOne = getString(Res.string.sidebar_vertex_weight_copy)
			onNodeWithText(copy).assertIsEnabled()

			session.setLockedVertexGroups(strip, setOf(upper))
			waitForIdle()

			onNodeWithContentDescription(getString(Res.string.sidebar_vertex_weight_locked)).assertIsNotEnabled()
			onAllNodesWithContentDescription(getString(Res.string.sidebar_vertex_weight_remove)).assertCountEquals(1)
			onAllNodesWithContentDescription(copyOne)[0].assertIsNotEnabled()
			onAllNodesWithContentDescription(copyOne)[1].assertIsEnabled()
			onNodeWithText(copy).assertIsNotEnabled()
			onNodeWithText(getString(Res.string.cmd_weights_normalize_vertex_row)).assertIsEnabled()

			onNodeWithText("0.500").performMouseInput { click() }
			waitForIdle()
			onAllNodes(hasSetTextAction()).assertCountEquals(0)
		}

	@Test
	fun aRowsButtonsActOnItsOwnGroup() =
		runComposeUiTest {
			val session = editing(3, 1)
			mount(session)

			onAllNodesWithContentDescription(getString(Res.string.sidebar_vertex_weight_copy))[0].performClick()
			waitForIdle()

			assertEquals(mapOf(upper to 0.5f, lower to 0.5f), weights(session.model.value, 3), "the last vertex took the upper bone's weight")
			assertEquals(mapOf(upper to 0.5f, lower to 0.25f), weights(session.model.value, 1))

			onAllNodesWithContentDescription(getString(Res.string.sidebar_vertex_weight_remove))[1].performClick()
			waitForIdle()

			assertEquals(mapOf(upper to 1f), weights(session.model.value, 1), "the active vertex left the lower bone's group")
			assertEquals(mapOf(upper to 0.5f, lower to 0.5f), weights(session.model.value, 3), "and it alone")
			onAllNodesWithText(lower.raw).assertCountEquals(0)
		}

	/** With the active vertex selected alone there is nothing to copy to, and Normalize still applies. */
	@Test
	fun theCommandsUnderTheRowsActOnTheWholeVertex() =
		runComposeUiTest {
			val session = editing(1)
			mount(session)
			val copy = getString(Res.string.cmd_weights_copy_vertex_row)
			onNodeWithText(copy).assertIsNotEnabled()
			onAllNodesWithContentDescription(getString(Res.string.sidebar_vertex_weight_copy))[0].assertIsNotEnabled()

			onNodeWithText(getString(Res.string.cmd_weights_normalize_vertex_row)).performClick()
			waitForIdle()

			assertEquals(1f, weights(session.model.value, 1).values.sum(), 1e-6f)
			onNodeWithText("0.667").assertExists()

			// The third vertex joins the selection, then the second is clicked again to be the active one.
			click(session, 2)
			click(session, 1)
			waitForIdle()
			onNodeWithText(copy).assertIsEnabled().performClick()
			waitForIdle()

			assertEquals(weights(session.model.value, 1), weights(session.model.value, 2))
		}
}