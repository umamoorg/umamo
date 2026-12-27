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
 * The topology operators (Blender's Shift+D / E / M / V / J).  Duplicate dispatches by mode like G / S / R
 * and auto-grabs the copies; extrude pulls a new bone out of a selected bone point; merge opens its target pie;
 * rip needs the pointer side, so it flows to the Edit overlay; connect cuts between the two selected vertices in
 * place.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting      routing       Resolves which area the pointer means at dispatch time.
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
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
			if (editorSession != null) {
				// The duplicate itself needs no area - it is a model edit - so it runs wherever the pointer
				// is.  Only the auto-grab needs a viewport, and it simply does not happen when the pointer
				// is on a UV editor or a panel: starting a grab in an area the user is not pointing at is
				// worse than leaving the copies where they landed for an explicit one.  Both modes read the
				// same rule from viewportArea(), which is null off a viewport.
				if (editorSession.mode.value == EditorMode.Edit) {
					// Only copies are grabbed: a duplicate that made none (half a bone's points) would otherwise drag the
					// points it was asked to copy.
					if (editorSession.duplicateSelectedElements()) {
						// Proportional weights would drag the ORIGINAL vertices along with the fresh copies, so
						// the auto-grab latch opts out of them (Blender parity).
						routing.viewportArea()?.let { areaId ->
							editorSession.beginMeshOperator(MeshOperatorKind.Grab, areaId, suppressProportional = true)
						}
					}
				} else if (editorSession.duplicateSelectedObjects().isNotEmpty() && transformableTargets(editorSession.selection.value, editorSession.model.value) != null) {
					// A copied part may hold nothing that moves.  A Grab would then answer a duplicate that worked with a
					// notice that nothing can be transformed.
					routing.viewportArea()?.let { areaId -> editorSession.beginObjectOperator(MeshOperatorKind.Grab, areaId) }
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
			// The extrude is finished by the Grab it latches, which only a viewport's overlay can drive: with none
			// under the pointer nothing is extruded, since a bone left with no length would be a dot.
			routing.viewportArea()?.let { areaId -> editorSession?.extrudeBones(areaId) }
		},
		Command(
			"mesh.merge",
			title = Res.string.cmd_mesh_merge,
			availability = availability.editAllows(TopologyEdit.Merge),
		) {
			editorSession?.openPieMenu(PieMenuKind.MergeTarget)
		},
		// The merge is a model edit that needs no area to run; the area it takes is where its operation
		// settings strip shows (the hovered work surface, else the last one touched), since the merge pie
		// or the palette may have been opened over a panel.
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
		) { editorSession?.requestRip(routing.viewportArea()) },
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