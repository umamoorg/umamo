package org.umamo.ui.menu

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.chooseEveryRow
import org.umamo.ui.action.familyMenuOf
import org.umamo.ui.action.menuOutline
import org.umamo.ui.action.recordingRegistryOf
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.commands.SessionAvailability
import org.umamo.ui.workspace.commands.commandFixtureSession
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.selectCommands
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verifies the Select menu bar layout, command dispatch, and mode-based enablement. */
class SelectMenuTest {
	/**
	 * Builds a registry with selection commands bound to [session].
	 *
	 * @param EditorSession? session Open document session, or null.
	 * @return CommandRegistry Populated registry.
	 */
	private fun selectRegistry(session: EditorSession?): CommandRegistry =
		CommandRegistry().also { registry -> registry.registerAll(selectCommands(session, CommandRouting { null }, KeyformSheetViews(), bundledBrushSettings(), SessionAvailability(session))) }

	@Test
	fun theRowsDispatchTheSelectCommands() {
		val dispatched = ArrayList<String>()
		val tables = selectCommands(null, CommandRouting { null }, KeyformSheetViews(), bundledBrushSettings(), SessionAvailability(null))
		chooseEveryRow(familyMenuOf(CommandFamily.Select, recordingRegistryOf(tables, dispatched)))

		assertEquals(
			listOf(
				"select.all",
				"select.invert",
				"select.all.parts",
				"select.all.drawables",
				"select.all.warps",
				"select.all.rotations",
				"select.invert.parts",
				"select.invert.drawables",
				"select.invert.warps",
				"select.invert.rotations",
			),
			dispatched,
		)
	}

	/** By-kind submenus sit in a separate block with kind-only row labels. */
	@Test
	fun theMenuIsTwoBlocksAndEachSubmenuNamesItsRowsByTheKindAlone() {
		val kinds = listOf("  Parts", "  Drawables", "  Warp Deformers", "  Bones")

		assertEquals(
			listOf("Select All", "Invert Selection", "---", "Select All of Type >") + kinds + listOf("Invert Selection of Type >") + kinds,
			menuOutline(familyMenuOf(CommandFamily.Select, selectRegistry(commandFixtureSession(EditorMode.Object)))),
		)
	}

	@Test
	fun theByKindSubmenusOpenOnlyInObjectMode() {
		val inObjectMode = familyMenuOf(CommandFamily.Select, selectRegistry(commandFixtureSession(EditorMode.Object)))
		val inEditMode = familyMenuOf(CommandFamily.Select, selectRegistry(commandFixtureSession(EditorMode.Edit)))

		assertEquals(2, inObjectMode.filterIsInstance<MenuItem.Submenu>().size)
		assertTrue(inObjectMode.filterIsInstance<MenuItem.Submenu>().all { submenu -> submenu.enabled })
		assertEquals(2, inEditMode.filterIsInstance<MenuItem.Submenu>().size, "the submenus stay where they are")
		assertTrue(inEditMode.filterIsInstance<MenuItem.Submenu>().none { submenu -> submenu.enabled }, "and cannot open: none of their rows applies")
		assertTrue(inEditMode.filterIsInstance<MenuItem.Action>().all { row -> row.enabled }, "Select All and Invert serve every mode")
	}

	/** All Select menu items are disabled with no document open. */
	@Test
	fun withNoDocumentEveryRowIsGrayed() {
		val menu = familyMenuOf(CommandFamily.Select, selectRegistry(null))

		assertTrue(menu.filterIsInstance<MenuItem.Action>().none { row -> row.enabled })
		assertTrue(menu.filterIsInstance<MenuItem.Submenu>().none { submenu -> submenu.enabled })
	}

	/** An unregistered family yields an empty menu. */
	@Test
	fun aFamilyNothingHasRegisteredOffersNothing() {
		assertEquals(emptyList(), familyMenuOf(CommandFamily.Select, CommandRegistry()))
	}
}