package org.umamo.ui.workspace.spaces.viewport2d

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.ParameterSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.structure.rename
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.meshOf
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_bone_auto_name_sides_row
import org.umamo.ui.resources.cmd_bone_flip_names_row
import org.umamo.ui.resources.cmd_copy
import org.umamo.ui.resources.cmd_cut
import org.umamo.ui.resources.cmd_object_bind_automatic_row
import org.umamo.ui.resources.cmd_object_bind_empty_row
import org.umamo.ui.resources.cmd_object_bind_envelope_row
import org.umamo.ui.resources.cmd_object_clear_parent
import org.umamo.ui.resources.cmd_object_delete
import org.umamo.ui.resources.cmd_object_set_parent
import org.umamo.ui.resources.cmd_paste
import org.umamo.ui.resources.cmd_vertex_group_assign_row
import org.umamo.ui.resources.cmd_vertex_group_deselect_row
import org.umamo.ui.resources.cmd_vertex_group_pie
import org.umamo.ui.resources.menu_bone_names
import org.umamo.ui.resources.menu_parent
import org.umamo.ui.resources.menu_weights
import org.umamo.ui.resources.owner_kind_rotation_deformer
import org.umamo.ui.resources.pie_title_add
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_PARAMETER
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import org.umamo.ui.workspace.ViewportHost
import org.umamo.ui.workspace.commands.commandFixtureSession
import org.umamo.ui.workspace.shell.EditorShell
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The surface's test tag. */
private const val SURFACE_TAG = "viewportSurface"

/**
 * A stand-in for the render host whose surface is tagged, so a case can right-click it, and counts the presses that
 * reach it.
 */
private class TaggedViewportHost : ViewportHost {
	/** The presses that reached the surface. */
	var presses = 0

	/**
	 * A tagged surface that records the presses it receives on the main pass.
	 *
	 * @param String   areaId   The hosting area's id (unused; one surface).
	 * @param Modifier modifier The layout modifier the body passes.
	 */
	@Composable
	override fun Viewport2D(areaId: String, modifier: Modifier) {
		Box(
			modifier =
				modifier.testTag(SURFACE_TAG).pointerInput(Unit) {
					awaitPointerEventScope {
						while (true) {
							if (awaitPointerEvent().type == PointerEventType.Press) {
								presses++
							}
						}
					}
				},
		)
	}
}

/**
 * The 2D viewport's context menu, through the real shell: an idle right-click over the surface opens the mode's own
 * rows rather than the area menu, a row runs its command where the pointer was, a gesture live anywhere keeps the menu
 * shut, and the keyboard still reaches the shell once the menu has closed.
 */
@OptIn(ExperimentalTestApi::class)
class ViewportContextMenuTest {
	/**
	 * Mounts the shell over the bundled default settings with [session] open and a tagged viewport surface.
	 *
	 * @param EditorSession session       The open document's session.
	 * @param Function      resolveLabels Runs in the composition, for a case to read the labels it looks rows up by.
	 * @return TaggedViewportHost The surface stand-in.
	 */
	private fun ComposeUiTest.mount(
		session: EditorSession,
		resolveLabels: @Composable () -> Unit = {},
	): TaggedViewportHost {
		val host = TaggedViewportHost()
		val settings = bundledSettings()
		setContent {
			CompositionLocalProvider(
				LocalSettings provides settings,
				LocalEditorSession provides session,
				LocalPuppet provides session.model.value,
			) {
				resolveLabels()
				EditorShell(viewportHost = host, commandRegistry = CommandRegistry())
			}
		}
		waitForIdle()

		return host
	}

	/** Right-clicks the middle of the viewport surface. */
	private fun ComposeUiTest.rightClickTheSurface() {
		onNodeWithTag(SURFACE_TAG).performMouseInput { rightClick(center) }
		waitForIdle()
	}

	/**
	 * How many menu rows read [label], counting only those that can be picked when [pickable].
	 *
	 * @param String  label    The row's text.
	 * @param Boolean pickable Whether to count only enabled rows.
	 * @return Int The count.
	 */
	private fun ComposeUiTest.rowsReading(
		label: String,
		pickable: Boolean = false,
	): Int {
		val matcher = if (pickable) hasText(label) and hasClickAction() else hasText(label)

		return onAllNodes(matcher).fetchSemanticsNodes().size
	}

	/**
	 * How many rows of the open menus read [label], counting only those that can be picked when [pickable].
	 *
	 * @param String  label    The row's text.
	 * @param Boolean pickable Whether to count only enabled rows.
	 * @return Int The count.
	 */
	private fun ComposeUiTest.menuRowsReading(
		label: String,
		pickable: Boolean = false,
	): Int {
		val row = hasText(label) and hasAnyAncestor(isPopup())

		return onAllNodes(if (pickable) row and hasClickAction() else row).fetchSemanticsNodes().size
	}

	/** The number of open popups. */
	private fun ComposeUiTest.popups(): Int = onAllNodes(isPopup()).fetchSemanticsNodes().size

	/**
	 * Rests the pointer on the menu row reading [label], which is what opens a submenu's flyout on the desktop.
	 *
	 * @param String label The row's text.
	 */
	private fun ComposeUiTest.hoverMenuRow(label: String) {
		onNode(hasText(label) and hasAnyAncestor(isPopup()), useUnmergedTree = true).performMouseInput { moveTo(center) }
		waitForIdle()
	}

	/**
	 * Clicks the menu row reading [label].
	 *
	 * @param String label The row's text.
	 */
	private fun ComposeUiTest.clickMenuRow(label: String) {
		onNode(hasText(label) and hasAnyAncestor(isPopup()), useUnmergedTree = true).performMouseInput { click(center) }
		waitForIdle()
	}

	@Test
	fun objectModeOffersItsOwnRowsInsteadOfTheAreaMenu() =
		runComposeUiTest {
			val host = mount(commandFixtureSession(EditorMode.Object))

			rightClickTheSurface()

			assertEquals(1, popups())
			assertEquals(1, rowsReading("Duplicate"))
			assertEquals(1, rowsReading("Toggle Visibility"))
			assertEquals(1, rowsReading("Hide Unselected"))
			assertEquals(1, rowsReading("Unhide All"))
			assertEquals(1, rowsReading("Snap"))
			assertEquals(1, rowsReading("Frame Selected"))
			assertEquals(0, rowsReading("Subdivide Lattice"))
			assertEquals(0, rowsReading("Insert Key"), "keying is Pose mode's")
			assertEquals(0, rowsReading("Close Area"), "the area menu stays on the header")
			assertEquals(1, host.presses, "the surface still saw the press")
		}

	/** Object mode's menu opens with the clipboard, and its rows act on the selected objects, which Edit mode's do not. */
	@Test
	fun theClipboardRowsActOnTheSelectedObjectsInObjectModeAlone() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			val art = SelectionTarget.Drawable(session.model.value.drawables.single().id)
			session.setSelection(Selection(setOf(art), art))
			var labels = emptyList<String>()
			mount(session) { labels = listOf(stringResource(Res.string.cmd_cut), stringResource(Res.string.cmd_copy), stringResource(Res.string.cmd_paste)) }

			rightClickTheSurface()
			assertEquals(listOf(1, 1, 0), labels.map { label -> menuRowsReading(label, pickable = true) }, "nothing was copied yet, so Paste is grayed")
			assertEquals(1, menuRowsReading(labels.last()), "and still listed")
			clickMenuRow(labels[1])

			rightClickTheSurface()
			clickMenuRow(labels[2])
			assertEquals(2, session.model.value.drawables.size)

			rightClickTheSurface()
			clickMenuRow(labels[0])
			assertEquals(listOf(art.id), session.model.value.drawables.map { drawable -> drawable.id }, "Cut took the pasted one, which the paste selected")

			session.setMode(EditorMode.Edit)
			waitForIdle()
			assertEquals(EditorMode.Edit, session.mode.value)
			rightClickTheSurface()
			assertEquals(1, popups())
			assertEquals(listOf(1, 1, 1), labels.map { label -> menuRowsReading(label) })
			assertEquals(listOf(0, 0, 0), labels.map { label -> menuRowsReading(label, pickable = true) }, "objects are on the clipboard, and no vertex is selected")
		}

	@Test
	fun editModeOffersTheTopologyRows() =
		runComposeUiTest {
			mount(commandFixtureSession(EditorMode.Edit))

			rightClickTheSurface()

			assertEquals(1, rowsReading("Merge Vertices"))
			assertEquals(1, rowsReading("Connect Vertices"))
			assertEquals(1, rowsReading("Subdivide Lattice"))
			assertEquals(0, rowsReading("Toggle Visibility"))

			hoverMenuRow("Select")

			assertEquals(1, rowsReading("Select All", pickable = true))
			assertEquals(1, rowsReading("Select Linked"))
			assertEquals(0, rowsReading("Select All of Type"), "the by-kind pairs are Object mode's")
		}

	/** The clipboard rows stand first, as in Object mode, and Cut is grayed since vertices cannot be deleted. */
	@Test
	fun editModeOffersCopyAndPasteAndGraysCut() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Edit)
			val texts = HashMap<String, String>()
			mount(session) {
				texts["cut"] = stringResource(Res.string.cmd_cut)
				texts["copy"] = stringResource(Res.string.cmd_copy)
				texts["paste"] = stringResource(Res.string.cmd_paste)
			}
			val owner = assertNotNull(session.meshSelection.value.activeOwner)
			runOnIdle { session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf(MeshElement.Vertex(0), MeshElement.Vertex(1), MeshElement.Vertex(2))))) }

			rightClickTheSurface()
			assertEquals(listOf(1, 1, 1), listOf("cut", "copy", "paste").map { row -> menuRowsReading(texts.getValue(row)) })
			assertEquals(listOf(0, 1, 0), listOf("cut", "copy", "paste").map { row -> menuRowsReading(texts.getValue(row), pickable = true) }, "nothing was copied yet")
			clickMenuRow(texts.getValue("copy"))

			rightClickTheSurface()
			clickMenuRow(texts.getValue("paste"))
			assertEquals(6, assertNotNull(session.model.value.meshOf(DrawableId("a"))).vertexCount)
		}

	@Test
	fun selectAllOfTypeSelectsThatKindAlone() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			mount(session)
			runOnIdle { session.setSelection(Selection()) }

			rightClickTheSurface()
			hoverMenuRow("Select")
			hoverMenuRow("Select All of Type")
			clickMenuRow("Warp Deformers")

			assertEquals(setOf<SelectionTarget>(SelectionTarget.Deformer(DeformerId("w"))), session.selection.value.targets)
			assertEquals(0, popups(), "the menu closed behind the pick")
		}

	/**
	 * Each by-kind submenu lists its family from the registry the shell registered into: every kind, by the kind
	 * alone, since the submenu's own row already says what picking one does.
	 */
	@Test
	fun eachByKindFamilyListsEveryKindByTheKindAlone() =
		runComposeUiTest {
			mount(commandFixtureSession(EditorMode.Object))

			rightClickTheSurface()
			hoverMenuRow("Select")

			for (family in listOf("Select All of Type", "Invert Selection of Type")) {
				hoverMenuRow(family)

				for (kind in listOf("Parts", "Drawables", "Warp Deformers", "Bones")) {
					assertEquals(1, rowsReading(kind, pickable = true), "$family > $kind")
				}

				assertEquals(0, rowsReading("Select All Parts"), "$family shows no palette title")
			}
		}

	/**
	 * A family a pie draws comes in under the title of the command that opens the pie, with the pie's own labels on
	 * its rows - and never under the family's heading, which reads as the pie's title and not as a menu row.
	 */
	@Test
	fun aPiesFamilyComesInUnderItsOpenersTitle() =
		runComposeUiTest {
			mount(posedBody())

			rightClickTheSurface()
			assertEquals(1, rowsReading("Insert Key"), "only the key command reads this; the key-type pie's title is no row")
			hoverMenuRow("Insert Key by Type")

			// Counted among the menus' rows alone: the fixture's keyform sheet labels its bone's section Bone too.
			for (keyType in listOf("Lattice", "Bone", "Opacity", "Colors", "All")) {
				assertEquals(1, menuRowsReading(keyType), keyType)
			}

			assertEquals(1, menuRowsReading("Lattice", pickable = true), "a posed warp has a lattice to key")
			assertEquals(0, menuRowsReading("Bone", pickable = true), "and no bone")

			assertEquals(0, rowsReading("Insert Lattice Key"), "the rows show no palette title")
		}

	/** The Snap submenu lists the world snaps in the order their table registers them: the cursor's, then the selection's. */
	@Test
	fun theSnapSubmenuListsTheWorldSnaps() =
		runComposeUiTest {
			mount(commandFixtureSession(EditorMode.Object))

			rightClickTheSurface()
			hoverMenuRow("Snap")

			val snaps =
				listOf(
					"Cursor to World Origin",
					"Cursor to Grid",
					"Cursor to Selected",
					"Cursor to Active",
					"Selection to Grid",
					"Selection to Cursor",
					"Selection to Cursor (Keep Offset)",
					"Selection to Active",
				)

			for (snap in snaps) {
				assertEquals(1, rowsReading(snap), snap)
			}

			val tops = snaps.map { snap -> onNode(hasText(snap) and hasAnyAncestor(isPopup()), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top }
			assertEquals(tops.sorted(), tops, "top to bottom in the table's order")
		}

	/**
	 * The Snap submenu sets the selection's snaps off from the cursor's with a rule: the family's two sections are
	 * its two blocks, so the gap where one ends and the other begins is wider than the gap between two rows of one.
	 */
	@Test
	fun theSnapSubmenuSetsTheSelectionsSnapsOffWithARule() =
		runComposeUiTest {
			mount(commandFixtureSession(EditorMode.Object))

			rightClickTheSurface()
			hoverMenuRow("Snap")

			val top = { label: String -> onNode(hasText(label) and hasAnyAncestor(isPopup()), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top }
			val withinTheCursorsBlock = top("Cursor to Active") - top("Cursor to Selected")
			val acrossTheRule = top("Selection to Grid") - top("Cursor to Active")
			val withinTheSelectionsBlock = top("Selection to Cursor") - top("Selection to Grid")

			assertEquals(withinTheCursorsBlock, withinTheSelectionsBlock, "rows of one block are evenly spaced")
			assertTrue(acrossTheRule > withinTheCursorsBlock, "no rule between the cursor's snaps and the selection's: $acrossTheRule against $withinTheCursorsBlock")
		}

	/**
	 * Object mode's menu offers the Add family under its opener's title, a row per kind of deformer, and a pick makes
	 * that deformer over the selection.  Add Angle Parameter is listed beside it and grayed until a bone is selected.
	 */
	@Test
	fun theAddSubmenuMakesABoneOverTheSelection() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			mount(session)

			rightClickTheSurface()
			assertEquals(1, rowsReading("Add Angle Parameter"))
			assertEquals(0, rowsReading("Add Angle Parameter", pickable = true), "no bone is selected")
			hoverMenuRow("Add")

			assertEquals(1, rowsReading("Bone", pickable = true))
			assertEquals(1, rowsReading("Warp Deformer", pickable = true))
			assertEquals(0, rowsReading("Add Bone"), "the rows show no palette title")
			clickMenuRow("Bone")

			val bone = assertNotNull(session.model.value.deformerById[DeformerId("Bone")] as? Deformer.Rotation, "the pick made a bone")
			assertEquals(bone.id, session.model.value.drawables.single().parentDeformerId, "over the selected art")
			assertEquals(0, popups(), "and closed the menu")

			rightClickTheSurface()
			assertEquals(1, rowsReading("Add Angle Parameter", pickable = true), "the new bone is selected, and can take one")
		}

	/**
	 * Object mode's menu offers Delete and the Parent family.  Set Parent is offered while the active deformer has
	 * something selected to take, the binds while art is selected with a deformer of either kind, Clear Parent while
	 * something selected has a parent, and Delete takes the selection.
	 */
	@Test
	fun theParentSubmenuAndDeleteActOnTheSelection() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			val art = SelectionTarget.Drawable(session.model.value.drawables.single().id)
			val warp = SelectionTarget.Deformer(session.model.value.deformers.single().id)
			session.setSelection(Selection(setOf(art, warp), warp))
			var delete = ""
			var parent = ""
			var setParent = ""
			var clearParent = ""
			var binds = emptyList<String>()
			mount(session) {
				delete = stringResource(Res.string.cmd_object_delete)
				parent = stringResource(Res.string.menu_parent)
				setParent = stringResource(Res.string.cmd_object_set_parent)
				clearParent = stringResource(Res.string.cmd_object_clear_parent)
				binds = listOf(stringResource(Res.string.cmd_object_bind_automatic_row), stringResource(Res.string.cmd_object_bind_envelope_row), stringResource(Res.string.cmd_object_bind_empty_row))
			}

			rightClickTheSurface()
			assertEquals(1, menuRowsReading(delete, pickable = true))
			hoverMenuRow(parent)

			assertEquals(1, menuRowsReading(setParent, pickable = true), "the active warp can take the selected art")
			assertEquals(listOf(1, 1, 1), binds.map { bind -> menuRowsReading(bind, pickable = true) }, "a warp is bound to from here, where the pie is a bone's")
			assertEquals(1, menuRowsReading(clearParent), "Clear Parent is listed")
			assertEquals(0, menuRowsReading(clearParent, pickable = true), "and grayed while nothing selected has a parent")
			clickMenuRow(setParent)

			assertEquals(warp.id, session.model.value.drawables.single().parentDeformerId, "the pick put the art under the warp")
			assertEquals(0, popups(), "and closed the menu")

			rightClickTheSurface()
			hoverMenuRow(parent)

			assertEquals(0, menuRowsReading(setParent, pickable = true), "the art is under the warp already")
			assertEquals(1, menuRowsReading(clearParent, pickable = true), "and can leave it")
			clickMenuRow(clearParent)

			assertNull(session.model.value.drawables.single().parentDeformerId)

			rightClickTheSurface()
			clickMenuRow(delete)

			assertTrue(session.model.value.drawables.isEmpty() && session.model.value.deformers.isEmpty(), "Delete took the whole selection")
			assertTrue(session.selection.value.isEmpty, "and left nothing deleted selected")
		}

	/**
	 * Object mode's menu offers the Bone Names family as a submenu, its rows under their short labels, and a pick
	 * renames the selected bone.
	 */
	@Test
	fun theBoneNamesSubmenuRenamesTheSelectedBone() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			var boneNames = ""
			var autoName = ""
			var flip = ""
			var add = ""
			var bone = ""
			mount(session) {
				boneNames = stringResource(Res.string.menu_bone_names)
				autoName = stringResource(Res.string.cmd_bone_auto_name_sides_row)
				flip = stringResource(Res.string.cmd_bone_flip_names_row)
				add = stringResource(Res.string.pie_title_add)
				bone = stringResource(Res.string.owner_kind_rotation_deformer)
			}

			rightClickTheSurface()
			assertEquals(1, menuRowsReading(boneNames), "the family is listed")
			assertEquals(0, menuRowsReading(boneNames, pickable = true), "and grayed with no bone selected")
			hoverMenuRow(add)
			clickMenuRow(bone)
			val made = assertNotNull(session.model.value.deformers.filterIsInstance<Deformer.Rotation>().singleOrNull(), "the fixture's bone, selected")
			session.rename(SelectionTarget.Deformer(made.id), "arm.L")

			rightClickTheSurface()
			hoverMenuRow(boneNames)
			assertEquals(1, menuRowsReading(autoName, pickable = true))
			assertEquals(0, menuRowsReading(session.model.value.deformerById[made.id]!!.name), "the rows show their short labels, not the bone")
			clickMenuRow(flip)

			assertEquals("arm.R", session.model.value.deformerById[made.id]?.name, "the pick flipped the bone's name")
			assertEquals(0, popups(), "and closed the menu")
		}

	/**
	 * Edit mode's menu lists the Vertex Groups family under the title of the command that opens its pie, and the
	 * Weights family beside it.  The fixture's mesh has no group: Assign has nothing to set a weight in, Deselect can
	 * still take the parent's vertices out of the selection, and with no weight to work on the Weights row is grayed.
	 */
	@Test
	fun editModeOffersTheVertexGroupsAndTheWeightTools() =
		runComposeUiTest {
			var vertexGroups = ""
			var assign = ""
			var deselect = ""
			var weights = ""
			mount(commandFixtureSession(EditorMode.Edit)) {
				vertexGroups = stringResource(Res.string.cmd_vertex_group_pie)
				assign = stringResource(Res.string.cmd_vertex_group_assign_row)
				deselect = stringResource(Res.string.cmd_vertex_group_deselect_row)
				weights = stringResource(Res.string.menu_weights)
			}

			rightClickTheSurface()

			assertEquals(1, menuRowsReading(vertexGroups, pickable = true), "the family, under its opener's title")
			assertEquals(1, menuRowsReading(weights), "the weight tools are listed")
			assertEquals(0, menuRowsReading(weights, pickable = true), "and grayed over a mesh with no group")

			hoverMenuRow(vertexGroups)

			assertEquals(1, menuRowsReading(assign), "the rows read their short labels")
			assertEquals(0, menuRowsReading(assign, pickable = true), "a mesh with no group has no weight to set")
			assertEquals(1, menuRowsReading(deselect, pickable = true))
		}

	/** Object mode lists the weight tools too, which there take a whole drawable, and leaves the group's own commands to Edit mode. */
	@Test
	fun objectModeOffersTheWeightToolsAlone() =
		runComposeUiTest {
			var vertexGroups = ""
			var weights = ""
			mount(commandFixtureSession(EditorMode.Object)) {
				vertexGroups = stringResource(Res.string.cmd_vertex_group_pie)
				weights = stringResource(Res.string.menu_weights)
			}

			rightClickTheSurface()

			assertEquals(1, menuRowsReading(weights), "the weight tools are listed")
			assertEquals(0, menuRowsReading(vertexGroups), "a group's own commands need a vertex to act on")
		}

	@Test
	fun poseModeOffersTheKeyingRows() =
		runComposeUiTest {
			mount(posedBody())

			rightClickTheSurface()

			assertEquals(1, rowsReading("Insert Key", pickable = true))
			assertEquals(1, rowsReading("Delete Key"))
			assertEquals(1, rowsReading("Insert Key by Type"))
			assertEquals(1, rowsReading("Clear Pose Edits"))
			assertEquals(0, rowsReading("Clear Pose Edits", pickable = true), "nothing is held to clear")
			assertEquals(0, rowsReading("Subdivide Lattice"), "Pose mode rewrites no lattice")
		}

	@Test
	fun insertKeyframeKeysThePosedWarpWhereThePointerWas() =
		runComposeUiTest {
			val session = posedBody()
			mount(session)

			rightClickTheSurface()
			onAllNodes(hasText("Insert Key") and hasClickAction()).onFirst().performMouseInput { click(center) }
			waitForIdle()

			val grid = assertNotNull((session.model.value.deformerById[LATTICE_RIG_BODY] as Deformer.Warp).geometryGrid)
			assertEquals(listOf(-1f, 0.5f, 1f), grid.axes.single().keys.toList(), "keyed at the pose")
			assertEquals(0, popups(), "the menu closed behind the pick")
		}

	@Test
	fun aGestureLiveAnywhereKeepsTheMenuShut() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			mount(session)
			runOnIdle { session.armZoomRegion("another area") }
			waitForIdle()

			rightClickTheSurface()

			assertEquals(0, popups(), "neither the viewport's menu nor the area's")
		}

	@Test
	fun theKeyboardReachesTheShellAfterThePickedMenuCloses() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			mount(session)
			runOnIdle { session.setSelection(Selection()) }

			rightClickTheSurface()
			onAllNodes(hasText("Toggle Visibility") and hasClickAction()).onFirst().performMouseInput { click(center) }
			waitForIdle()
			assertEquals(0, popups(), "the pick closed the menu")
			onRoot().performKeyInput { pressKey(Key.A) }
			waitForIdle()

			assertFalse(session.selection.value.isEmpty, "A still selects all")
		}

	@Test
	fun theKeyboardReachesTheShellAfterAClickAwayClosesTheMenu() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			mount(session)
			runOnIdle { session.setSelection(Selection()) }

			rightClickTheSurface()
			onNodeWithTag(SURFACE_TAG).performMouseInput { click(topLeft + Offset(4f, 4f)) }
			waitForIdle()
			assertEquals(0, popups(), "the click away closed the menu")
			onRoot().performKeyInput { pressKey(Key.A) }
			waitForIdle()

			assertFalse(session.selection.value.isEmpty, "A still selects all")
		}

	/**
	 * A session over the lattice rig with the body warp posed at 0.5 on the rig's parameter, which is targeted for
	 * keying.
	 *
	 * @return EditorSession The session, in Pose mode.
	 */
	private fun posedBody(): EditorSession {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), mapOf(LATTICE_RIG_PARAMETER to 0.5f))
		session.setParameterSelection(ParameterSelection(setOf(LATTICE_RIG_PARAMETER), LATTICE_RIG_PARAMETER))
		session.setMode(EditorMode.Pose)
		assertEquals(EditorMode.Pose, session.mode.value)

		return session
	}

	/**
	 * Settings over the bundled defaults and an empty in-memory config directory - a first run's.
	 *
	 * @return Settings The loaded settings.
	 */
	private fun bundledSettings(): Settings {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())

		return Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()), runBlocking { defaultSettingsJson() })
	}
}