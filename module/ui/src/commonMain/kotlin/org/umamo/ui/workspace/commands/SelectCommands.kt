package org.umamo.ui.workspace.commands

import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.SelectableKind
import org.umamo.edit.invertMeshSelection
import org.umamo.edit.invertObjectSelection
import org.umamo.edit.invertObjectSelectionOfKind
import org.umamo.edit.selectAllMeshElements
import org.umamo.edit.selectAllObjects
import org.umamo.edit.selectAllObjectsOfKind
import org.umamo.edit.selectsObjects
import org.umamo.edit.setMeshSelectMode
import org.umamo.edit.transform.toggleBoxSelect
import org.umamo.edit.transform.toggleCircleSelect
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandState
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.SpaceScope
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews

/** The by-kind pairs, in the order their families list them. */
private val selectableKindCommands: List<SelectableKindCommands> =
	listOf(
		SelectableKindCommands(
			SelectableKind.Part,
			selectAllId = "select.all.parts",
			invertId = "select.invert.parts",
			selectAllTitle = Res.string.cmd_select_all_parts,
			invertTitle = Res.string.cmd_select_invert_parts,
			kindLabel = Res.string.menu_select_kind_parts,
		),
		SelectableKindCommands(
			SelectableKind.Drawable,
			selectAllId = "select.all.drawables",
			invertId = "select.invert.drawables",
			selectAllTitle = Res.string.cmd_select_all_drawables,
			invertTitle = Res.string.cmd_select_invert_drawables,
			kindLabel = Res.string.menu_select_kind_drawables,
		),
		SelectableKindCommands(
			SelectableKind.WarpDeformer,
			selectAllId = "select.all.warps",
			invertId = "select.invert.warps",
			selectAllTitle = Res.string.cmd_select_all_warps,
			invertTitle = Res.string.cmd_select_invert_warps,
			kindLabel = Res.string.menu_select_kind_warps,
		),
		SelectableKindCommands(
			SelectableKind.RotationDeformer,
			selectAllId = "select.all.rotations",
			invertId = "select.invert.rotations",
			selectAllTitle = Res.string.cmd_select_all_rotations,
			invertTitle = Res.string.cmd_select_invert_rotations,
			kindLabel = Res.string.menu_select_kind_rotations,
		),
	)

/**
 * Metadata for one object kind's Select All / Invert Selection command pair.
 *
 * @property SelectableKind kind           Object kind filter.
 * @property String         selectAllId    Select All command id.
 * @property String         invertId       Invert Selection command id.
 * @property StringResource selectAllTitle Palette title for Select All.
 * @property StringResource invertTitle    Palette title for Invert Selection.
 * @property StringResource kindLabel      Label inside the family submenu.
 */
private class SelectableKindCommands(
	val kind: SelectableKind,
	val selectAllId: String,
	val invertId: String,
	val selectAllTitle: StringResource,
	val invertTitle: StringResource,
	val kindLabel: StringResource,
)

/**
 * Builds selection commands: element select modes, select all/invert and their by-kind pairs,
 * Box/Circle marquee tools, Select Linked, and active-object switching.
 *
 * @param EditorSession?      editorSession Open document's session, or null.
 * @param CommandRouting      routing       Resolves the hovered area at dispatch time.
 * @param KeyformSheetViews   keyformSheets Shell registry of open keyform sheets.
 * @param BrushSettingsStore  brushSettings Application brush settings for Circle select and brush sizes.
 * @param SessionAvailability availability  Shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun selectCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
	keyformSheets: KeyformSheetViews,
	brushSettings: BrushSettingsStore,
	availability: SessionAvailability,
): List<Command> {
	// Select All of Type and Invert Selection of Type filter the OBJECT selection, so each applies where the session
	// selects its kind whole: Object mode, and for bones Pose mode while bones are posed.  They route to no area, so
	// they belong everywhere, and carry no chord in any preset.  Each pair's two commands are members of the two
	// by-kind families, under the kind alone: the family's heading says the rest.
	val selectAllOfKind =
		selectableKindCommands.map { pair ->
			Command(
				pair.selectAllId,
				title = pair.selectAllTitle,
				availability = availability.selectsObjectsOf(pair.kind),
				group = CommandFamily.SelectAllOfKind,
				groupLabel = pair.kindLabel,
			) {
				editorSession?.selectAllObjectsOfKind(pair.kind)
			}
		}
	val invertOfKind =
		selectableKindCommands.map { pair ->
			Command(
				pair.invertId,
				title = pair.invertTitle,
				availability = availability.selectsObjectsOf(pair.kind),
				group = CommandFamily.InvertSelectionOfKind,
				groupLabel = pair.kindLabel,
			) {
				editorSession?.invertObjectSelectionOfKind(pair.kind)
			}
		}

	/**
	 * Resizes the active radius-based tool, preferring Circle select over an armed brush.
	 *
	 * @param Float steps Number of resize steps; negative shrinks the radius.
	 */
	fun stepToolSize(steps: Float) {
		if (editorSession?.activeSelectTool?.value is ActiveSelectTool.Circle) {
			brushSettings.stepCircleSelectSize(steps)
		} else {
			editorSession?.armedBrush?.value?.let { armed -> brushSettings.stepBrushSize(armed.brush, steps) }
		}
	}

	return commandTable(
		CommandTable.Select,
		// The element modes' select modes (Blender 1 / 2 / 3).  The session guards them to no-op in Object mode,
		// so the keymap can bind bare digits context-free; the availability tier additionally hides them
		// from the palette there (there is no element domain to switch), and over bones, which select by their
		// points alone.  Each is in effect while its domain is the mesh selection's, which is what the header's
		// select-mode buttons light.
		Command(
			"mesh.selectMode.vertex",
			title = Res.string.cmd_mesh_select_mode_vertex,
			availability = availability.editingMeshesOrLattices,
			hint = CommandHint(Res.string.status_select_mode),
			group = CommandFamily.SelectMode,
			icon = LocalUmamoIcons.meshSelectVertex,
			state = CommandState { editorSession?.meshSelection?.value?.selectMode == MeshSelectMode.Vertex },
		) {
			editorSession?.setMeshSelectMode(MeshSelectMode.Vertex)
		},
		Command(
			"mesh.selectMode.edge",
			title = Res.string.cmd_mesh_select_mode_edge,
			availability = availability.editingMeshesOrLattices,
			hint = CommandHint(Res.string.status_select_mode),
			group = CommandFamily.SelectMode,
			icon = LocalUmamoIcons.meshSelectEdge,
			state = CommandState { editorSession?.meshSelection?.value?.selectMode == MeshSelectMode.Edge },
		) {
			editorSession?.setMeshSelectMode(MeshSelectMode.Edge)
		},
		Command(
			"mesh.selectMode.face",
			title = Res.string.cmd_mesh_select_mode_face,
			availability = availability.editingMeshesOrLattices,
			hint = CommandHint(Res.string.status_select_mode),
			group = CommandFamily.SelectMode,
			icon = LocalUmamoIcons.meshSelectFace,
			state = CommandState { editorSession?.meshSelection?.value?.selectMode == MeshSelectMode.Face },
		) {
			editorSession?.setMeshSelectMode(MeshSelectMode.Face)
		},
		// Select All / Invert dispatch by what the session selects so one binding (A / Ctrl+I) serves both: whole
		// selectable entities in Object mode and bones in Pose mode while bones are posed, elements otherwise.  Each
		// session method no-ops where the other applies.  The two are the Select menu's first block, ahead of the
		// by-kind submenus.
		Command(
			"select.all",
			title = Res.string.cmd_select_all,
			availability = availability.hasDocument,
			group = CommandSection.SelectEverything,
		) {
			if (editorSession?.selectsObjects == true) {
				editorSession.selectAllObjects()
			} else {
				editorSession?.selectAllMeshElements()
			}
		},
		Command(
			"select.invert",
			title = Res.string.cmd_select_invert,
			availability = availability.hasDocument,
			group = CommandSection.SelectEverything,
		) {
			if (editorSession?.selectsObjects == true) {
				editorSession.invertObjectSelection()
			} else {
				editorSession?.invertMeshSelection()
			}
		},
		*selectAllOfKind.toTypedArray(),
		*invertOfKind.toTypedArray(),
		// Box (Blender B) and Circle (Blender C) select tools latch on the session; the arming surface's
		// overlay drives the gesture (every mode in the viewport; Edit mode in the UV editor, whose
		// overlay only composes there).
		// ONE Box Select that acts on whatever is under the pointer, rather than a second command fighting
		// for the same chord: a hovered keyform sheet arms its own marquee, a hovered viewport (or UV
		// editor in Edit mode) arms the session's tool, and anything else arms nothing.  Resolved at
		// dispatch time like every other hovered-surface command.
		// With Circle below, the toolbar's select tools: each wears its tool glyph, stays highlighted while armed
		// in the toolbar's own area, and disarms when run again there.
		Command(
			"mesh.boxSelect",
			title = Res.string.cmd_mesh_box_select,
			availability = availability.hasDocument,
			availableFor = availability.selectToolsWorkThere,
			spaces = SpaceScope.WorkSurfacesAndSheet,
			group = CommandSection.ToolSelect,
			icon = LocalUmamoIcons.toolBoxSelect,
			stateFor = { argument -> editorSession?.activeSelectTool?.value.let { tool -> tool is ActiveSelectTool.BoxArmed && isActiveFor(argument, tool.areaId) } },
		) { argument ->
			val target = routing.aimedAt(argument)
			// Only target a sheet when the pointer is over one; fallback lookup would hijack Box Select in viewports.
			val hoveredSheetArea = target.areaOf(SpaceKind.KeyformSheet)

			if (hoveredSheetArea != null) {
				val sheet = keyformSheets.resolve(hoveredSheetArea)

				if (sheet?.boxSelectArmed() == true) {
					sheet.disarmBoxSelect()
				} else {
					sheet?.armBoxSelect()
				}
			} else {
				target.selectToolArea(editorSession)?.let { areaId -> editorSession?.toggleBoxSelect(areaId) }
			}
		},
		// Keyform sheets have no circle brush, so selectToolArea handles only viewports and Edit-mode UV editors.
		Command(
			"mesh.circleSelect",
			title = Res.string.cmd_mesh_circle_select,
			availability = availability.hasDocument,
			availableFor = availability.selectToolsWorkThere,
			spaces = SpaceScope.WorkSurfaces,
			group = CommandSection.ToolSelect,
			icon = LocalUmamoIcons.toolCircleSelect,
			stateFor = { argument -> editorSession?.activeSelectTool?.value.let { tool -> tool is ActiveSelectTool.Circle && isActiveFor(argument, tool.areaId) } },
		) { argument ->
			routing.aimedAt(argument).selectToolArea(editorSession)?.let { areaId -> editorSession?.toggleCircleSelect(areaId) }
		},
		// Shared between Circle select and brushes so a single chord resizes whichever is active; hidden otherwise.
		Command(
			"mesh.circleSelect.grow",
			title = Res.string.cmd_mesh_circle_grow,
			availability = availability.roundToolUp,
		) {
			stepToolSize(1f)
		},
		Command(
			"mesh.circleSelect.shrink",
			title = Res.string.cmd_mesh_circle_shrink,
			availability = availability.roundToolUp,
		) {
			stepToolSize(-1f)
		},
		// Resolve the target area at dispatch so each overlay collector filters strictly to its own area id.
		Command(
			"mesh.selectLinkedAtCursor",
			title = Res.string.cmd_mesh_select_linked_cursor,
			availability = availability.editingElements,
			spaces = SpaceScope.WorkSurfaces,
		) {
			editorSession?.requestSelectLinked(fromSelection = false, areaId = routing.hoveredAreaIdAnyKind())
		},
		Command(
			"mesh.selectLinked",
			title = Res.string.cmd_mesh_select_linked,
			availability = availability.editingElements,
			spaces = SpaceScope.WorkSurfaces,
		) {
			editorSession?.requestSelectLinked(fromSelection = true, areaId = routing.hoveredAreaIdAnyKind())
		},
		Command(
			"edit.switchObjectUnderCursor",
			title = Res.string.cmd_switch_object_under_cursor,
			availability = availability.inElementMode,
			spaces = SpaceScope.Viewport2D,
		) {
			editorSession?.requestSwitchObjectUnderCursor(routing.viewportArea())
		},
	)
}