package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.PieMenuKind
import org.umamo.edit.TopologyEdit
import org.umamo.edit.editsElements
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.connectSelectedVertices
import org.umamo.edit.mesh.duplicateSelectedElements
import org.umamo.edit.mesh.extrudeBones
import org.umamo.edit.mesh.mergeSelectedVertices
import org.umamo.edit.structure.duplicateSelectedObjects
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.edit.transform.brushArmedIn
import org.umamo.edit.transformableTargets
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.transform.activeMeshGroupRests
import org.umamo.ui.workspace.SpaceScope

/**
 * Builds topology commands: Duplicate, Extrude, Merge, Rip, Connect, and Vertex Slide.
 *
 * @param EditorSession?      editorSession Open document's session, or null.
 * @param CommandRouting      routing       Resolves the hovered area at dispatch time.
 * @param SessionAvailability availability  Shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun topologyCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
	availability: SessionAvailability,
): List<Command> =
	commandTable(
		CommandTable.Topology,
		Command(
			"mesh.duplicate",
			title = Res.string.cmd_mesh_duplicate,
			// Whole objects are copied outside Edit mode; inside it, what the session edits decides.
			availability = CommandAvailability { editorSession?.let { live -> live.mode.value != EditorMode.Edit || live.meshSelection.value.allows(TopologyEdit.Duplicate) } == true },
		) {
			val areaId = routing.viewportArea()

			// Skip duplicating while a brush is armed in the viewport, since the brush suppresses auto-grab and leaves copies on their originals.
			if (editorSession != null && (areaId == null || !editorSession.brushArmedIn(areaId))) {
				// Duplicating is a model edit and runs anywhere; auto-grab attaches only when the pointer is over a viewport.
				if (editorSession.mode.value == EditorMode.Edit) {
					// Only auto-grab when duplicates were created.  The grab places the copies, so the originals stay put
					// under proportional editing and Reset to Default keeps the copies where they land.
					if (editorSession.duplicateSelectedElements()) {
						areaId?.let { hoveredArea ->
							editorSession.beginMeshOperator(MeshOperatorKind.Grab, hoveredArea, placesNewVertices = true)
						}
					}
				} else if (editorSession.duplicateSelectedObjects().isNotEmpty() && transformableTargets(editorSession.selection.value, editorSession.model.value) != null) {
					// Skip auto-grab when the duplicated targets contain nothing movable.
					areaId?.let { hoveredArea -> editorSession.beginObjectOperator(MeshOperatorKind.Grab, hoveredArea) }
				}
			}
		},
		Command(
			"mesh.extrude",
			title = Res.string.cmd_mesh_extrude,
			availability = availability.editAllows(TopologyEdit.Extrude),
			spaces = SpaceScope.Viewport2D,
			hint = CommandHint(Res.string.status_bind_extrude),
		) {
			// Extrude relies on the latched Grab operator, which requires a 2D viewport.
			routing.viewportArea()?.let { areaId -> editorSession?.extrudeBones(areaId) }
		},
		Command(
			"mesh.merge",
			title = Res.string.cmd_mesh_merge,
			availability = availability.editAllows(TopologyEdit.Merge),
		) {
			editorSession?.openPieMenu(PieMenuKind.MergeTarget)
		},
		// Merge runs without an area; operationStripArea picks where its settings strip appears.
		Command(
			"mesh.merge.atCenter",
			title = Res.string.cmd_mesh_merge_at_center,
			availability = availability.editAllows(TopologyEdit.Merge),
			group = CommandFamily.MergeTarget,
		) {
			editorSession?.mergeSelectedVertices(MergeTarget.AtCenter, routing.operationStripArea(), editorSession.activeMeshGroupRests())
			editorSession?.closePieMenu()
		},
		Command(
			"mesh.merge.atFirst",
			title = Res.string.cmd_mesh_merge_at_first,
			availability = availability.editAllows(TopologyEdit.Merge),
			group = CommandFamily.MergeTarget,
		) {
			editorSession?.mergeSelectedVertices(MergeTarget.AtFirst, routing.operationStripArea(), editorSession.activeMeshGroupRests())
			editorSession?.closePieMenu()
		},
		Command(
			"mesh.merge.atLast",
			title = Res.string.cmd_mesh_merge_at_last,
			availability = availability.editAllows(TopologyEdit.Merge),
			group = CommandFamily.MergeTarget,
		) {
			editorSession?.mergeSelectedVertices(MergeTarget.AtLast, routing.operationStripArea(), editorSession.activeMeshGroupRests())
			editorSession?.closePieMenu()
		},
		Command(
			"mesh.rip",
			title = Res.string.cmd_mesh_rip,
			availability =
				CommandAvailability {
					editorSession?.mode?.value == EditorMode.Edit &&
						editorSession.meshSelection.value.let { selection -> selection.allows(TopologyEdit.Rip) && selection.selectMode != MeshSelectMode.Face }
				},
			spaces = SpaceScope.Viewport2D,
		) {
			// Omit the viewport while a brush is armed there, since suppressing auto-grab would leave ripped copies on their originals.
			editorSession?.requestRip(routing.viewportArea()?.takeUnless { areaId -> editorSession.brushArmedIn(areaId) })
		},
		Command(
			"mesh.connect",
			title = Res.string.cmd_mesh_connect,
			availability = availability.editAllows(TopologyEdit.Connect),
		) {
			editorSession?.connectSelectedVertices(editorSession.activeMeshGroupRests())
		},
		Command(
			"mesh.vertexSlide",
			title = Res.string.cmd_mesh_vertex_slide,
			availability =
				CommandAvailability {
					editorSession?.mode?.value?.editsElements == true &&
						editorSession.meshSelection.value.let { selection -> selection.allows(TopologyEdit.VertexSlide) && selection.activeElement?.element is MeshElement.Vertex }
				},
			spaces = SpaceScope.Viewport2D,
		) {
			routing.viewportArea()?.let { areaId -> editorSession?.beginMeshOperator(MeshOperatorKind.VertexSlide, areaId) }
		},
	)