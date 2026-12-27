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
import org.umamo.edit.weight.lockAllVertexGroups
import org.umamo.edit.weight.normalizeAllWeights
import org.umamo.edit.weight.normalizeVertexWeights
import org.umamo.edit.weight.removeAllVertexGroups
import org.umamo.edit.weight.removeSelectedFromVertexGroup
import org.umamo.edit.weight.removeVerticesFromAllGroups
import org.umamo.edit.weight.selectActiveVertexGroup
import org.umamo.edit.weight.selectedSkinnedDrawables
import org.umamo.edit.weight.unlockAllVertexGroups
import org.umamo.edit.weight.vertexGroupDrawableId
import org.umamo.edit.weight.vertexGroupTarget
import org.umamo.edit.weight.weightTargets
import org.umamo.runtime.model.Drawable
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.transform.ExportWeightLossMemo
import org.umamo.ui.transform.activeMeshWeightLoss
import org.umamo.ui.transform.assignSelectedToVertexGroup
import org.umamo.ui.transform.automaticWeightsOnSelection
import org.umamo.ui.transform.copyActiveVertexWeightsToSelected
import org.umamo.ui.transform.limitTotalOnSelection
import org.umamo.ui.transform.runWeightToolOnSelection
import org.umamo.ui.transform.selectVerticesOverWeightLimit

/**
 * Builds the vertex group, weight tool, lock, and active-vertex weight commands.
 *
 * @param EditorSession? editorSession The open document's session, or null if none (commands no-op).
 * @param CommandRouting routing       The hovered-area resolver used for operation strip placement.
 * @return List<Command> The commands to register.
 */
internal fun vertexGroupCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
): List<Command> {
	val inMeshEditSession = CommandAvailability { editorSession?.vertexGroupTarget() != null }
	val hasWeightTargets = CommandAvailability { editorSession?.hasWeightTargets() == true }
	val weightLossMemo = ExportWeightLossMemo()
	val hasGroupsToLock = CommandAvailability { editorSession?.let { session -> session.vertexGroupDrawableId()?.let(session::hasVertexGroups) } == true }

	/**
	 * Creates a command that runs [tool] on the selected vertices, reusing the last strip settings after the first run.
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
			"weights.automatic",
			title = Res.string.cmd_weights_automatic,
			availability = hasWeightTargets,
			group = CommandSection.WeightTools,
			groupLabel = Res.string.cmd_weights_automatic_row,
		) {
			editorSession?.automaticWeightsOnSelection(routing.operationStripArea())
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
			editorSession?.limitTotalOnSelection(routing.operationStripArea())
		},
		Command(
			"weights.selectOverLimit",
			title = Res.string.cmd_weights_select_over_limit,
			availability = CommandAvailability { editorSession?.activeMeshWeightLoss(weightLossMemo) != null },
			group = CommandSection.WeightTools,
			groupLabel = Res.string.cmd_weights_select_over_limit_row,
		) {
			editorSession?.selectVerticesOverWeightLimit(weightLossMemo)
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
			"vertexGroup.removeAll",
			title = Res.string.cmd_vertex_group_remove_all,
			availability = hasWeightTargets,
			group = CommandSection.WeightGroups,
			groupLabel = Res.string.cmd_vertex_group_remove_all_row,
		) {
			editorSession?.let { session -> session.removeAllVertexGroups(session.selectedSkinnedDrawables().map(Drawable::id)) }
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