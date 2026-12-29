package org.umamo.ui.workspace.layout

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.FilePicker
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.action.CommandRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

/**
 * Verifies workspace export commits the live layout through [LayoutSavePacer] while respecting active splitter drags.
 */
class WorkspaceLayoutFilesTest {
	/** Minimal defaults with an empty `interface.layout` baseline to trigger seeding. */
	private val defaultJson = """{"interface":{"layout":{"workspaces":[]}},"localization":{"locale":"en"}}"""

	/** Minimal shell wiring pairing settings, live layout, [LayoutSavePacer], and [WorkspaceLayoutFiles]. */
	private class Fixture(defaultJson: String) {
		val settings: Settings

		/** Live layout on screen, possibly ahead of the debounced save. */
		var latestLayout: InterfaceLayout

		val pacer: LayoutSavePacer

		val files: WorkspaceLayoutFiles

		init {
			val fileSystem = FakeFileSystem()
			val configDirectory = "/config".toPath()
			fileSystem.createDirectories(configDirectory)
			settings = Settings.load(OkioAppStorage(fileSystem, configDirectory, "/data".toPath(), "/cache".toPath()), defaultJson)
			latestLayout = loadLayout(settings)
			pacer = LayoutSavePacer(latestLayout) { layout -> saveLayout(settings, layout) }
			files = WorkspaceLayoutFiles(settings, CancelledFilePicker, CoroutineScope(Job()), CommandRegistry()) { pacer.saveDebounced(latestLayout) }
		}

		/**
		 * Splits the active workspace's leading area without firing the debounce.
		 *
		 * @return InterfaceLayout The updated live layout.
		 */
		fun splitOnScreen(): InterfaceLayout {
			val root = assertNotNull(latestLayout.activeWorkspace()).root
			val split = latestLayout.withActiveRoot(reduce(root, AreaCommand.SplitArea(firstLeaf(root).id, SplitOrientation.Vertical)))
			assertNotEquals(latestLayout, split, "the split must change the tree")
			latestLayout = split

			return split
		}

		/**
		 * Leading-edge leaf of [node].
		 *
		 * @param AreaNode node The tree to descend.
		 * @return LeafArea The first leaf.
		 */
		private fun firstLeaf(node: AreaNode): LeafArea =
			when (node) {
				is LeafArea -> node
				is SplitNode -> firstLeaf(node.first)
			}
	}

	@Test
	fun anExportWritesTheLayoutOnScreenNotTheOneTheDebounceHasYetToSave() {
		val fixture = Fixture(defaultJson)
		val seeded = fixture.latestLayout
		val split = fixture.splitOnScreen()
		assertEquals(seeded, decodeLayoutText(assertNotNull(exportLayoutText(fixture.settings))), "settings still hold the layout from before the split")

		val exported = decodeLayoutText(assertNotNull(fixture.files.allWorkspacesText()))

		assertEquals(split, exported, "the file is the layout on screen")
		assertEquals(split, loadLayout(fixture.settings), "because the export committed it, which the debounce was about to do anyway")
	}

	@Test
	fun exportingOneWorkspaceWritesItAsItIsOnScreenToo() {
		val fixture = Fixture(defaultJson)
		val split = fixture.splitOnScreen()

		assertEquals(split.activeWorkspace(), fixture.files.activeWorkspaceToExport())
	}

	@Test
	fun anExportNeverWritesALayoutHeldByASplitterDrag() {
		val fixture = Fixture(defaultJson)
		val seeded = fixture.latestLayout
		fixture.pacer.setDragActive(true, seeded)
		fixture.splitOnScreen()

		val exported = decodeLayoutText(assertNotNull(fixture.files.allWorkspacesText()))

		assertEquals(seeded, exported, "a drag in flight holds every write, an export's included; its release commits the layout")
	}
}

/** Picker stub that cancels every dialog. */
private object CancelledFilePicker : FilePicker {
	override suspend fun openFile(extensions: List<String>): PlatformFile? = null

	override suspend fun saveFile(suggestedName: String, extension: String): PlatformFile? = null
}