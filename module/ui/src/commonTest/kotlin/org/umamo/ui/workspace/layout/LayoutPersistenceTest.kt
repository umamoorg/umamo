package org.umamo.ui.workspace.layout

import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.workspace.SpaceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Verifies layout persistence over an in-memory filesystem. */
class LayoutPersistenceTest {
	private val configDir: Path = "/config".toPath()

	/** Minimal defaults with an empty `interface.layout` baseline to trigger seeding. */
	private val defaultJson = """{"interface":{"layout":{"workspaces":[]}},"localization":{"locale":"en"}}"""

	/** Fresh in-memory storage rooted at `/config` and `/data`. */
	private fun storage(): OkioAppStorage {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories(configDir)

		return OkioAppStorage(fileSystem, configDir, "/data".toPath(), "/cache".toPath())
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

	/** Loading an empty layout seeds defaults and persists them. */
	@Test
	fun seedsDefaultsAndWritesBack() {
		val storage = storage()
		val seeded = loadLayout(Settings.load(storage, defaultJson))
		assertEquals(listOf("modelling", "texture", "physics"), seeded.workspaces.map { workspace -> workspace.id })

		val reloaded = loadLayout(Settings.load(storage, defaultJson))
		assertEquals(seeded, reloaded, "the seeded layout must persist (including minted area ids)")
	}

	/** A saved split and active-workspace change survive reload. */
	@Test
	fun editedLayoutSurvivesReload() {
		val storage = storage()
		val settings = Settings.load(storage, defaultJson)
		val seeded = loadLayout(settings)

		val modellingRoot = seeded.workspaces.first { workspace -> workspace.id == "modelling" }.root
		val splitRoot = reduce(modellingRoot, AreaCommand.SplitArea(firstLeaf(modellingRoot).id, SplitOrientation.Vertical))
		assertNotEquals(modellingRoot, splitRoot, "the split must change the tree")
		val edited =
			seeded
				.copy(activeWorkspaceId = "texture")
				.copy(workspaces = seeded.workspaces.map { workspace -> if (workspace.id == "modelling") workspace.copy(root = splitRoot) else workspace })
		saveLayout(settings, edited)

		val reloaded = loadLayout(Settings.load(storage, defaultJson))
		assertEquals(edited, reloaded)
	}

	/** Whole-layout export and decode round-trip identically. */
	@Test
	fun layoutExportRoundTrips() {
		val settings = Settings.load(storage(), defaultJson)
		val seeded = loadLayout(settings)
		val text = assertNotNull(exportLayoutText(settings), "a seeded layout must export")
		assertEquals(seeded, decodeLayoutText(text))
	}

	/** Single-workspace export and decode round-trip identically. */
	@Test
	fun workspaceExportRoundTrips() {
		val seeded = loadLayout(Settings.load(storage(), defaultJson))
		val workspace = seeded.workspaces.first()
		assertEquals(workspace, decodeWorkspaceText(exportWorkspaceText(workspace)))
	}

	/** Layout and workspace JSON shapes do not cross-decode. */
	@Test
	fun importShapesAreDistinct() {
		val settings = Settings.load(storage(), defaultJson)
		val seeded = loadLayout(settings)
		val layoutText = assertNotNull(exportLayoutText(settings))
		val workspaceText = exportWorkspaceText(seeded.workspaces.first())

		assertNull(decodeWorkspaceText(layoutText), "a full layout must not decode as a single workspace")
		assertNull(decodeLayoutText(workspaceText), "a single workspace must not decode as a full layout")
	}

	/** Malformed JSON returns null from both decoders without throwing. */
	@Test
	fun malformedTextDecodesToNull() {
		assertNull(decodeLayoutText("not json at all"))
		assertNull(decodeWorkspaceText("not json at all"))
	}

	/** Unknown space keys degrade to [SpaceKind.Outliner] for forward compatibility. */
	@Test
	fun unknownSpaceKeyDegradesToOutliner() {
		val workspaceText = """{"id":"legacy","root":{"type":"leaf","id":"a","space":"deformerlog"}}"""
		val workspace = assertNotNull(decodeWorkspaceText(workspaceText), "an unknown space key must not fail the decode")
		assertEquals(LeafArea("a", SpaceKind.Outliner), workspace.root)
	}
}