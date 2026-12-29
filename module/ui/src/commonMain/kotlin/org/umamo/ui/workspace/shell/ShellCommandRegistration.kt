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
import org.umamo.ui.workspace.KeyformHover
import org.umamo.ui.workspace.LocalViewportChrome
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.commands.ArtworkOperations
import org.umamo.ui.workspace.commands.SessionAvailability
import org.umamo.ui.workspace.commands.addCommands
import org.umamo.ui.workspace.commands.atlasCommands
import org.umamo.ui.workspace.commands.boneCommands
import org.umamo.ui.workspace.commands.chromeCommands
import org.umamo.ui.workspace.commands.clipboardCommands
import org.umamo.ui.workspace.commands.controllerSlotCommands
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
 * Registers the shell's own command tables (the commands package) into [commandRegistry], one effect per
 * group, for as long as the shell is composed.
 *
 * Each group's effect keys on the state its handlers close over, and registerAll returns the matching
 * cleanup so registration and unregistration can never drift apart.  The effects start in the order they
 * are declared here, and that is the order the palette lists the commands in.  The shell calls this
 * outside its locale key, so a language switch re-registers nothing.
 *
 * @param CommandRegistry    commandRegistry The registry to register into.
 * @param ShellControllers   controllers     The shell's controllers the tables close over.
 * @param ArtworkOperations? artwork         The app's artwork orchestrations over the hovered area, or null
 *   when no open document can take artwork.
 * @param Function?          exportImage     Export Image over the 2D viewport area the routing resolves, or
 *   null when nothing can be captured.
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
	// Read at dispatch: the command table registers once per session, and the app hands in a fresh
	// collaborator per composition.
	val currentArtwork by rememberUpdatedState(artwork)
	val currentExportImage by rememberUpdatedState(exportImage)

	// ONE routing seam serves every group, held by the controllers for the shell's lifetime (the Properties
	// panel's transform rows reach its strip-area answer through LocalOperationStripArea), so it cannot go
	// stale across a document swap and the groups that must NOT re-register on one can hold it safely.
	val service = LocalPuppetViewportService.current
	val routing = controllers.routing
	// Read at dispatch: the chrome table registers once, and the handler the platform provides is the
	// composition's to change.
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
	// Viewport navigation and overlay commands dispatch to the hovered surface at invocation time: the
	// hovered area's camera controller or overlay state through its hub (2D viewport or UV editor), a
	// no-op when none is registered.  Re-registered when the render service changes (a new document /
	// renderer), which flips the availability gate.
	DisposableEffect(commandRegistry, service) {
		val cleanup =
			commandRegistry.registerAll(
				viewCommands(areaCameras, routing, service != null) + overlayCommands(areaOverlays, routing, service != null),
			)
		onDispose { cleanup() }
	}
	// Frame All resolves the hovered editor to the command that editor means and re-dispatches THAT, so
	// it keys on the registry alone: it carries no viewport gate (a keyform sheet frames with no renderer
	// at all), and re-registering it on a renderer change would only shuffle its palette position.
	DisposableEffect(commandRegistry) {
		val cleanup = commandRegistry.registerAll(frameCommands(commandRegistry, routing))
		onDispose { cleanup() }
	}
	// The viewport chrome toggles and the sidebar tab commands key on the registry alone: the chrome exists with
	// no renderer behind its area, and re-registering them on a renderer change would only shuffle their palette
	// position.  The toggles read the application's chrome defaults when they run.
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
	// The document-scoped groups, re-registered on a document swap so their handlers close over the
	// current session.  They do not key on the render service: the pointer's area resolves through the
	// shared routing seam, which reads it live, so a renderer change has nothing to re-register here.
	val editorSession = LocalEditorSession.current
	// One tier set shared by every document-scoped group below, so the tables hold the same availability
	// objects rather than copies apiece.  Keyed on the session exactly as their effects are.
	val availability = remember(editorSession) { SessionAvailability(editorSession) }
	// The repack orchestration the atlas table dispatches: decode + pack off-thread, one commit, the
	// refusal report routed through the shell's own modal chrome.  Every collaborator here changes
	// with the document - and so with the session the effect below keys on - so the closure never
	// outlives what it captured.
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
	// Generate Mesh from Art and Generate Quad Mesh, the same shape: the run off-thread, its strip, and the
	// window's memory of each command's last options, one run at a time across both; the settings' preset
	// seeds the first from-art run and is read when the command fires.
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
	DisposableEffect(commandRegistry, editorSession, selection) {
		val cleanup =
			commandRegistry.registerAll(
				buildList {
					addAll(historyCommands(editorSession, availability, operationStrip))
					addAll(clipboardCommands(editorSession, availability, clipboard, controllers.scrubCancel, routing, keyformSheetViews, artRasters, pasteObjects, readCopy))
					addAll(objectCommands(editorSession, selection, availability))
					addAll(relationCommands(editorSession, controllers.relationPick, routing, availability))
					addAll(parameterCommands(editorSession, availability))
					addAll(transformCommands(editorSession, routing, availability))
					addAll(selectCommands(editorSession, routing, keyformSheetViews, availability))
					addAll(snapCommands(editorSession, routing, availability, areaOverlays))
					addAll(uvCommands(editorSession, routing, availability))
					addAll(topologyCommands(editorSession, routing, availability))
					addAll(meshGenerationCommands(availability, routing, generateMesh, generateQuadMesh))
					addAll(latticeCommands(editorSession, routing, availability))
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
	// The controller slots close over the pose seam as well as the session: a knob previews the pose and commits it.
	val liveParams = LocalLiveParams.current
	DisposableEffect(commandRegistry, editorSession, liveParams) {
		val cleanup = commandRegistry.registerAll(controllerSlotCommands(editorSession, liveParams, availability))
		onDispose { cleanup() }
	}
	// The keyform-authoring group, its own table because it closes over the hovered KEYABLE rather than
	// the session alone - the property the insert / delete write to, resolved at dispatch time.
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
 * Ends an edit of [session] that is still waiting on the move that finishes it, a bone being extruded, before any
 * command that could record a step over it runs ([CommandTable.leavesAwaitedMove]).  The command then runs on the
 * document as it was before that edit.
 *
 * @param CommandRegistry commandRegistry The registry whose dispatches end the edit.
 * @param EditorSession?  session         The open document's session, or null.
 * @return Function The cleanup that stops it.
 */
internal fun endAwaitedMoveOnCommand(commandRegistry: CommandRegistry, session: EditorSession?): () -> Unit =
	commandRegistry.observeDispatch { command ->
		// A command no table registered is not known to be harmless, so it ends the edit too.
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