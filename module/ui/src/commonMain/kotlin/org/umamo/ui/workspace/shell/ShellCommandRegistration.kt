package org.umamo.ui.workspace.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalUriHandler
import org.umamo.edit.EditorSession
import org.umamo.render.SourceArtRasters
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandTable
import org.umamo.ui.help.openLinkQuietly
import org.umamo.ui.model.LocalEditorMode
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalLiveParams
import org.umamo.ui.model.LocalPuppetTextures
import org.umamo.ui.model.LocalPuppetViewportService
import org.umamo.ui.model.LocalSelection
import org.umamo.ui.model.LocalSessionAtlasPages
import org.umamo.ui.model.LocalSourceArtRasters
import org.umamo.ui.model.clipboard.LocalEditorClipboard
import org.umamo.ui.model.clipboard.pasteObjectsLauncher
import org.umamo.ui.model.clipboard.readCopyLauncher
import org.umamo.ui.model.mesh.generateMeshLauncher
import org.umamo.ui.model.mesh.generateQuadMeshLauncher
import org.umamo.ui.model.repack.AtlasRepackHost
import org.umamo.ui.model.repack.atlasRepackLauncher
import org.umamo.ui.progress.LocalProgressTracker
import org.umamo.ui.settings.MESH_GENERATION_PRESET_KEY
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.workspace.KeyformHover
import org.umamo.ui.workspace.LocalViewportChrome
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.commands.ArtworkOperations
import org.umamo.ui.workspace.commands.SessionAvailability
import org.umamo.ui.workspace.commands.addCommands
import org.umamo.ui.workspace.commands.atlasCommands
import org.umamo.ui.workspace.commands.boneCommands
import org.umamo.ui.workspace.commands.brushCommands
import org.umamo.ui.workspace.commands.chromeCommands
import org.umamo.ui.workspace.commands.clipboardCommands
import org.umamo.ui.workspace.commands.controllerSlotCommands
import org.umamo.ui.workspace.commands.defaultFormCommands
import org.umamo.ui.workspace.commands.displayCommands
import org.umamo.ui.workspace.commands.documentCommands
import org.umamo.ui.workspace.commands.fileArtworkCommands
import org.umamo.ui.workspace.commands.fileImageExportCommands
import org.umamo.ui.workspace.commands.frameCommands
import org.umamo.ui.workspace.commands.historyCommands
import org.umamo.ui.workspace.commands.keyformCommands
import org.umamo.ui.workspace.commands.latticeCommands
import org.umamo.ui.workspace.commands.meshGenerationCommands
import org.umamo.ui.workspace.commands.modeCommands
import org.umamo.ui.workspace.commands.objectCommands
import org.umamo.ui.workspace.commands.overlayCommands
import org.umamo.ui.workspace.commands.parameterCommands
import org.umamo.ui.workspace.commands.proportionalCommands
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.relationCommands
import org.umamo.ui.workspace.commands.selectCommands
import org.umamo.ui.workspace.commands.sidebarCommands
import org.umamo.ui.workspace.commands.snapCommands
import org.umamo.ui.workspace.commands.structureCommands
import org.umamo.ui.workspace.commands.topologyCommands
import org.umamo.ui.workspace.commands.transformCommands
import org.umamo.ui.workspace.commands.uvCommands
import org.umamo.ui.workspace.commands.vertexGroupCommands
import org.umamo.ui.workspace.commands.viewCommands
import org.umamo.ui.workspace.commands.viewportChromeCommands
import org.umamo.ui.workspace.commands.workspaceCommands

/**
 * Registers the shell's command tables into [commandRegistry], one effect per group.
 *
 * Declaration order determines blank-query palette order.  Called outside the shell's locale key so
 * language switches do not re-register commands.
 *
 * @param CommandRegistry    commandRegistry Target registry.
 * @param ShellControllers   controllers     Shell controllers captured by the tables.
 * @param ArtworkOperations? artwork         Artwork operations for the open document, or null.
 * @param Function?          exportImage     Export Image handler for a 2D viewport area, or null.
 */
@Composable
internal fun RegisterShellCommands(
	commandRegistry: CommandRegistry,
	controllers: ShellControllers,
	artwork: ArtworkOperations?,
	exportImage: ((viewportAreaId: String?) -> Unit)?,
) {
	val workspaces = controllers.workspaces
	val overlays = controllers.overlays
	val dragController = controllers.dragController
	val splitterDragCancel = controllers.splitterDragCancel
	val rowDragCancel = controllers.rowDragCancel
	val hoveredSurfaces = controllers.hoveredSurfaces
	val keyableHover = controllers.keyableHover
	val keyformSheetViews = controllers.keyformSheetViews
	val areaCameras = controllers.areaCameras
	val areaOverlays = controllers.areaOverlays
	val areaSidebars = controllers.areaSidebars
	val areaToolbars = controllers.areaToolbars
	val repackOptions = controllers.repackOptions
	val meshGenerationOptions = controllers.meshGenerationOptions
	val meshGenerationRun = controllers.meshGenerationRun
	val pasteRun = controllers.pasteRun
	val operationStrip = controllers.operationStrip
	// Read at dispatch because command tables register once per session.
	val currentArtwork by rememberUpdatedState(artwork)
	val currentExportImage by rememberUpdatedState(exportImage)

	// Shared routing seam held for the shell's lifetime so document swaps do not stale-capture it.
	val service = LocalPuppetViewportService.current
	val routing = controllers.routing
	// Read at dispatch because the chrome table registers once.
	val currentUriHandler by rememberUpdatedState(LocalUriHandler.current)
	DisposableEffect(commandRegistry, dragController) {
		val cleanup =
			commandRegistry.registerAll(
				chromeCommands(overlays, dragController, splitterDragCancel, rowDragCancel, workspaces) { url -> currentUriHandler.openLinkQuietly(url) },
			)
		onDispose { cleanup() }
	}
	DisposableEffect(commandRegistry) {
		val cleanup =
			commandRegistry.registerAll(
				workspaceCommands(workspaces, overlays) { controllers.workspaceNames } + documentCommands(overlays),
			)
		onDispose { cleanup() }
	}
	// Re-registered on render service change so availability gates stay accurate.
	DisposableEffect(commandRegistry, service) {
		val cleanup =
			commandRegistry.registerAll(
				viewCommands(areaCameras, routing, service != null) + overlayCommands(areaOverlays, routing, service != null),
			)
		onDispose { cleanup() }
	}
	// Keyed on the registry alone so palette ordering stays stable across renderer changes.
	DisposableEffect(commandRegistry) {
		val cleanup = commandRegistry.registerAll(frameCommands(commandRegistry, routing))
		onDispose { cleanup() }
	}
	// Keyed on the registry alone; toggles read current chrome defaults at dispatch.
	val currentChromeDefaults by rememberUpdatedState(LocalViewportChrome.current)
	DisposableEffect(commandRegistry) {
		val cleanup =
			commandRegistry.registerAll(
				viewportChromeCommands(areaToolbars, areaSidebars, routing) { currentChromeDefaults } + sidebarCommands(areaSidebars, routing),
			)
		onDispose { cleanup() }
	}
	val selection = LocalSelection.current
	val editorMode = LocalEditorMode.current
	DisposableEffect(commandRegistry, selection, editorMode) {
		val cleanup = commandRegistry.registerAll(modeCommands(selection, editorMode))
		onDispose { cleanup() }
	}
	// Document-scoped groups re-register on document swaps to capture the current session.
	val editorSession = LocalEditorSession.current
	// Shared availability tiers keyed on the active session.
	val availability = remember(editorSession) { SessionAvailability(editorSession) }
	// Atlas repack launcher; all captured state changes with the document session.
	val shellScope = rememberCoroutineScope()
	val artRasters = LocalSourceArtRasters.current
	val sessionAtlasPages = LocalSessionAtlasPages.current
	val puppetTextures = LocalPuppetTextures.current
	val progress = LocalProgressTracker.current
	val clipboard = LocalEditorClipboard.current
	val repackAtlas: ((String?) -> Unit)? =
		if (editorSession != null && artRasters != null) {
			atlasRepackLauncher(
				session = editorSession,
				artRasters = artRasters,
				sessionAtlasPages = sessionAtlasPages,
				premultipliedAlpha = puppetTextures?.premultipliedAlpha ?: false,
				scope = shellScope,
				sessionOptions = repackOptions,
				report = { refusalReport -> commandRegistry.invoke("document.repackReport", refusalReport) },
				progress = progress,
			)
		} else {
			null
		}
	// Paste, which packs like the repack when the document lacks some of the copied art.
	val pasteObjects =
		editorSession?.let { session ->
			pasteObjectsLauncher(
				AtlasRepackHost(
					session = session,
					artRasters = artRasters ?: SourceArtRasters { null },
					sessionAtlasPages = sessionAtlasPages,
					premultipliedAlpha = puppetTextures?.premultipliedAlpha ?: false,
					scope = shellScope,
					report = { refusalReport -> commandRegistry.invoke("document.repackReport", refusalReport) },
					rememberOptions = { _, _ -> },
					progress = progress,
				),
				clipboard,
				pasteRun,
			)
		}
	// Its way to what another running editor copied.
	val readCopy = editorSession?.takeIf { clipboard.sharing != null }?.let { session -> readCopyLauncher(session, clipboard, pasteRun, shellScope, progress) }
	// Mesh generation launchers share run state and session options across both commands.
	val settings = LocalSettings.current
	val generateMesh: ((String?) -> Unit)? =
		if (editorSession != null && artRasters != null) {
			generateMeshLauncher(
				session = editorSession,
				artRasters = artRasters,
				sessionAtlasPages = sessionAtlasPages,
				premultipliedAlpha = puppetTextures?.premultipliedAlpha ?: false,
				scope = shellScope,
				sessionOptions = meshGenerationOptions,
				runState = meshGenerationRun,
				seedPresetKey = { settings.getString(MESH_GENERATION_PRESET_KEY) },
				progress = progress,
			)
		} else {
			null
		}
	val generateQuadMesh: ((String?) -> Unit)? =
		if (editorSession != null && artRasters != null) {
			generateQuadMeshLauncher(
				session = editorSession,
				artRasters = artRasters,
				sessionAtlasPages = sessionAtlasPages,
				premultipliedAlpha = puppetTextures?.premultipliedAlpha ?: false,
				scope = shellScope,
				sessionOptions = meshGenerationOptions,
				runState = meshGenerationRun,
				progress = progress,
			)
		} else {
			null
		}
	val brushSettings = LocalBrushSettings.current
	// The clipboard commands and the controller slots capture the pose hand-off in addition to the session.
	val liveParams = LocalLiveParams.current
	DisposableEffect(commandRegistry, editorSession, selection, liveParams) {
		val cleanup =
			commandRegistry.registerAll(
				buildList {
					addAll(historyCommands(editorSession, availability, operationStrip))
					addAll(clipboardCommands(editorSession, availability, clipboard, controllers.scrubCancel, routing, keyformSheetViews, artRasters, pasteObjects, readCopy, liveParams))
					addAll(objectCommands(editorSession, selection, routing, controllers.outlinerFolds, availability))
					addAll(relationCommands(editorSession, controllers.relationPick, routing, availability))
					addAll(parameterCommands(editorSession, availability))
					addAll(transformCommands(editorSession, routing, availability))
					addAll(selectCommands(editorSession, routing, keyformSheetViews, brushSettings, availability))
					addAll(brushCommands(editorSession, routing, brushSettings, availability))
					addAll(snapCommands(editorSession, routing, availability, areaOverlays))
					addAll(uvCommands(editorSession, routing, availability))
					addAll(topologyCommands(editorSession, routing, availability))
					addAll(meshGenerationCommands(availability, routing, generateMesh, generateQuadMesh))
					addAll(latticeCommands(editorSession, routing, availability))
					addAll(defaultFormCommands(editorSession, availability))
					addAll(addCommands(editorSession, routing, availability))
					addAll(boneCommands(editorSession, routing, availability))
					addAll(structureCommands(editorSession, routing))
					addAll(vertexGroupCommands(editorSession, routing))
					addAll(proportionalCommands(editorSession, availability))
					addAll(displayCommands(editorSession, availability))
					addAll(atlasCommands(availability, routing, repackAtlas))
					addAll(fileArtworkCommands(routing) { currentArtwork })
					addAll(fileImageExportCommands(routing) { currentExportImage })
				},
			)
		onDispose { cleanup() }
	}
	DisposableEffect(commandRegistry, editorSession, liveParams) {
		val cleanup = commandRegistry.registerAll(controllerSlotCommands(editorSession, liveParams, availability))
		onDispose { cleanup() }
	}
	// Separate effect because keyform commands also capture hovered keyable state.
	DisposableEffect(commandRegistry, editorSession) {
		val hoveredKeyable: () -> KeyformHover? = { keyableHover.hovered }
		val cleanup =
			commandRegistry.registerAll(
				keyformCommands(editorSession, hoveredKeyable, routing, keyformSheetViews, availability),
			)
		onDispose { cleanup() }
	}
}

/**
 * Ends an armed relation pick whenever a command runs, for as long as the shell is composed.
 *
 * @param CommandRegistry        commandRegistry The registry whose dispatches end the pick.
 * @param RelationPickController relationPick    The shell's relation-pick slot.
 */
@Composable
internal fun EndRelationPickOnCommand(commandRegistry: CommandRegistry, relationPick: RelationPickController) {
	DisposableEffect(commandRegistry, relationPick) {
		val stopObserving = commandRegistry.observeDispatch { relationPick.cancel() }
		onDispose { stopObserving() }
	}
}

/**
 * Ends any edit waiting for a finishing move (such as an extruded bone) before a command outside
 * [CommandTable.leavesAwaitedMove] runs.
 *
 * @param CommandRegistry commandRegistry Registry whose dispatches are observed.
 * @param EditorSession?  session         Open document's session, or null.
 * @return Function Cleanup stopping observation.
 */
internal fun endAwaitedMoveOnCommand(commandRegistry: CommandRegistry, session: EditorSession?): () -> Unit =
	commandRegistry.observeDispatch { command ->
		// Commands outside any registered table are treated as potentially mutating.
		if (command.table?.leavesAwaitedMove != true) {
			session?.endUnmovedMeshOperator()
		}
	}

/**
 * Keeps [endAwaitedMoveOnCommand] in force for as long as the shell is composed over [session].
 *
 * @param CommandRegistry commandRegistry The registry whose dispatches end the edit.
 * @param EditorSession?  session         The open document's session, or null.
 */
@Composable
internal fun EndAwaitedMoveOnCommand(commandRegistry: CommandRegistry, session: EditorSession?) {
	DisposableEffect(commandRegistry, session) {
		val stopObserving = endAwaitedMoveOnCommand(commandRegistry, session)
		onDispose { stopObserving() }
	}
}