package org.umamo.ui.workspace.spaces

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.umamo.edit.Cursor2d
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.isWithin
import org.umamo.ui.viewport.viewport2d.gizmoEditSession
import org.umamo.ui.viewport.viewport2d.gizmoObjectSession
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.area.setAreaHeader
import org.umamo.ui.workspace.commands.shellCommandTables
import org.umamo.ui.workspace.spaces.parameters.clickDescribed
import org.umamo.ui.workspace.spaces.parameters.clickMenuEntry
import org.umamo.ui.workspace.spaces.parameters.popupShows
import org.umamo.ui.workspace.spaces.parameters.shownInOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies the snap menu on the 2D viewport and UV editor headers: each lists its surface's snap family
 * (cursor snaps, then selection snaps), picking an entry dispatches its command, and the UV editor offers
 * its menu in Object mode as well.
 */
@OptIn(ExperimentalTestApi::class)
class SnapHeaderControlTest {
	/** The 2D viewport's menu lists the eight world snaps, and Cursor to World Origin puts the cursor there. */
	@Test
	fun theViewportMenuListsTheWorldSnapsAndAPickRunsIt() =
		runComposeUiTest {
			val session = gizmoEditSession()
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 1200.dp, puppet = mutableStateOf(session.model.value), session = session)

			clickDescribed(SNAP)

			for (row in VIEWPORT_ROWS) {
				assertTrue(popupShows(row), "the $row row")
			}

			assertEquals(VIEWPORT_ROWS, shownInOrder(VIEWPORT_ROWS.reversed()), "the cursor's snaps, then the selection's, each in its table's order")

			clickMenuEntry(CURSOR_TO_WORLD_ORIGIN)
			val model = session.model.value
			assertEquals(Cursor2d(model.worldOriginX, model.worldOriginZ), session.cursor2d.value, "the cursor sits on the world origin")
			assertFalse(popupShows(CURSOR_TO_WORLD_ORIGIN), "and the pick closed the menu")
		}

	/** The UV editor's menu lists the seven texture-space snaps, and a pick dispatches its UV command. */
	@Test
	fun theUvMenuListsTheTextureSnapsAndAPickDispatchesIt() =
		runComposeUiTest {
			val session = gizmoEditSession()
			val invoked = mutableListOf<String>()
			val commands = CommandRegistry()

			// Copy the UV snap family's commands so they keep their group membership; the real handlers post
			// a request that only a mounted UV overlay collects.
			shellCommandTables(session)
				.filter { command -> command.group?.isWithin(CommandFamily.UvSnap) == true }
				.forEach { snap -> commands.register(snap.copy(handler = { invoked += snap.id })) }

			setAreaHeader(kind = SpaceKind.UvEditor, headerWidth = 1200.dp, puppet = mutableStateOf(session.model.value), session = session, commands = commands)

			clickDescribed(SNAP)

			for (row in UV_ROWS) {
				assertTrue(popupShows(row), "the $row row")
			}

			assertEquals(UV_ROWS, shownInOrder(UV_ROWS.reversed()), "the cursor's snaps lead the menu, though the family registers the selection's first")

			clickMenuEntry(CURSOR_TO_PIXELS)
			assertEquals(listOf("uv.snap.cursorToPixels"), invoked)
		}

	/** In Object mode the UV editor's header carries its snap menu too, whose snaps move placed art there. */
	@Test
	fun theUvHeaderOffersItsSnapMenuInObjectMode() =
		runComposeUiTest {
			val session = gizmoObjectSession()
			setAreaHeader(kind = SpaceKind.UvEditor, headerWidth = 1200.dp, puppet = mutableStateOf(session.model.value), session = session)

			clickDescribed(SNAP)

			for (row in UV_ROWS) {
				assertTrue(popupShows(row), "the $row row")
			}
		}

	private companion object {
		/** The snap chip's accessible name. */
		const val SNAP = "Snap"

		/** The 2D viewport's Cursor to World Origin row. */
		const val CURSOR_TO_WORLD_ORIGIN = "Cursor to World Origin"

		/** The UV editor's Cursor to Pixels row. */
		const val CURSOR_TO_PIXELS = "Cursor to Pixels"

		/** The 2D viewport's rows. */
		val VIEWPORT_ROWS =
			listOf(
				CURSOR_TO_WORLD_ORIGIN,
				"Cursor to Grid",
				"Cursor to Selected",
				"Cursor to Active",
				"Selection to Grid",
				"Selection to Cursor",
				"Selection to Cursor (Keep Offset)",
				"Selection to Active",
			)

		/** The UV editor's rows. */
		val UV_ROWS =
			listOf(
				CURSOR_TO_PIXELS,
				"Cursor to Selected",
				"Cursor to Grid",
				"Selection to Pixels",
				"Selection to Cursor",
				"Selection to Cursor (Keep Offset)",
				"Selection to Grid",
			)
	}
}