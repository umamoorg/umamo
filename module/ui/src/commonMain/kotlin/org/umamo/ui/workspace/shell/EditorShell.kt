package org.umamo.ui.workspace.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.Keymap
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.defaultKeymap
import org.umamo.ui.action.rememberFamilyMenu
import org.umamo.ui.kit.Surface
import org.umamo.ui.kit.menu.MenuBar
import org.umamo.ui.kit.menu.TopLevelMenu
import org.umamo.ui.l10n.ProvideAppLocale
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalSelection
import org.umamo.ui.progress.LocalProgressTracker
import org.umamo.ui.properties.LocalPropertyTabRegistry
import org.umamo.ui.properties.PropertyTab
import org.umamo.ui.properties.defaultPropertyTabRegistry
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.workspace_copy_suffix
import org.umamo.ui.resources.workspace_new_name
import org.umamo.ui.settings.rememberPieMenuNumbering
import org.umamo.ui.sidebar.LocalSidebarRegistry
import org.umamo.ui.sidebar.SidebarRegistry
import org.umamo.ui.sidebar.rememberSidebarRegistry
import org.umamo.ui.theme.LocalRestingPointerIcon
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.workspace.LocalSpaceRegistry
import org.umamo.ui.workspace.LocalViewportHost
import org.umamo.ui.workspace.SpaceDescriptor
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.ViewportHost
import org.umamo.ui.workspace.area.AreaDragController
import org.umamo.ui.workspace.area.AreaDragOverlay
import org.umamo.ui.workspace.area.AreaTree
import org.umamo.ui.workspace.area.SPLIT_ARM_DISTANCE
import org.umamo.ui.workspace.commands.ArtworkOperations
import org.umamo.ui.workspace.layout.InterfaceLayout
import org.umamo.ui.workspace.layout.WorkspaceLayoutController
import org.umamo.ui.workspace.layout.WorkspaceNames
import org.umamo.ui.workspace.layout.defaultLayout
import org.umamo.ui.workspace.statusbar.StatusBar

/*
 * The window's shell.  This is the one package that may import any other under workspace, the spaces
 * included; no production code under workspace imports it back.
 *
 *  - EditorShell.kt: the wiring.  It builds the controllers, registers the commands, reclaims focus, and
 *    lays out the window: the menu and tab row, the area tree, the status bar, then the overlays.
 *  - ShellControllers.kt: everything the shell remembers for its lifetime, and the locals they back.
 *  - ShellCommandRegistration.kt: the shell's own command tables, registered in palette order, and the
 *    observer that ends a relation pick on any command.
 *  - ShellFocus.kt: keeping the keyboard on the root.
 *  - ModalKeyLadder.kt, over ShellModalState.kt and ShellKeyStroke.kt: the Escape / Enter ladder that
 *    runs before the keymap.
 *  - ShellTextEntry.kt: the press that ends text entry.  ShellCursorClaim.kt: the window-wide cursor.
 *  - ShellCursorOverlays.kt (drawing the pie menu tables from workspace/commands/ViewportPieMenus.kt): the
 *    overlays anchored at the window pointer.  ShellModalOverlays.kt: the modal dialogs, in stacking order.
 *  - WorkspaceTabs.kt: the workspace tab strip.
 *  - EditorShellPersistence.kt: the settings-backed wrapper apps mount, and LogExport.kt, the log export
 *    it registers.
 *  - DefaultSpaces.kt: the table wiring each space kind to its body.
 */

/**
 * The editor shell displaying workspace tabs over a recursive area tree, with the command palette overlaid.
 *
 * Self-contained with built-in defaults, while collaborators are injectable for the GL viewport,
 * overrides, command registry, localization, keymap, persistence, artwork, and image export.
 *
 * @param InterfaceLayout    initialLayout        Starting layout.
 * @param ViewportHost?      viewportHost         Draws 2D viewport areas, or null when no render service exists.
 * @param Map                spaceOverrides       Per-kind space descriptors layered over the base registry.
 * @param List               propertyTabOverrides Property tabs layered over the base tab set.
 * @param CommandRegistry    commandRegistry      Action registry (may be pre-populated by the app).
 * @param SidebarRegistry    sidebarRegistry      Window-scoped tabs and panels shared across document swaps.
 * @param List               appMenu              Top-level menu families shown left of workspace tabs; empty hides the bar.
 * @param String             languageTag          Active UI language (BCP-47).
 * @param Keymap             keymap               Active keymap.
 * @param Function           onLayoutChange       Called with each updated layout for persistence.
 * @param Function           onLayoutDragChange   Called with true when a splitter drag begins and false when it ends.
 * @param ArtworkOperations? artwork              Artwork operations over the active area, or null.
 * @param Function?          exportImage          Image export handler receiving the target 2D viewport area id, or null.
 */
@Composable
fun EditorShell(
	initialLayout: InterfaceLayout = defaultLayout(),
	viewportHost: ViewportHost? = null,
	spaceOverrides: Map<SpaceKind, SpaceDescriptor> = emptyMap(),
	propertyTabOverrides: List<PropertyTab> = emptyList(),
	commandRegistry: CommandRegistry = remember { CommandRegistry() },
	sidebarRegistry: SidebarRegistry = rememberSidebarRegistry(),
	appMenu: List<CommandFamily> = emptyList(),
	languageTag: String = "en",
	keymap: Keymap = defaultKeymap(),
	onLayoutChange: (InterfaceLayout) -> Unit = {},
	onLayoutDragChange: (Boolean) -> Unit = {},
	artwork: ArtworkOperations? = null,
	exportImage: ((viewportAreaId: String?) -> Unit)? = null,
) {
	val controllers = rememberShellControllers(initialLayout, onLayoutChange)
	val currentOnLayoutDragChange by rememberUpdatedState(onLayoutDragChange)
	val spaceRegistry = remember(spaceOverrides) { defaultSpaceRegistry().withOverrides(spaceOverrides) }
	val propertyTabRegistry =
		remember(propertyTabOverrides) { defaultPropertyTabRegistry().withOverrides(propertyTabOverrides) }
	// Last pointer position in shell-root pixels, anchoring shell-level cursor overlays above the area tree.
	var shellPointerPosition by remember { mutableStateOf<Offset?>(null) }
	// The split arm distance is in dp; convert it once to the px the controller hit-tests in.
	controllers.dragController.splitThresholdPx = with(LocalDensity.current) { SPLIT_ARM_DISTANCE.toPx() }

	// Kept outside the locale key below so language switches neither re-register commands (shuffling palette order)
	// nor restart focus effects.
	RegisterShellCommands(commandRegistry, controllers, artwork, exportImage)
	EndRelationPickOnCommand(commandRegistry, controllers.relationPick)
	EndAwaitedMoveOnCommand(commandRegistry, LocalEditorSession.current)
	ReclaimShellFocus(controllers, languageTag)

	// The open document the key ladder hands its arms, read afresh for each key event.
	val editorSession = LocalEditorSession.current
	val selection = LocalSelection.current
	val pieMenuNumbering = rememberPieMenuNumbering()
	// A MIDI button press runs its bound command under the same modal precedence a key press does.
	val midiDispatch = rememberMidiDispatch(commandRegistry) { controllers.modalState(editorSession, selection, commandRegistry, keymap, pieMenuNumbering) }
	// Whether a tracked operation has run past the grace, read as a flip so a task's steps recompose nothing here.
	val busyPointer = collectBusyPointerAsState(LocalProgressTracker.current)
	// Derived so pointer crossings inside text controls only recompose the shell when the window-wide claim changes.
	val cursorClaim by remember(controllers, busyPointer) {
		derivedStateOf {
			shellCursorClaim(
				relationPickArmed = controllers.relationPick.request != null,
				textEntryActive = controllers.inlineEditController.cancel != null,
				pointerOnEditorControl = controllers.inlineEditController.pointerOnEditorControl,
				busy = busyPointer.value,
			)
		}
	}
	val claimedPointerIcon = remember(cursorClaim) { cursorClaim.pointerIcon() }
	// Busy yields to descendants, so regions replacing a descendant cursor read this to preserve the wait pointer.
	val restingPointerIcon = remember(cursorClaim) { cursorClaim.restingPointerIcon() }

	// The single focusable node the keyboard dispatches from, with the window's pointer
	// observers.  Outside the locale key for the same reason as the effects above - a language switch that
	// disposed the focused node would leave focus null, and every key dead, with nothing to take it back.
	Box(
		modifier =
			Modifier
				.fillMaxSize()
				// Before the focus target it observes: after focusable() it would report only a descendant's focus.
				.onFocusChanged { focusState -> controllers.rootHoldsFocus = focusState.hasFocus }
				.focusRequester(controllers.focusRequester)
				.focusable()
				// Attached permanently because a hover icon added mid-mode is not consulted until the pointer moves.
				.pointerHoverIcon(claimedPointerIcon, overrideDescendants = cursorClaim.overridesDescendants)
				// Tracks pointer position for cursor overlays and ends active MIDI knob turns on press.
				.pointerInput(midiDispatch) {
					observeWindowPointer(onPress = { midiDispatch?.endTurns() }) { position -> shellPointerPosition = position }
				}
				// The press that ends text entry (ShellTextEntry.kt).
				.releaseTextEntryOnPress(controllers.inlineEditController, controllers.overlays, controllers.focusRequester)
				// Root key handling is the modal ladder (ModalKeyLadder.kt): modal chrome and
				// in-flight gestures pre-empt the keymap in stacking order; whatever the ladder
				// does not consume falls through to the keymap + action registry.
				.onPreviewKeyEvent { event ->
					handleModalKeyLadder(
						stroke = event.toShellKeyStroke(),
						state = controllers.modalState(editorSession, selection, commandRegistry, keymap, pieMenuNumbering),
					)
				},
	) {
		ProvideAppLocale(languageTag) {
			// Resolved here, inside the locale key, so it follows a language switch; the workspace commands
			// registered outside the key read it when they run.
			val workspaceNames =
				WorkspaceNames(
					newBaseName = stringResource(Res.string.workspace_new_name),
					copySuffix = stringResource(Res.string.workspace_copy_suffix),
					builtinTitles = builtinWorkspaceTitles(),
				)
			SideEffect { controllers.workspaceNames = workspaceNames }
			UmamoTheme {
				CompositionLocalProvider(
					LocalCommands provides commandRegistry,
					LocalKeymap provides keymap,
					LocalSpaceRegistry provides spaceRegistry,
					LocalPropertyTabRegistry provides propertyTabRegistry,
					LocalSidebarRegistry provides sidebarRegistry,
					LocalViewportHost provides viewportHost,
					LocalRestingPointerIcon provides restingPointerIcon,
					*controllers.compositionLocals(),
				) {
					Surface(modifier = Modifier.fillMaxSize(), color = LocalUmamoColors.current.windowBackground) {
						Column(modifier = Modifier.fillMaxSize()) {
							ShellTabRow(appMenu = appMenu, workspaces = controllers.workspaces)
							ShellAreaHost(
								workspaces = controllers.workspaces,
								dragController = controllers.dragController,
								onSplitterDragChange = { dragActive -> currentOnLayoutDragChange(dragActive) },
								modifier = Modifier.weight(1f).fillMaxWidth(),
							)
							// The bottom status strip is the Column's last child: fixed-height chrome under the
							// weight(1f) area host, so the area tree fills the gap between the tabs and the strip.
							StatusBar(modifier = Modifier.fillMaxWidth())
						}
						// The cursor overlays, above the area tree and below the modals (ShellCursorOverlays.kt).
						ShellCursorOverlayStack(pointerPosition = { shellPointerPosition })
						// The modal overlays, above everything else (ShellModalOverlays.kt).
						ShellModalOverlays(overlays = controllers.overlays, commandRegistry = commandRegistry, hoveredSurfaces = controllers.hoveredSurfaces)
					}
				}
			}
		}
	}
}

/**
 * The top row containing the optional application menu bar and the workspace tabs.
 *
 * @param List                      appMenu    Menu command families; empty renders no menu bar.
 * @param WorkspaceLayoutController workspaces Layout driving the workspace tabs.
 */
@Composable
private fun ShellTabRow(appMenu: List<CommandFamily>, workspaces: WorkspaceLayoutController) {
	Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		if (appMenu.isNotEmpty()) {
			MenuBar(menus = appMenu.map { family -> TopLevelMenu(label = stringResource(family.heading), items = rememberFamilyMenu(family)) })
		}

		Box(
			modifier =
				Modifier
					.padding(horizontal = 4.dp)
					.height(14.dp).width(1.dp)
					.background(LocalUmamoColors.current.guideLine),
		)
		WorkspaceTabs(
			workspaces = workspaces.layout.workspaces,
			activeId = workspaces.layout.activeWorkspaceId,
			renamingId = workspaces.renamingWorkspaceId,
			onSelect = { workspaceId -> workspaces.setActiveWorkspace(workspaceId) },
			onReorder = { fromIndex, toIndex -> workspaces.reorder(fromIndex, toIndex) },
			onRename = { workspaceId, newName -> workspaces.rename(workspaceId, newName) },
			onRenameCancel = { workspaces.cancelRename() },
			modifier = Modifier.weight(1f),
		)
	}
}

/**
 * The active workspace's area tree, with the corner-drag join highlight painted over it.
 *
 * @param WorkspaceLayoutController workspaces           The layout whose active workspace this shows and edits.
 * @param AreaDragController        dragController       The corner-drag state, resolved against this host's bounds.
 * @param Function                  onSplitterDragChange Called with true when a divider drag begins and false when it ends.
 * @param Modifier                  modifier             The size the shell gives the host.
 */
@Composable
private fun ShellAreaHost(
	workspaces: WorkspaceLayoutController,
	dragController: AreaDragController,
	onSplitterDragChange: (Boolean) -> Unit,
	modifier: Modifier = Modifier,
) {
	Box(
		modifier =
			modifier
				// Both leaf rects and the drag overlay resolve against this shared Box.
				.onGloballyPositioned { coordinates -> dragController.contentCoords = coordinates },
	) {
		val active = workspaces.layout.activeWorkspace()
		// The corner-drag controller needs the live root to test sibling-ness on release.
		dragController.currentRoot = active?.root

		if (active != null) {
			AreaTree(
				node = active.root,
				onNodeChange = { newRoot -> workspaces.updateActiveRoot(newRoot) },
				onCommand = { command -> workspaces.applyAreaCommand(command) },
				modifier = Modifier.padding(4.dp),
				onSplitterDragChange = onSplitterDragChange,
			)
		}

		// Visual-only join highlight, painted last so it floats above the tree (and the offscreen viewport).
		AreaDragOverlay(controller = dragController, modifier = Modifier.fillMaxSize())
	}
}