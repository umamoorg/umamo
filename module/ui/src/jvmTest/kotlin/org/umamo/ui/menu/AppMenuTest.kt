package org.umamo.ui.menu

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.rename
import org.umamo.runtime.model.DrawableId
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.Keymap
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.chooseEveryRow
import org.umamo.ui.action.defaultKeymap
import org.umamo.ui.action.familyMenuBuilderOf
import org.umamo.ui.action.familyMenuOf
import org.umamo.ui.action.formatAccelerator
import org.umamo.ui.action.menuOutline
import org.umamo.ui.action.recordingRegistryOf
import org.umamo.ui.action.rememberFamilyMenu
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.workspace.commands.commandFixtureSession
import org.umamo.ui.workspace.commands.everyCommandTable
import org.umamo.ui.workspace.commands.everyCommandTableFunction
import org.umamo.ui.workspace.commands.fileCommands
import org.umamo.ui.workspace.commands.registerAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Verifies the application menu bar entries, order, shortcuts, and enablement against the command registry. */
@OptIn(ExperimentalTestApi::class)
class AppMenuTest {
	/**
	 * Builds a registry populated with every command table.
	 *
	 * @param EditorSession? session Session for document-scoped tables, or null.
	 * @return CommandRegistry Populated registry.
	 */
	private fun registryOverEveryTable(session: EditorSession? = null): CommandRegistry = CommandRegistry().also { registry -> registry.registerAll(everyCommandTable(session)) }

	@Test
	fun theBarIsFiveMenusInOrder() {
		assertEquals(
			listOf(CommandFamily.File, CommandFamily.Edit, CommandFamily.Select, CommandFamily.Workspace, CommandFamily.Help),
			APP_MENU_BAR,
		)

		val registry = registryOverEveryTable()

		for (family in APP_MENU_BAR) {
			assertNull(family.parent, "$family is a menu of the bar, not a submenu")
			assertTrue(familyMenuOf(family, registry).isNotEmpty(), "$family has no row")
		}
	}

	/** File menu layout and enablement with no document open. */
	@Test
	fun theFileMenuIsItsFamily() {
		assertEquals(
			listOf(
				"New",
				"Open…",
				"Open Recent > (off)",
				"Save",
				"Save As…",
				"Import >",
				"  Artwork… (off)",
				"  CMO3…",
				"  MOC3…",
				"Export >",
				"  CMO3…",
				"  MOC3…",
				"  Image… (off)",
				"---",
				"Exit",
			),
			menuOutline(familyMenuOf(CommandFamily.File, registryOverEveryTable())),
		)
	}

	/** Open Recent lists each recent file by basename and passes its full path to file.openPath. */
	@Test
	fun openRecentOffersEachRecentFileAndHandsOverItsPath() {
		val recentFiles = listOf("/rigs/hero.uma", "C:\\rigs\\villain.cmo3")
		val dispatched = ArrayList<String>()
		val registry = recordingRegistryOf(fileCommands({}, {}, {}, {}, { true }, {}, {}, {}, { recentFiles }, {}), dispatched)
		val openRecent = familyMenuOf(CommandFamily.File, registry).filterIsInstance<MenuItem.Submenu>().first { submenu -> submenu.label == "Open Recent" }

		assertTrue(openRecent.enabled)
		assertEquals(listOf("hero.uma", "villain.cmo3"), openRecent.items.map { row -> (row as MenuItem.Action).label })

		chooseEveryRow(openRecent.items)

		assertEquals(listOf("file.openPath(/rigs/hero.uma)", "file.openPath(C:\\rigs\\villain.cmo3)"), dispatched)
	}

	/** Open Recent queries recent files dynamically when the menu opens. */
	@Test
	fun openRecentReadsTheRecentFilesAsTheMenuOpens() {
		val recentFiles = ArrayList<String>()
		val registry = CommandRegistry().also { registry -> registry.registerAll(fileCommands({}, {}, {}, {}, { true }, {}, {}, {}, { recentFiles }, {})) }
		val fileMenu = familyMenuBuilderOf(CommandFamily.File, registry)

		assertTrue("Open Recent > (off)" in menuOutline(fileMenu()), "with no recent file there is nothing to open")

		recentFiles.add("/rigs/hero.uma")

		assertEquals(listOf("Open Recent >", "  hero.uma"), menuOutline(fileMenu()).dropWhile { line -> !line.startsWith("Open Recent") }.take(2))
	}

	/** Edit menu layout with no document open. */
	@Test
	fun theEditMenuIsItsFamily() {
		assertEquals(
			listOf("Undo (off)", "Redo (off)", "---", "Cut (off)", "Copy (off)", "Paste (off)", "---", "Settings…"),
			menuOutline(familyMenuOf(CommandFamily.Edit, registryOverEveryTable())),
		)
	}

	/** Undo and Redo enablement reflects the live undo stack when the menu opens. */
	@Test
	fun undoAndRedoGrayWithTheUndoStack() {
		// Use a fresh session so fixture setup steps do not populate the undo stack.
		val session = EditorSession(commandFixtureSession(EditorMode.Object).model.value)
		val editMenu = familyMenuBuilderOf(CommandFamily.Edit, registryOverEveryTable(session))

		assertEquals(listOf("Undo (off)", "Redo (off)"), menuOutline(editMenu()).take(2), "a fresh document has no step either way")

		session.rename(SelectionTarget.Drawable(DrawableId("a")), "renamed")

		assertEquals(listOf("Undo", "Redo (off)"), menuOutline(editMenu()).take(2), "one step to take back")

		session.undo()

		assertEquals(listOf("Undo (off)", "Redo"), menuOutline(editMenu()).take(2), "and then one to take again")
	}

	/** Workspace menu layout and section separators. */
	@Test
	fun theWorkspaceMenuIsItsFamily() {
		assertEquals(
			listOf(
				"Previous Workspace",
				"Next Workspace",
				"---",
				"New Workspace",
				"Reset Workspace",
				"---",
				"Rename",
				"Duplicate",
				"Delete",
				"---",
				"Import Workspace…",
				"Export This Workspace…",
				"Export All Workspaces…",
			),
			menuOutline(familyMenuOf(CommandFamily.Workspace, registryOverEveryTable())),
		)
	}

	/** Menu order follows declared section order regardless of table registration order. */
	@Test
	fun noMenuDependsOnWhichTableRegisteredFirst() {
		val inShellOrder = registryOverEveryTable()
		val reversed = CommandRegistry().also { registry -> everyCommandTableFunction().reversed().forEach { table -> registry.registerAll(table) } }

		for (family in APP_MENU_BAR) {
			assertEquals(menuOutline(familyMenuOf(family, inShellOrder)), menuOutline(familyMenuOf(family, reversed)), "$family")
		}
	}

	/** Each menu row dispatches its corresponding command ID in order. */
	@Test
	fun theRowsDispatchTheirCommands() {
		val dispatched = ArrayList<String>()
		val registry = recordingRegistryOf(everyCommandTable(), dispatched)
		val expected =
			mapOf(
				CommandFamily.File to
					listOf(
						"file.new",
						"file.open",
						"file.save",
						"file.saveAs",
						"file.importArtwork",
						"file.importCmo3",
						"file.importMoc3",
						"file.exportCmo3",
						"file.exportMoc3",
						"file.exportImage",
						"file.exit",
					),
				CommandFamily.Edit to listOf("edit.undo", "edit.redo", "edit.cut", "edit.copy", "edit.paste", "edit.preferences"),
				CommandFamily.Workspace to
					listOf(
						"workspace.prev",
						"workspace.next",
						"workspace.new",
						"workspace.reset",
						"workspace.rename",
						"workspace.duplicate",
						"workspace.delete",
						"workspace.import",
						"workspace.exportThis",
						"workspace.exportAll",
					),
			)

		for ((family, ids) in expected) {
			dispatched.clear()
			chooseEveryRow(familyMenuOf(family, registry))

			assertEquals(ids, dispatched, "$family")
		}
	}

	/** Menu rows display their bound shortcut, or null when unbound. */
	@Test
	fun aRowShowsTheChordItsCommandIsBoundTo() {
		val keymap = defaultKeymap()
		val saveChord = assertNotNull(keymap.chordFor("file.save"), "the default keymap binds Save")
		val rows = familyMenuOf(CommandFamily.File, registryOverEveryTable(), keymap).filterIsInstance<MenuItem.Action>().associateBy { row -> row.label }

		assertEquals(formatAccelerator(saveChord), rows.getValue("Save").shortcut)
		assertEquals(keymap.chordFor("file.exit")?.let { chord -> formatAccelerator(chord) }, rows.getValue("Exit").shortcut)
		assertNull(familyMenuOf(CommandFamily.File, registryOverEveryTable(), Keymap(emptyMap())).filterIsInstance<MenuItem.Action>().first().shortcut, "an unbound command shows none")
	}

	/** Menu recomposes when its command table is registered after initial composition. */
	@Test
	fun aTableRegisteredAfterTheBarWasBuiltReachesIt() =
		runComposeUiTest {
			val commands = CommandRegistry()
			var editMenu: (() -> List<MenuItem>)? = null
			setContent {
				CompositionLocalProvider(LocalCommands provides commands, LocalKeymap provides Keymap(emptyMap())) {
					editMenu = rememberFamilyMenu(CommandFamily.Edit)
				}
			}
			waitForIdle()
			assertEquals(emptyList(), checkNotNull(editMenu)(), "nothing is registered yet")

			runOnIdle { commands.registerAll(everyCommandTable()) }
			waitForIdle()

			assertEquals(listOf("Undo (off)", "Redo (off)", "---", "Cut (off)", "Copy (off)", "Paste (off)", "---", "Settings…"), menuOutline(checkNotNull(editMenu)()), "the registration recomposed the menu")
		}
}