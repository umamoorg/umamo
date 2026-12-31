package org.umamo.ui.workspace.commands

import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.EditorModeHandle
import org.umamo.ui.model.SelectionHandle
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.workspace.AreaCameraHub
import org.umamo.ui.workspace.AreaOverlayHub
import org.umamo.ui.workspace.AreaToolbarHub
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.ViewportChromeState
import org.umamo.ui.workspace.area.AreaDragController
import org.umamo.ui.workspace.area.SplitterDragCancelController
import org.umamo.ui.workspace.layout.WorkspaceLayoutController
import org.umamo.ui.workspace.layout.WorkspaceNames
import org.umamo.ui.workspace.layout.defaultLayout
import org.umamo.ui.workspace.operationstrip.OperationStripState
import org.umamo.ui.workspace.rowdrag.RowDragCancelController
import org.umamo.ui.workspace.sidebar.AreaSidebarHub
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import org.umamo.ui.workspace.spaces.outliner.OutlinerFoldHub
import kotlin.test.assertEquals

/*
 * Shared fixtures for command-table tests.  Because registration runs inside composables, this
 * mirrors the shell's command-table list so table-wide tests inspect the same set.
 */

/**
 * Creates a session in [mode] with one mesh drawable selected and one warp deformer.
 *
 * @param EditorMode    mode          The target editor mode.
 * @param RuntimeTarget runtimeTarget The document's runtime target.
 * @return EditorSession The session, asserted to be in [mode].
 */
internal fun commandFixtureSession(
	mode: EditorMode,
	runtimeTarget: RuntimeTarget = RuntimeTarget.NoTarget,
): EditorSession {
	val drawable =
		Drawable(
			id = DrawableId("a"),
			name = "a",
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), intArrayOf(0, 1, 2)),
			geometryGrid = null,
		)
	// Pose mode requires a posable deformer; giving the warp a lattice ensures Pose mode selects it
	// instead of falling back to whole-bone selection.
	val warp =
		Deformer.Warp(
			id = DeformerId("w"),
			name = "w",
			parent = null,
			partId = null,
			rows = 1,
			columns = 1,
			isQuadTransform = true,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(intArrayOf(), WarpLatticeForm(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))))),
		)
	val session =
		EditorSession(
			PuppetModel(
				parameters = emptyList(),
				parts = emptyList(),
				deformers = listOf(warp),
				drawables = listOf(drawable),
				rootChildren = emptyList(),
				rootPartId = null,
				runtimeTarget = runtimeTarget,
			),
		)
	val target = SelectionTarget.Drawable(DrawableId("a"))
	session.setSelection(Selection(setOf(target), target))
	session.setMode(mode)
	// Fail fast if mode entry was refused, preventing availability checks from silently running in Object mode.
	assertEquals(mode, session.mode.value, "the fixture must really be in the mode the case names")

	if (mode == EditorMode.Pose) {
		assertEquals(listOf(DeformerId("w")), session.meshSelection.value.deformerIds, "the fixture's Pose mode must pose its lattice")
	}

	return session
}

/**
 * Direct session-backed [SelectionHandle] and [EditorModeHandle] for command tests.
 *
 * @property EditorSession session The backing session.
 */
private class SessionHandles(private val session: EditorSession) : SelectionHandle, EditorModeHandle {
	override val selection: Selection get() = session.selection.value

	/**
	 * Routes a selection to the session.
	 *
	 * @param Selection selection The new selection.
	 */
	override fun set(selection: Selection) {
		session.setSelection(selection)
	}

	override val mode: EditorMode get() = session.mode.value

	/**
	 * Routes a mode change to the session.
	 *
	 * @param EditorMode mode The new mode.
	 */
	override fun set(mode: EditorMode) {
		session.setMode(mode)
	}

	/**
	 * Routes the Edit toggle to the session.
	 */
	override fun toggleEdit() {
		session.toggleEditMode()
	}

	/**
	 * Routes the Pose toggle to the session.
	 */
	override fun togglePose() {
		session.togglePoseMode()
	}
}

/**
 * Loads [Settings] over an in-memory filesystem.
 *
 * @param String defaultsJson The bundled defaults JSON, or an empty object.
 * @return Settings Ephemeral settings instance.
 */
internal fun inMemorySettings(defaultsJson: String = "{}"): Settings {
	val configDirectory = "/config".toPath()
	val fileSystem = FakeFileSystem()
	fileSystem.createDirectories(configDirectory)

	return Settings.load(OkioAppStorage(fileSystem, configDirectory, "/data".toPath(), "/cache".toPath()), defaultsJson)
}

/**
 * English workspace chrome names for command tests.
 *
 * @return WorkspaceNames The fixture names.
 */
internal fun fixtureWorkspaceNames(): WorkspaceNames =
	WorkspaceNames(
		newBaseName = "Workspace",
		copySuffix = "copy",
		builtinTitles = mapOf("modelling" to "Modelling", "texture" to "Texture", "physics" to "Physics"),
	)

/**
 * All commands registered by the shell, settings-backed shell, and app, in registration order.
 *
 * @param EditorSession? session Document session, or null for closed-document tables.
 * @return List<Command> Flattened command list.
 */
internal fun everyCommandTable(session: EditorSession? = null): List<Command> = everyCommandTableFunction(session).flatten()

/**
 * Command lists returned by each table function in registration order.
 *
 * @param EditorSession? session Document session, or null for closed-document tables.
 * @return List<List<Command>> One command list per table function.
 */
internal fun everyCommandTableFunction(session: EditorSession? = null): List<List<Command>> =
	shellCommandTableFunctions(session) +
		listOf(
			workspaceFileCommands({}, {}, {}),
			logCommands {},
			fileCommands({}, {}, {}, {}, { true }, {}, {}, {}, { emptyList() }, {}),
			logFolderCommands {},
			updateCommands {},
			fileExportCommands({ true }, {}, {}),
		)

/**
 * Commands registered by the shell itself, in registration order.
 *
 * @param EditorSession? session Document session, or null for closed-document tables.
 * @return List<Command> Flattened shell command list.
 */
internal fun shellCommandTables(session: EditorSession? = null): List<Command> = shellCommandTableFunctions(session).flatten()

/**
 * Command lists returned by each shell table function in registration order.
 *
 * @param EditorSession? session Document session, or null for closed-document tables.
 * @return List<List<Command>> One command list per shell table function.
 */
private fun shellCommandTableFunctions(session: EditorSession? = null): List<List<Command>> {
	val overlays = ShellOverlayState()
	val workspaces = WorkspaceLayoutController(defaultLayout()) {}
	val routing = CommandRouting { null }
	val availability = SessionAvailability(session)
	val sheets = KeyformSheetViews()
	val handles = session?.let { live -> SessionHandles(live) }

	return listOf(
		chromeCommands(overlays, AreaDragController(), SplitterDragCancelController(), RowDragCancelController(), workspaces) {},
		workspaceCommands(workspaces, overlays) { fixtureWorkspaceNames() },
		documentCommands(overlays),
		viewCommands(AreaCameraHub(), routing, viewportPresent = false),
		overlayCommands(AreaOverlayHub(), routing, viewportPresent = false),
		frameCommands(CommandRegistry(), routing),
		viewportChromeCommands(AreaToolbarHub(), AreaSidebarHub(), routing) { ViewportChromeState() },
		sidebarCommands(AreaSidebarHub(), routing),
		modeCommands(handles, handles),
		historyCommands(session, availability, OperationStripState()),
		clipboardCommands(session, availability, EditorClipboard(), ScrubCancelController(), routing, sheets, null, null),
		objectCommands(session, handles, routing, OutlinerFoldHub(), availability),
		relationCommands(session, RelationPickController(), routing, availability),
		parameterCommands(session, availability),
		transformCommands(session, routing, availability),
		selectCommands(session, routing, sheets, bundledBrushSettings(), availability),
		brushCommands(session, routing, bundledBrushSettings(), availability),
		snapCommands(session, routing, availability, AreaOverlayHub()),
		uvCommands(session, routing, availability),
		topologyCommands(session, routing, availability),
		meshGenerationCommands(availability, routing, null, null),
		latticeCommands(session, routing, availability),
		defaultFormCommands(session, availability),
		addCommands(session, routing, availability),
		boneCommands(session, routing, availability),
		structureCommands(session, routing),
		vertexGroupCommands(session, routing),
		proportionalCommands(session, availability),
		displayCommands(session, availability),
		atlasCommands(availability, routing, null),
		fileArtworkCommands(routing) { null },
		fileImageExportCommands(routing) { null },
		controllerSlotCommands(session, null, availability),
		keyformCommands(session, { null }, routing, sheets, availability),
	)
}