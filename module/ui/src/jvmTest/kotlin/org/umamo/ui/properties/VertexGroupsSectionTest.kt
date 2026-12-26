package org.umamo.ui.properties

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.Selection
import org.umamo.edit.SelectionOps
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.property.setRuntimeTarget
import org.umamo.edit.weight.activeVertexGroupOf
import org.umamo.edit.weight.lockedVertexGroupsOf
import org.umamo.edit.weight.weightEditDrawableId
import org.umamo.edit.weight.weightsAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_vertex_group_assign_row
import org.umamo.ui.resources.cmd_vertex_group_remove_all_row
import org.umamo.ui.resources.cmd_vertex_group_remove_from_all
import org.umamo.ui.resources.cmd_vertex_group_select_row
import org.umamo.ui.resources.cmd_weights_automatic_row
import org.umamo.ui.resources.cmd_weights_limit_total_row
import org.umamo.ui.resources.cmd_weights_normalize_all_row
import org.umamo.ui.resources.cmd_weights_select_over_limit_row
import org.umamo.ui.resources.cmd_weights_smooth_row
import org.umamo.ui.resources.menu_weights
import org.umamo.ui.resources.properties_field_auto_normalize
import org.umamo.ui.resources.properties_field_over_weight_limit
import org.umamo.ui.resources.properties_section_vertex_groups
import org.umamo.ui.resources.properties_vertex_group_lock
import org.umamo.ui.resources.properties_vertex_group_parent
import org.umamo.ui.resources.properties_vertex_group_remove
import org.umamo.ui.resources.properties_vertex_groups_empty
import org.umamo.ui.resources.status_mesh_vertices
import org.umamo.ui.sidebar.ProvideSidebarLocals
import org.umamo.ui.sidebar.builtInSidebarRegistry
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.transform.SkinTestRig
import org.umamo.ui.transform.limitTotalOnSelection
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.commands.inMemorySettings
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.vertexGroupCommands
import org.umamo.ui.workspace.spaces.properties.PropertiesSpace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The Properties panel's Vertex Groups section, mounted on the Data tab over the skin rig with the vertex group
 * commands registered: the list of a drawable's groups under the parent's share, the active row, each group's lock
 * and remove button, the field that adds a group, the buttons that set weights in Edit mode, the weight tools'
 * settings, and the menu.  The rig's strip is weighted to an upper and a lower bone and sits under a cage warp.
 */
@OptIn(ExperimentalTestApi::class)
class VertexGroupsSectionTest {
	private companion object {
		/** The upper bone's name in the mounted rig. */
		const val UPPER_NAME = "Upper Arm"
	}

	private val strip = SkinTestRig.strip
	private val upper = SkinTestRig.upper
	private val lower = SkinTestRig.lower

	/**
	 * A session on the rig with the given drawables selected, the first of them active.  The upper bone goes under a
	 * name of its own, so its row is seen to show the name and not the id.
	 *
	 * @param String drawableIds The ids of the drawables to select.
	 * @return EditorSession The session, in Object mode.
	 */
	private fun sessionShowing(vararg drawableIds: String): EditorSession {
		val rig = SkinTestRig.model()
		val session =
			EditorSession(
				rig.copy(
					deformers = rig.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == upper) deformer.copy(name = UPPER_NAME) else deformer },
					rootChildren = rig.drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
				),
			)
		val targets = drawableIds.map { drawableId -> SelectionTarget.Drawable(DrawableId(drawableId)) }
		session.setSelection(Selection(targets.toSet(), targets.first()))

		return session
	}

	/**
	 * Mounts the Properties panel on its Data tab over [session], at density 1, with the sections above Vertex Groups
	 * folded so the list's add field is the page's one text field.
	 *
	 * @param EditorSession session The session.
	 */
	private fun ComposeUiTest.mount(session: EditorSession) {
		val settings = inMemorySettings()
		val scope = AreaScope("properties")
		val viewState = scope.spaceState(PROPERTIES_VIEW_STATE_KEY) { PropertiesViewState() }
		viewState.activeTab = PropertyTabId.Data
		listOf(MeshSection, TextureSection, BlendSection, BlendShapesSection).forEach { section -> viewState.expandedSections[section.id] = false }
		val commands = CommandRegistry().also { registry -> registry.registerAll(vertexGroupCommands(session, CommandRouting { HoveredSurface("viewport-1", SpaceKind.Viewport2D) })) }
		setContent {
			UmamoTheme {
				ProvideSidebarLocals(
					session,
					builtInSidebarRegistry(),
					LocalDensity provides Density(1f),
					LocalSettings provides settings,
					LocalPropertyTabRegistry provides defaultPropertyTabRegistry(),
				) {
					CompositionLocalProvider(LocalCommands provides commands) {
						Box(modifier = Modifier.size(420.dp, 900.dp)) {
							PropertiesSpace(scope)
						}
					}
				}
			}
		}
		waitForIdle()
	}

	/**
	 * How many rows are marked as the active group and read [name].
	 *
	 * @param String name The row's name.
	 * @return Int The count.
	 */
	private fun ComposeUiTest.activeRowsReading(name: String): Int = onAllNodes(isSelected() and hasText(name)).fetchSemanticsNodes().size

	/**
	 * The deformers [drawableId] has a group of, in the skin's order.
	 *
	 * @param EditorSession session    The session.
	 * @param DrawableId    drawableId The drawable.
	 * @return List<DeformerId> The deformers, empty for a drawable with no skin.
	 */
	private fun groupsOf(session: EditorSession, drawableId: DrawableId): List<DeformerId> =
		session.model.value.drawables.single { drawable -> drawable.id == drawableId }.skin?.influences.orEmpty().map { influence -> influence.deformerId }

	@Test
	fun aSkinnedDrawableListsItsParentThenItsGroupsWithTheFirstGroupActive() =
		runComposeUiTest {
			mount(sessionShowing(strip.raw))

			onNodeWithText(getString(Res.string.properties_section_vertex_groups)).assertExists()
			onNodeWithText(getString(Res.string.properties_vertex_group_parent)).assertExists()
			onNodeWithText(UPPER_NAME).assertExists()
			onNodeWithText(lower.raw).assertExists()
			assertEquals(1, activeRowsReading(UPPER_NAME), "the first group is the active one until another is chosen")
			assertEquals(0, activeRowsReading(lower.raw))
			onAllNodesWithContentDescription(getString(Res.string.properties_vertex_group_lock)).assertCountEquals(2)
			onAllNodesWithContentDescription(getString(Res.string.properties_vertex_group_remove)).assertCountEquals(2)
		}

	/** A drawable with a mesh and no group shows the section, so one can be added, with nothing listed: not even the parent. */
	@Test
	fun aDrawableWithNoGroupShowsAnEmptyList() =
		runComposeUiTest {
			mount(sessionShowing(SkinTestRig.parentShare.raw))

			onNodeWithText(getString(Res.string.properties_section_vertex_groups)).assertExists()
			onNodeWithText(getString(Res.string.properties_vertex_groups_empty)).assertExists()
			onAllNodesWithText(getString(Res.string.properties_vertex_group_parent)).assertCountEquals(0)
		}

	/** A drawable with no mesh has no vertex to weight, and shows no such section. */
	@Test
	fun aDrawableWithNoMeshShowsNoSection() =
		runComposeUiTest {
			val rig = SkinTestRig.model()
			val bare = rig.drawables.first { drawable -> drawable.id == SkinTestRig.parentShare }.copy(id = DrawableId("bare"), name = "bare", mesh = null)
			val session = EditorSession(rig.copy(drawables = rig.drawables + bare, rootChildren = (rig.drawables + bare).map { drawable -> OrgChild.Drawable(drawable.id) }))
			session.setSelection(Selection(setOf(SelectionTarget.Drawable(bare.id)), SelectionTarget.Drawable(bare.id)))
			mount(session)

			onAllNodesWithText(getString(Res.string.properties_section_vertex_groups)).assertCountEquals(0)
		}

	@Test
	fun aClickMakesARowTheActiveGroupAndIsNoUndoStep() =
		runComposeUiTest {
			val session = sessionShowing(strip.raw)
			mount(session)
			val steps = session.historyView.value.steps.size

			onNodeWithText(lower.raw).performClick()
			waitForIdle()

			assertEquals(VertexGroupRef.OfDeformer(lower), session.activeVertexGroupOf(strip))
			assertEquals(1, activeRowsReading(lower.raw))
			assertEquals(0, activeRowsReading(UPPER_NAME))

			onNodeWithText(getString(Res.string.properties_vertex_group_parent)).performClick()
			waitForIdle()

			assertEquals(VertexGroupRef.ParentShare, session.activeVertexGroupOf(strip), "the parent's share can be the active group")
			assertEquals(steps, session.historyView.value.steps.size, "choosing a group is not an edit")
		}

	@Test
	fun aGroupsLockAndRemoveButtonActOnThatGroup() =
		runComposeUiTest {
			val session = sessionShowing(strip.raw)
			mount(session)

			onAllNodesWithContentDescription(getString(Res.string.properties_vertex_group_lock))[1].performClick()
			waitForIdle()

			assertEquals(setOf(lower), session.lockedVertexGroupsOf(strip), "the second lock is the lower bone's")

			onAllNodesWithContentDescription(getString(Res.string.properties_vertex_group_lock))[1].performClick()
			waitForIdle()

			assertEquals(emptySet(), session.lockedVertexGroupsOf(strip), "and a second click unlocks it")

			onAllNodesWithContentDescription(getString(Res.string.properties_vertex_group_remove))[0].performClick()
			waitForIdle()

			assertEquals(listOf(lower), groupsOf(session, strip), "the first remove button is the upper bone's")
			assertEquals("change.weight.removeGroup", session.historyView.value.steps.last().labelKey)
			onAllNodesWithText(UPPER_NAME).assertCountEquals(0)
		}

	@Test
	fun theAddFieldGivesTheDrawableAGroupAndMakesItActive() =
		runComposeUiTest {
			val plain = SkinTestRig.parentShare
			val session = sessionShowing(plain.raw)
			mount(session)

			onNode(hasSetTextAction()).performClick()
			waitForIdle()
			onNode(hasSetTextAction()).performTextInput("low")
			waitForIdle()
			onNodeWithText(lower.raw).performClick()
			waitForIdle()

			assertEquals(listOf(lower), groupsOf(session, plain))
			assertEquals(VertexGroupRef.OfDeformer(lower), session.activeVertexGroupOf(plain))
			assertEquals("change.weight.addGroup", session.historyView.value.steps.last().labelKey)
			assertEquals(1, activeRowsReading(lower.raw), "the new group is listed as the active row")
			onNodeWithText(getString(Res.string.properties_vertex_group_parent)).assertExists()
		}

	/** The buttons are the commands': grayed where there is no vertex to act on, and run under their short labels. */
	@Test
	fun theButtonsRunTheActiveGroupsCommandsInEditMode() =
		runComposeUiTest {
			val session = sessionShowing(strip.raw)
			mount(session)
			val assign = getString(Res.string.cmd_vertex_group_assign_row)

			onNodeWithText(assign).assertIsNotEnabled()

			session.setMode(EditorMode.Edit)
			session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, strip, MeshElement.Vertex(3)))
			waitForIdle()
			onNodeWithText(assign).assertIsEnabled().performClick()
			waitForIdle()

			val skin = assertNotNull(session.model.value.drawables.single { drawable -> drawable.id == strip }.skin)

			assertEquals(mapOf(upper to 1f, lower to 0f), skin.weightsAt(3).associate { entry -> entry.deformerId to entry.weight }, "the last vertex joined the upper bone's group at the session's weight")
			assertEquals("change.weight.assign", session.historyView.value.steps.last().labelKey)

			onNodeWithText(getString(Res.string.cmd_vertex_group_select_row)).performClick()
			waitForIdle()

			assertEquals(4, session.meshSelection.value.elementsOf(strip).size, "Select took every vertex of the upper bone's group")
		}

	/** The count shows while an export would take weight, selects in Edit mode, and goes once the weights fit. */
	@Test
	fun theRowCountsTheVerticesOverTheLimitAndSelectsThem() =
		runComposeUiTest {
			val session = sessionShowing(strip.raw)
			mount(session)
			val label = getString(Res.string.properties_field_over_weight_limit)
			val select = getString(Res.string.cmd_weights_select_over_limit_row)

			onNodeWithText(label).assertExists()
			onNodeWithText(getString(Res.string.status_mesh_vertices, 2, 4)).assertExists()
			onNodeWithText(select).assertIsNotEnabled()

			session.setMode(EditorMode.Edit)
			waitForIdle()
			onNodeWithText(select).assertIsEnabled().performClick()
			waitForIdle()

			assertEquals(setOf<MeshElement>(MeshElement.Vertex(1), MeshElement.Vertex(2)), session.meshSelection.value.elementsOf(strip))

			session.limitTotalOnSelection(null)
			waitForIdle()

			onAllNodesWithText(label).assertCountEquals(0)
			onAllNodesWithText(select).assertCountEquals(0)

			session.undo()
			waitForIdle()

			onNodeWithText(label).assertExists()

			session.setRuntimeTarget(RuntimeTarget.NoTarget)
			waitForIdle()

			onAllNodesWithText(label).assertCountEquals(0)
		}

	/** Over a drawable the Edit session does not hold, the button would select on another mesh, so the row is left out. */
	@Test
	fun theRowIsLeftOutOverADrawableOutsideTheSession() =
		runComposeUiTest {
			val session = sessionShowing(SkinTestRig.upperShare.raw)
			session.setMode(EditorMode.Edit)
			mount(session)

			session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(strip)))
			waitForIdle()

			onNodeWithText(UPPER_NAME).assertExists()
			onAllNodesWithText(getString(Res.string.properties_field_over_weight_limit)).assertCountEquals(0)

			session.setMode(EditorMode.Object)
			waitForIdle()

			onNodeWithText(getString(Res.string.properties_field_over_weight_limit)).assertExists()
		}

	@Test
	fun theWeightAndAutoNormalizeAreTheSessionsOwn() =
		runComposeUiTest {
			val session = sessionShowing(strip.raw)
			mount(session)

			onNodeWithText("1.00").assertExists()
			session.setVertexGroupWeight(0.25f)
			waitForIdle()
			onNodeWithText("0.25").assertExists()

			onNodeWithText(getString(Res.string.properties_field_auto_normalize)).performClick()
			waitForIdle()

			assertEquals(false, session.autoNormalize.value)
		}

	@Test
	fun theMenuListsRemoveFromAllThenTheWeightTools() =
		runComposeUiTest {
			mount(sessionShowing(strip.raw))

			onAllNodesWithText(getString(Res.string.cmd_weights_normalize_all_row)).assertCountEquals(0)
			onNodeWithText(getString(Res.string.menu_weights)).performClick()
			waitForIdle()

			onNodeWithText(getString(Res.string.cmd_vertex_group_remove_from_all)).assertExists()
			onNodeWithText(getString(Res.string.cmd_weights_normalize_all_row)).assertExists()
			onNodeWithText(getString(Res.string.cmd_weights_smooth_row)).assertExists()
			onNodeWithText(getString(Res.string.cmd_weights_limit_total_row)).assertExists()
			onNodeWithText(getString(Res.string.cmd_weights_automatic_row)).assertExists()
			onNodeWithText(getString(Res.string.cmd_vertex_group_remove_all_row)).assertExists()
		}

	/**
	 * In an Edit session over two meshes the panel shows the mesh last clicked, in the viewport or in the Outliner,
	 * and that is the mesh the buttons and the Weights menu act on.  Over a drawable the session does not hold they are
	 * left out.
	 */
	@Test
	fun thePanelFollowsTheMeshLastClickedAndTheButtonsStandOnlyOverAMeshOfTheSession() =
		runComposeUiTest {
			val other = SkinTestRig.upperShare
			val session = sessionShowing(strip.raw, other.raw)
			session.setMode(EditorMode.Edit)
			mount(session)
			val assign = getString(Res.string.cmd_vertex_group_assign_row)
			val weightsMenu = getString(Res.string.menu_weights)

			onNodeWithText(UPPER_NAME).assertExists()
			onNodeWithText(assign).assertExists()
			onNodeWithText(weightsMenu).assertExists()

			session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, other, MeshElement.Vertex(0)))
			waitForIdle()

			onNodeWithText(getString(Res.string.properties_vertex_groups_empty)).assertExists()
			onAllNodesWithText(UPPER_NAME).assertCountEquals(0)
			onNodeWithText(assign).assertExists()

			// A click on the first mesh's row in the Outliner: the panel shows it, and the session works on it.
			session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(strip)))
			waitForIdle()

			onNodeWithText(UPPER_NAME).assertExists()
			onNodeWithText(assign).assertExists()
			assertEquals(strip, session.weightEditDrawableId())

			// A row of a drawable the session does not hold: none of its vertices can be assigned.
			session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(SkinTestRig.lowerShare)))
			waitForIdle()

			onNodeWithText(getString(Res.string.properties_vertex_groups_empty)).assertExists()
			onAllNodesWithText(assign).assertCountEquals(0)
			onAllNodesWithText(weightsMenu).assertCountEquals(0)
			assertEquals(strip, session.weightEditDrawableId(), "the session still works on its own mesh")
		}
}