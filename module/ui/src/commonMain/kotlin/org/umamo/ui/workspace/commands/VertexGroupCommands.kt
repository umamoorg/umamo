package org.umamo.ui.workspace.commands

import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.EditorSession
import org.umamo.edit.PieMenuKind
import org.umamo.edit.WeightTool
import org.umamo.edit.weight.activeWeightVertex
import org.umamo.edit.weight.canAssignToVertexGroup
import org.umamo.edit.weight.canCopyActiveVertexWeights
import org.umamo.edit.weight.canRemoveFromVertexGroup
import org.umamo.edit.weight.deselectActiveVertexGroup
import org.umamo.edit.weight.hasVertexGroups
import org.umamo.edit.weight.hasWeightTargets
import org.umamo.edit.weight.invertVertexGroupLocks
import org.umamo.edit.weight.limitTotalWeights
import org.umamo.edit.weight.lockAllVertexGroups
import org.umamo.edit.weight.normalizeAllWeights
import org.umamo.edit.weight.normalizeVertexWeights
import org.umamo.edit.weight.removeSelectedFromVertexGroup
import org.umamo.edit.weight.removeVerticesFromAllGroups
import org.umamo.edit.weight.selectActiveVertexGroup
import org.umamo.edit.weight.unlockAllVertexGroups
import org.umamo.edit.weight.vertexGroupDrawableId
import org.umamo.edit.weight.vertexGroupTarget
import org.umamo.edit.weight.weightTargets
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.transform.assignSelectedToVertexGroup
import org.umamo.ui.transform.copyActiveVertexWeightsToSelected
import org.umamo.ui.transform.runWeightToolOnSelection

/**
 * The vertex group commands.  The Vertex Groups family is what a mesh's active group does with the selected vertices
 * in Edit mode: Assign and Remove set and take away their weight in it, Select and Deselect pick its vertices, and
 * Remove from All takes the selected vertices out of every group.  The Weights family is the tools that rewrite
 * weights already given, some over all of a vertex's weights and some over a group's, and the locks that hold a group's
 * weights against them.  The Vertex Weights family is the active vertex's alone: its weights normalized, or copied to
 * the other selected vertices.
 *
 * @param EditorSession? editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting routing       The hovered-area resolver, read at dispatch for the area a strip shows in.
 * @return List<Command> The commands to register.
 */
internal fun vertexGroupCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
): List<Command> {
	val inMeshEditSession = CommandAvailability { editorSession?.vertexGroupTarget() != null }
	val hasWeightTargets = CommandAvailability { editorSession?.hasWeightTargets() == true }
	val hasGroupsToLock = CommandAvailability { editorSession?.let { session -> session.vertexGroupDrawableId()?.let(session::hasVertexGroups) } == true }

	/**
	 * The command of a tool that reworks a group's weights.  It first runs on the active group at the tool's own defaults,
	 * and after that as the rigger last set it on the operation strip.
	 *
	 * @param String         id    The command's id.
	 * @param StringResource title The command's title.
	 * @param StringResource row   Its label among the family's rows.
	 * @param WeightTool     tool  The tool.
	 * @return Command The command.
	 */
	fun weightTool(id: String, title: StringResource, row: StringResource, tool: WeightTool): Command =
		Command(
			id,
			title = title,
			availability = hasWeightTargets,
			group = CommandSection.WeightTools,
			groupLabel = row,
		) {
			editorSession?.runWeightToolOnSelection(tool, routing.operationStripArea())
		}

	return commandTable(
		CommandTable.VertexGroups,
		Command(
			"vertexGroup.pie",
			title = Res.string.cmd_vertex_group_pie,
			availability = inMeshEditSession,
		) {
			editorSession?.openPieMenu(PieMenuKind.VertexGroups)
		},
		// Each of these is a model or a selection edit that needs no area to run; the area Assign takes is where its
		// operation settings strip shows, since the pie or the palette may have been opened over a panel.
		Command(
			"vertexGroup.assign",
			title = Res.string.cmd_vertex_group_assign,
			availability = CommandAvailability { editorSession?.canAssignToVertexGroup() == true },
			group = CommandFamily.VertexGroups,
			groupLabel = Res.string.cmd_vertex_group_assign_row,
		) {
			editorSession?.assignSelectedToVertexGroup(routing.operationStripArea())
			editorSession?.closePieMenu()
		},
		Command(
			"vertexGroup.removeFrom",
			title = Res.string.cmd_vertex_group_remove_from,
			availability = CommandAvailability { editorSession?.canRemoveFromVertexGroup() == true },
			group = CommandFamily.VertexGroups,
			groupLabel = Res.string.cmd_vertex_group_remove_from_row,
		) {
			editorSession?.removeSelectedFromVertexGroup()
			editorSession?.closePieMenu()
		},
		Command(
			"vertexGroup.select",
			title = Res.string.cmd_vertex_group_select,
			availability = inMeshEditSession,
			group = CommandFamily.VertexGroups,
			groupLabel = Res.string.cmd_vertex_group_select_row,
		) {
			editorSession?.selectActiveVertexGroup()
			editorSession?.closePieMenu()
		},
		Command(
			"vertexGroup.deselect",
			title = Res.string.cmd_vertex_group_deselect,
			availability = inMeshEditSession,
			group = CommandFamily.VertexGroups,
			groupLabel = Res.string.cmd_vertex_group_deselect_row,
		) {
			editorSession?.deselectActiveVertexGroup()
			editorSession?.closePieMenu()
		},
		Command(
			"vertexGroup.removeFromAll",
			title = Res.string.cmd_vertex_group_remove_from_all,
			availability = hasWeightTargets,
			group = CommandFamily.VertexGroups,
			groupLabel = Res.string.cmd_vertex_group_remove_from_all_row,
		) {
			editorSession?.let { session -> session.removeVerticesFromAllGroups(session.weightTargets()) }
			editorSession?.closePieMenu()
		},
		Command(
			"weights.normalizeAll",
			title = Res.string.cmd_weights_normalize_all,
			availability = hasWeightTargets,
			group = CommandSection.WeightTools,
			groupLabel = Res.string.cmd_weights_normalize_all_row,
		) {
			editorSession?.let { session -> session.normalizeAllWeights(session.weightTargets(), areaId = routing.operationStripArea()) }
		},
		weightTool("weights.normalize", Res.string.cmd_weights_normalize, Res.string.cmd_weights_normalize_row, WeightTool.Normalize),
		weightTool("weights.invert", Res.string.cmd_weights_invert, Res.string.cmd_weights_invert_row, WeightTool.Invert()),
		weightTool("weights.clean", Res.string.cmd_weights_clean, Res.string.cmd_weights_clean_row, WeightTool.Clean()),
		weightTool("weights.quantize", Res.string.cmd_weights_quantize, Res.string.cmd_weights_quantize_row, WeightTool.Quantize()),
		weightTool("weights.levels", Res.string.cmd_weights_levels, Res.string.cmd_weights_levels_row, WeightTool.Levels()),
		weightTool("weights.smooth", Res.string.cmd_weights_smooth, Res.string.cmd_weights_smooth_row, WeightTool.Smooth()),
		Command(
			"weights.limitTotal",
			title = Res.string.cmd_weights_limit_total,
			availability = hasWeightTargets,
			group = CommandSection.WeightTools,
			groupLabel = Res.string.cmd_weights_limit_total_row,
		) {
			editorSession?.let { session -> session.limitTotalWeights(session.weightTargets(), areaId = routing.operationStripArea()) }
		},
		Command(
			"vertexGroup.lockAll",
			title = Res.string.cmd_vertex_group_lock_all,
			availability = hasGroupsToLock,
			group = CommandSection.WeightLocks,
			groupLabel = Res.string.cmd_vertex_group_lock_all_row,
		) {
			editorSession?.let { session -> session.vertexGroupDrawableId()?.let(session::lockAllVertexGroups) }
		},
		Command(
			"vertexGroup.unlockAll",
			title = Res.string.cmd_vertex_group_unlock_all,
			availability = hasGroupsToLock,
			group = CommandSection.WeightLocks,
			groupLabel = Res.string.cmd_vertex_group_unlock_all_row,
		) {
			editorSession?.let { session -> session.vertexGroupDrawableId()?.let(session::unlockAllVertexGroups) }
		},
		Command(
			"vertexGroup.invertLocks",
			title = Res.string.cmd_vertex_group_invert_locks,
			availability = hasGroupsToLock,
			group = CommandSection.WeightLocks,
			groupLabel = Res.string.cmd_vertex_group_invert_locks_row,
		) {
			editorSession?.let { session -> session.vertexGroupDrawableId()?.let(session::invertVertexGroupLocks) }
		},
		Command(
			"weights.normalizeVertex",
			title = Res.string.cmd_weights_normalize_vertex,
			availability = CommandAvailability { editorSession?.activeWeightVertex() != null },
			group = CommandFamily.VertexWeights,
			groupLabel = Res.string.cmd_weights_normalize_vertex_row,
		) {
			editorSession?.let { session -> session.activeWeightVertex()?.let(session::normalizeVertexWeights) }
		},
		Command(
			"weights.copyVertex",
			title = Res.string.cmd_weights_copy_vertex,
			availability = CommandAvailability { editorSession?.canCopyActiveVertexWeights() == true },
			group = CommandFamily.VertexWeights,
			groupLabel = Res.string.cmd_weights_copy_vertex_row,
		) {
			editorSession?.copyActiveVertexWeightsToSelected()
		},
	)
}