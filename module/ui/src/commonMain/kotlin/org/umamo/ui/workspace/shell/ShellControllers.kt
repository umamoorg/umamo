package org.umamo.ui.workspace.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import org.umamo.edit.EditorSession
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.Keymap
import org.umamo.ui.kit.field.LocalScrubCancel
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.kit.menu.LocalMenuBarController
import org.umamo.ui.kit.menu.MenuBarController
import org.umamo.ui.kit.menu.PieMenuNumbering
import org.umamo.ui.kit.textentry.InlineEditController
import org.umamo.ui.kit.textentry.KeyCaptureController
import org.umamo.ui.kit.textentry.LocalInlineEditController
import org.umamo.ui.kit.textentry.LocalKeyCapture
import org.umamo.ui.model.SelectionHandle
import org.umamo.ui.model.clipboard.PasteRunState
import org.umamo.ui.model.mesh.MeshGenerationRunState
import org.umamo.ui.model.mesh.MeshGenerationSessionOptions
import org.umamo.ui.model.repack.AtlasRepackSessionOptions
import org.umamo.ui.settings.LocalQuickSetup
import org.umamo.ui.settings.QuickSetupState
import org.umamo.ui.viewport.LiveMeshPreview
import org.umamo.ui.viewport.LocalLiveMeshPreview
import org.umamo.ui.workspace.AppAlertQueues
import org.umamo.ui.workspace.AreaCameraHub
import org.umamo.ui.workspace.AreaOverlayHub
import org.umamo.ui.workspace.AreaToolbarHub
import org.umamo.ui.workspace.HoveredSurfaceTracker
import org.umamo.ui.workspace.KeyableHover
import org.umamo.ui.workspace.LocalAppAlerts
import org.umamo.ui.workspace.LocalAreaCameraHub
import org.umamo.ui.workspace.LocalAreaOverlayHub
import org.umamo.ui.workspace.LocalAreaToolbarHub
import org.umamo.ui.workspace.LocalHoveredSurfaceTracker
import org.umamo.ui.workspace.LocalKeyableHover
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.area.AreaDragController
import org.umamo.ui.workspace.area.LocalAreaDragController
import org.umamo.ui.workspace.area.LocalSplitterDragCancel
import org.umamo.ui.workspace.area.SplitterDragCancelController
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.hostsOperationStrip
import org.umamo.ui.workspace.layout.InterfaceLayout
import org.umamo.ui.workspace.layout.WorkspaceLayoutController
import org.umamo.ui.workspace.layout.WorkspaceNames
import org.umamo.ui.workspace.layout.firstLeafOrNull
import org.umamo.ui.workspace.operationstrip.LocalOperationStrip
import org.umamo.ui.workspace.operationstrip.LocalOperationStripArea
import org.umamo.ui.workspace.operationstrip.OperationStripState
import org.umamo.ui.workspace.rowdrag.LocalRowDragCancel
import org.umamo.ui.workspace.rowdrag.RowDragCancelController
import org.umamo.ui.workspace.sidebar.AreaSidebarHub
import org.umamo.ui.workspace.sidebar.LocalAreaSidebarHub
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import org.umamo.ui.workspace.spaces.keyformsheet.LocalKeyformSheetViews
import org.umamo.ui.workspace.spaces.outliner.LocalOutlinerFoldHub
import org.umamo.ui.workspace.spaces.outliner.OutlinerFoldHub

/**
 * State and controller seams held for the shell's lifetime.
 *
 * Created once per shell by [rememberShellControllers] so long-lived command tables can capture stable references.
 *
 * @param InterfaceLayout initialLayout  Initial workspace layout.
 * @param Function        onLayoutChange Invoked with every updated layout.
 * @param QuickSetupState quickSetup     Quick Setup visibility retained across document swaps.
 * @param AppAlertQueues  appAlerts      Alert queues retained across document swaps.
 */
internal class ShellControllers(
	initialLayout: InterfaceLayout,
	onLayoutChange: (InterfaceLayout) -> Unit,
	quickSetup: QuickSetupState,
	appAlerts: AppAlertQueues,
) {
	/** The workspaces and their area trees, and every edit to them. */
	val workspaces = WorkspaceLayoutController(initialLayout, onLayoutChange)

	/** Which modal chrome is up, and the queues of the modal alerts. */
	val overlays = ShellOverlayState(quickSetup, appAlerts)

	/** The shell root's focus, the one node the keyboard dispatches from. */
	val focusRequester = FocusRequester()

	/**
	 * Whether the shell root or anything under it holds focus - false once the focused node has left the
	 * composition with nothing taking its place.  Kept by the root and read by the focus reclaim.
	 */
	var rootHoldsFocus: Boolean = false

	/** The corner-drag join and split gesture over the area tree. */
	val dragController = AreaDragController()

	/**
	 * Shared with the menu bar so the root key handler can dismiss an open menu before the keymap claims the
	 * same key (Escape is bound to area.dragCancel).
	 */
	val menuBarController = MenuBarController()

	/**
	 * Shared with inline editors (workspace rename) so that while one is open the root key handler yields the
	 * keyboard to the field - routing Escape to cancel and suppressing its own shortcuts.
	 */
	val inlineEditController = InlineEditController()

	/** Shared with the controls that bind the next key press, which own every key while they wait. */
	val keyCapture = KeyCaptureController()

	/** Shared cancel seam for active row drags across panels. */
	val rowDragCancel = RowDragCancelController()

	/** Shared cancel seam for active number-field scrubs. */
	val scrubCancel = ScrubCancelController()

	/** Shared cancel seam for active splitter drags inside SplitContainer. */
	val splitterDragCancel = SplitterDragCancelController()

	/**
	 * The one in-flight relation pick (a Properties field's eyedropper), resolved by whichever surface the user
	 * clicks next - the viewport pick overlay or an outliner row - and cancelled by Escape.
	 */
	val relationPick = RelationPickController()

	/**
	 * Last-touched editor surface (area id and space kind), read at command dispatch time.
	 */
	val hoveredSurfaces = HoveredSurfaceTracker()

	/**
	 * The camera-bearing areas' per-area controllers, registered by each 2D viewport and UV space for its
	 * lifetime; the view commands resolve the hovered area here at dispatch time (one hub for both surfaces).
	 */
	val areaCameras = AreaCameraHub()

	/**
	 * Shared command routing seam reading live hover and layout state.
	 */
	val routing =
		CommandRouting(
			{ hoveredSurfaces.lastTouched },
			{ hoveredSurfaces.lastTouchedStripHost },
			{ workspaces.layout.activeWorkspace()?.root?.firstLeafOrNull { leaf -> leaf.space.hostsOperationStrip }?.id },
			{ hoveredSurfaces.lastTouchedViewport },
			// A UV editor registers its camera only while it shows a page or a layer.
			{ areaId -> areaCameras.forArea(areaId) != null },
		)

	/** Stable lambda exposing [CommandRouting.operationStripArea] via [LocalOperationStripArea]. */
	val operationStripArea: () -> String? = { routing.operationStripArea() }

	/** The Edit-mode modal transform's live preview, which the sidebar's Vertex / Median panel follows. */
	val liveMeshPreview = LiveMeshPreview()

	/** The keyable property under the pointer, so a keyform insert needs no prior selection. */
	val keyableHover = KeyableHover()

	/** The open keyform sheets, whose armed marquee claims Escape. */
	val keyformSheetViews = KeyformSheetViews()

	/** The open outliners' folds, registered by each for its lifetime; the fold commands resolve one here when they run. */
	val outlinerFolds = OutlinerFoldHub()

	/**
	 * The work surfaces' per-area overlay state, registered by each 2D viewport and UV space for its lifetime;
	 * the overlay commands resolve the hovered area here at dispatch time (one hub for both surfaces).
	 */
	val areaOverlays = AreaOverlayHub()

	/**
	 * The work surfaces' per-area toolbar visibility, registered by each 2D viewport and UV editor for its lifetime;
	 * the toolbar toggle resolves the hovered area here at dispatch time.
	 */
	val areaToolbars = AreaToolbarHub()

	/**
	 * The work surfaces' per-area sidebar state, registered by each 2D viewport and UV editor for its lifetime;
	 * the sidebar commands resolve the hovered area here at dispatch time.
	 */
	val areaSidebars = AreaSidebarHub()

	/**
	 * Atlas repack options remembered for the open document's lifetime.
	 */
	val repackOptions = AtlasRepackSessionOptions()

	/**
	 * Generate Mesh from Art options remembered for the open document's lifetime.
	 */
	val meshGenerationOptions = MeshGenerationSessionOptions()

	/** Tracks whether a Generate Mesh from Art run is in flight across command-table rebuilds. */
	val meshGenerationRun = MeshGenerationRunState()

	/** Tracks whether a paste is still packing art across command-table rebuilds. */
	val pasteRun = PasteRunState()

	/** Operation settings strip disclosure state for the open document's lifetime. */
	val operationStrip = OperationStripState()

	/**
	 * The localized chrome workspace names are made from: the base name of a new one, and what a copy's name adds
	 * to its original's title.  The shell resolves it inside its locale key after every language switch, and the
	 * workspace commands read it when they run.
	 */
	var workspaceNames: WorkspaceNames = WorkspaceNames.Unresolved

	/**
	 * The composition locals these controllers back, for the shell to provide over its whole content.
	 *
	 * @return Array The provided values, one per controller a descendant reads.
	 */
	fun compositionLocals(): Array<ProvidedValue<*>> =
		arrayOf(
			LocalAreaDragController provides dragController,
			LocalMenuBarController provides menuBarController,
			LocalInlineEditController provides inlineEditController,
			LocalKeyCapture provides keyCapture,
			LocalRowDragCancel provides rowDragCancel,
			LocalScrubCancel provides scrubCancel,
			LocalSplitterDragCancel provides splitterDragCancel,
			LocalKeyableHover provides keyableHover,
			LocalKeyformSheetViews provides keyformSheetViews,
			LocalOutlinerFoldHub provides outlinerFolds,
			LocalRelationPick provides relationPick,
			LocalHoveredSurfaceTracker provides hoveredSurfaces,
			LocalAreaCameraHub provides areaCameras,
			LocalAreaOverlayHub provides areaOverlays,
			LocalAreaToolbarHub provides areaToolbars,
			LocalAreaSidebarHub provides areaSidebars,
			LocalOperationStrip provides operationStrip,
			LocalOperationStripArea provides operationStripArea,
			LocalLiveMeshPreview provides liveMeshPreview,
		)

	/**
	 * What the modal key ladder consults for one key event, over these controllers.
	 *
	 * @param EditorSession?   editorSession    The open document's session, or null with no document.
	 * @param SelectionHandle? selection        The object-selection handle, or null with no document.
	 * @param CommandRegistry  commandRegistry  The registry pie picks and the fallthrough dispatch into.
	 * @param Keymap           keymap           The active keymap for the fallthrough dispatch.
	 * @param PieMenuNumbering pieMenuNumbering Which digit picks each choice of the open pie.
	 * @return ShellModalState The ladder's state.
	 */
	fun modalState(
		editorSession: EditorSession?,
		selection: SelectionHandle?,
		commandRegistry: CommandRegistry,
		keymap: Keymap,
		pieMenuNumbering: PieMenuNumbering,
	): ShellModalState =
		ShellModalState(
			overlays = overlays,
			menuBarController = menuBarController,
			inlineEditController = inlineEditController,
			keyCapture = keyCapture,
			editorSession = editorSession,
			selection = selection,
			dragController = dragController,
			splitterDragCancel = splitterDragCancel,
			rowDragCancel = rowDragCancel,
			scrubCancel = scrubCancel,
			relationPick = relationPick,
			keyformSheets = keyformSheetViews,
			commandRegistry = commandRegistry,
			keymap = keymap,
			pieMenuNumbering = pieMenuNumbering,
		)
}

/**
 * The shell's controllers, built on the first composition and kept for the shell's lifetime.
 *
 * @param InterfaceLayout initialLayout  The layout the layout controller starts from; read once.
 * @param Function        onLayoutChange Called with every new layout, for persistence.
 * @return ShellControllers The shell's controllers.
 */
@Composable
internal fun rememberShellControllers(
	initialLayout: InterfaceLayout,
	onLayoutChange: (InterfaceLayout) -> Unit,
): ShellControllers {
	// Retain a live reference so the long-lived layout controller always invokes the latest callback.
	val currentOnLayoutChange by rememberUpdatedState(onLayoutChange)
	// App-scoped holders survive document swaps; read once because command tables capture these overlays.
	val quickSetup = LocalQuickSetup.current
	val appAlerts = LocalAppAlerts.current

	return remember {
		ShellControllers(
			initialLayout = initialLayout,
			onLayoutChange = { newLayout -> currentOnLayoutChange(newLayout) },
			quickSetup = quickSetup ?: QuickSetupState(visible = false),
			appAlerts = appAlerts ?: AppAlertQueues(),
		)
	}
}