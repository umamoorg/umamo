package org.umamo.ui.workspace.spaces.parameters

import org.umamo.edit.ParameterSelection
import org.umamo.edit.Selection
import org.umamo.edit.parameter.resolvedLinks
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PuppetModel

/**
 * One row of the Parameters panel: a group header, a single 1D slider, or a 2D pad for a linked pair.
 * [depth] is the group nesting level used for indentation.
 */
internal sealed interface ParameterRow {
	val depth: Int

	/** A collapsible group header (Cubism's CParameterGroup). */
	data class GroupHeader(
		val groupId: ParameterGroupId,
		val name: String,
		override val depth: Int,
		val expanded: Boolean,
	) : ParameterRow

	/**
	 * A standalone parameter slider.  [linkCandidateId] is the next unlinked parameter in the same run
	 * (CMO3 document order, never across a group boundary), or null if none is eligible.
	 */
	data class Single(val parameter: Parameter, override val depth: Int, val linkCandidateId: ParameterId? = null) : ParameterRow

	/** A linked pair rendered as one 2D pad ([horizontal] = X axis, [vertical] = Y axis). */
	data class Pair2D(val horizontal: Parameter, val vertical: Parameter, override val depth: Int) : ParameterRow
}

/**
 * Returns a stable, unique LazyColumn key for [row].
 *
 * @param ParameterRow row The row to key.
 * @return String A stable, unique key.
 */
internal fun rowKey(row: ParameterRow): String =
	when (row) {
		is ParameterRow.GroupHeader -> "group:${row.groupId.raw}"
		is ParameterRow.Single -> "param:${row.parameter.id.raw}"
		is ParameterRow.Pair2D -> "pair:${row.horizontal.id.raw}"
	}

/**
 * Precomputed link lookups for the row builder.  [linkMemberIds] includes members of dangling links
 * so no parameter can be linked twice.
 */
internal data class LinkInfo(
	val verticalByHorizontal: Map<ParameterId, ParameterId>,
	val verticalMembers: Set<ParameterId>,
	val linkMemberIds: Set<ParameterId>,
)

/**
 * Indexes the puppet's linked pairs for the row builder.
 *
 * @param PuppetModel puppet The loaded rig.
 * @return LinkInfo The link lookups.
 */
internal fun buildLinkInfo(puppet: PuppetModel): LinkInfo {
	val verticalByHorizontal = HashMap<ParameterId, ParameterId>()
	val verticalMembers = HashSet<ParameterId>()
	val linkMemberIds = HashSet<ParameterId>()

	for (link in puppet.parameterLinks) {
		linkMemberIds.add(link.horizontal)
		linkMemberIds.add(link.vertical)
	}

	// ParameterCommands reads the same resolvedLinks, so the row menus agree with the rows.
	for ((horizontal, vertical) in puppet.resolvedLinks()) {
		verticalByHorizontal[horizontal] = vertical
		verticalMembers.add(vertical)
	}

	return LinkInfo(verticalByHorizontal, verticalMembers, linkMemberIds)
}

/**
 * Returns parameter ids whose display name or raw id matches [query] case-insensitively.
 *
 * Matching raw ids preserves lookup for Cubism identifiers (such as `ParamAngleX`) after a rename.
 *
 * @param PuppetModel puppet The loaded rig.
 * @param String      query  The non-blank search text.
 * @return Set<ParameterId> The matching parameter ids.
 */
internal fun parameterIdsMatching(puppet: PuppetModel, query: String): Set<ParameterId> =
	puppet.parameters
		.filter { parameter ->
			parameter.name.contains(query, ignoreCase = true) || parameter.id.raw.contains(query, ignoreCase = true)
		}
		.mapTo(HashSet()) { parameter -> parameter.id }

/**
 * Combines the selection and search filters for [buildParameterRows], always keeping
 * [namingParameterId] visible so a newly created parameter can be renamed immediately.
 *
 * @param PuppetModel  puppet            The loaded rig.
 * @param Selection    selection         The current object selection.
 * @param Boolean      showOnlySelected  Whether the selection filter is on.
 * @param String       searchQuery       The trimmed search text (empty disables search).
 * @param ParameterId? namingParameterId The parameter currently being renamed, or null.
 * @return Set<ParameterId>? The parameters to show, or null when no filter applies.
 */
internal fun visibleParameterIds(
	puppet: PuppetModel,
	selection: Selection,
	showOnlySelected: Boolean,
	searchQuery: String,
	namingParameterId: ParameterId? = null,
): Set<ParameterId>? {
	val selectedFilter =
		if (showOnlySelected && !selection.isEmpty) {
			effectiveParameterIds(puppet, selection)
		} else {
			null
		}
	val queryFilter = if (searchQuery.isEmpty()) null else parameterIdsMatching(puppet, searchQuery)
	val filtered =
		when {
			selectedFilter == null -> queryFilter
			queryFilter == null -> selectedFilter
			else -> selectedFilter intersect queryFilter
		}

	return if (filtered == null || namingParameterId == null) {
		filtered
	} else {
		filtered + namingParameterId
	}
}

/**
 * Where the row being renamed sits in [rows], or -1 while no row shows it.  A pad answers for either of
 * its axes.  At most one of the two ids is set at a time.
 *
 * @param List              rows                The current render rows.
 * @param ParameterGroupId? renamingGroupId     The group being renamed, or null.
 * @param ParameterId?      renamingParameterId The parameter being renamed, or null.
 * @return Int The row's index, or -1.
 */
internal fun indexOfRenamedRow(rows: List<ParameterRow>, renamingGroupId: ParameterGroupId?, renamingParameterId: ParameterId?): Int =
	rows.indexOfFirst { row -> isBeingNamed(row, renamingGroupId, renamingParameterId) }

/**
 * Whether [row] holds the name that is open for editing.  A pad answers for either of its axes.
 *
 * @param ParameterRow      row                 The row to test.
 * @param ParameterGroupId? renamingGroupId     The group being renamed, or null.
 * @param ParameterId?      renamingParameterId The parameter being renamed, or null.
 * @return Boolean True when the row shows the rename field.
 */
internal fun isBeingNamed(row: ParameterRow, renamingGroupId: ParameterGroupId?, renamingParameterId: ParameterId?): Boolean =
	when (row) {
		is ParameterRow.GroupHeader -> {
			renamingGroupId != null && row.groupId == renamingGroupId
		}

		is ParameterRow.Single -> {
			renamingParameterId != null && row.parameter.id == renamingParameterId
		}

		is ParameterRow.Pair2D -> {
			renamingParameterId != null && (row.horizontal.id == renamingParameterId || row.vertical.id == renamingParameterId)
		}
	}

/**
 * Flattens the parameter group tree into ordered render rows, falling back to a flat run when the
 * model has no groups.
 *
 * @param PuppetModel       puppet          The loaded rig.
 * @param LinkInfo          linkInfo        The link lookups from [buildLinkInfo].
 * @param Map               parameterById   Map of id to [Parameter].
 * @param Map               expanded        Live group expand state; absent keys use `initiallyOpen`.
 * @param Set?              visibleParamIds Optional filter set; empty groups are dropped, null shows all.
 * @param Boolean           forceExpanded   When true, renders every group open without changing [expanded].
 * @param ParameterGroupId? namingGroupId   Group kept visible while being renamed even if filtered empty.
 * @return List<ParameterRow> The rows in panel order.
 */
internal fun buildParameterRows(
	puppet: PuppetModel,
	linkInfo: LinkInfo,
	parameterById: Map<ParameterId, Parameter>,
	expanded: Map<ParameterGroupId, Boolean>,
	visibleParamIds: Set<ParameterId>? = null,
	forceExpanded: Boolean = false,
	namingGroupId: ParameterGroupId? = null,
): List<ParameterRow> {
	val rows = ArrayList<ParameterRow>()

	if (puppet.parameterTree.isEmpty()) {
		rows += pairRun(puppet.parameters, depth = 0, linkInfo = linkInfo, parameterById = parameterById, visibleParamIds = visibleParamIds)

		return rows
	}

	walkParameterNodes(
		puppet.parameterTree,
		depth = 0,
		linkInfo = linkInfo,
		parameterById = parameterById,
		expanded = expanded,
		visibleParamIds = visibleParamIds,
		forceExpanded = forceExpanded,
		namingGroupId = namingGroupId,
		out = rows,
	)

	return rows
}

/**
 * Recursively appends rows for [nodes] at [depth]: parameter leaves accumulate into a run (flushed
 * through [pairRun] at each group boundary and at the end), and a group emits its header then, if
 * expanded, recurses.
 *
 * @param List              nodes           The sibling nodes to walk.
 * @param Int               depth           The current group nesting level.
 * @param LinkInfo          linkInfo        The link lookups.
 * @param Map               parameterById   id -> Parameter.
 * @param Map               expanded        Live group expand state.
 * @param Set?              visibleParamIds The filter set, or null for no filter (see [buildParameterRows]).
 * @param Boolean           forceExpanded   Whether every group renders open (see [buildParameterRows]).
 * @param ParameterGroupId? namingGroupId   The group kept for its name (see [buildParameterRows]).
 * @param MutableList       out             The accumulating row list.
 */
private fun walkParameterNodes(
	nodes: List<ParameterNode>,
	depth: Int,
	linkInfo: LinkInfo,
	parameterById: Map<ParameterId, Parameter>,
	expanded: Map<ParameterGroupId, Boolean>,
	visibleParamIds: Set<ParameterId>?,
	forceExpanded: Boolean,
	namingGroupId: ParameterGroupId?,
	out: MutableList<ParameterRow>,
) {
	val run = ArrayList<Parameter>()

	for (node in nodes) {
		when (node) {
			is ParameterNode.Param -> {
				parameterById[node.id]?.let { run.add(it) }
			}

			is ParameterNode.Group -> {
				if (run.isNotEmpty()) {
					out += pairRun(run, depth, linkInfo, parameterById, visibleParamIds)
					run.clear()
				}

				// Drop empty groups regardless of fold state, except the group being renamed and its ancestors.
				if (
					visibleParamIds != null &&
					!groupHasVisibleParam(node, visibleParamIds) &&
					!groupHoldsGroup(node, namingGroupId)
				) {
					continue
				}

				val isExpanded = forceExpanded || (expanded[node.id] ?: node.initiallyOpen)
				out += ParameterRow.GroupHeader(node.id, node.name, depth, isExpanded)

				if (isExpanded) {
					walkParameterNodes(
						node.children,
						depth + 1,
						linkInfo,
						parameterById,
						expanded,
						visibleParamIds,
						forceExpanded,
						namingGroupId,
						out,
					)
				}
			}
		}
	}

	if (run.isNotEmpty()) {
		out += pairRun(run, depth, linkInfo, parameterById, visibleParamIds)
	}
}

/**
 * Whether [group]'s subtree contains any parameter in [visible].
 *
 * @param ParameterNode.Group group   The group to test.
 * @param Set                 visible The filter set of parameter ids to keep.
 * @return Boolean True when any leaf under the group is in [visible].
 */
private fun groupHasVisibleParam(group: ParameterNode.Group, visible: Set<ParameterId>): Boolean {
	for (child in group.children) {
		when (child) {
			is ParameterNode.Param -> {
				if (child.id in visible) {
					return true
				}
			}

			is ParameterNode.Group -> {
				if (groupHasVisibleParam(child, visible)) {
					return true
				}
			}
		}
	}

	return false
}

/**
 * Whether [group] is the group [groupId] names, or holds it at any depth.
 *
 * @param ParameterNode.Group group   The group to test.
 * @param ParameterGroupId?   groupId The group looked for, or null for none, which nothing holds.
 * @return Boolean True when [groupId] names [group] or a group under it.
 */
private fun groupHoldsGroup(group: ParameterNode.Group, groupId: ParameterGroupId?): Boolean {
	if (groupId == null) {
		return false
	}

	if (group.id == groupId) {
		return true
	}

	return group.children.any { child -> child is ParameterNode.Group && groupHoldsGroup(child, groupId) }
}

/**
 * Converts a sibling parameter run into slider and 2D pad rows, attaching each eligible slider's
 * next-sibling link candidate.
 *
 * @param List     params          The parameter run in panel order.
 * @param Int      depth           The group nesting level for emitted rows.
 * @param LinkInfo linkInfo        The link lookups.
 * @param Map      parameterById   Map of id to [Parameter].
 * @param Set?     visibleParamIds Optional filter set; a pad survives if either member matches.
 * @return List<ParameterRow> The slider and pad rows for the run.
 */
private fun pairRun(
	params: List<Parameter>,
	depth: Int,
	linkInfo: LinkInfo,
	parameterById: Map<ParameterId, Parameter>,
	visibleParamIds: Set<ParameterId>?,
): List<ParameterRow> =
	buildList {
		for ((runIndex, parameter) in params.withIndex()) {
			if (parameter.id in linkInfo.verticalMembers) {
				continue
			}

			val verticalId = linkInfo.verticalByHorizontal[parameter.id]
			val vertical = verticalId?.let { parameterById[it] }

			if (vertical != null) {
				// A pad is one control over two axes, so it survives the filter if either axis is visible.
				if (visibleParamIds == null || parameter.id in visibleParamIds || vertical.id in visibleParamIds) {
					add(ParameterRow.Pair2D(parameter, vertical, depth))
				}
			} else {
				if (visibleParamIds == null || parameter.id in visibleParamIds) {
					val nextParameter = params.getOrNull(runIndex + 1)
					val linkCandidateId =
						if (
							nextParameter != null &&
							parameter.id !in linkInfo.linkMemberIds &&
							nextParameter.id !in linkInfo.linkMemberIds
						) {
							nextParameter.id
						} else {
							null
						}
					add(ParameterRow.Single(parameter, depth, linkCandidateId))
				}
			}
		}
	}

/**
 * Returns the [ParameterSelection] targeted by clicking [row]'s grab handle, or null for a group header.
 *
 * @param ParameterRow row The row whose handle was clicked.
 * @return ParameterSelection? Both axes (horizontal active) for a pad, the parameter for a slider, or null.
 */
internal fun parameterSelectionOf(row: ParameterRow): ParameterSelection? =
	when (row) {
		is ParameterRow.Single -> {
			ParameterSelection.of(row.parameter.id)
		}

		is ParameterRow.Pair2D -> {
			ParameterSelection(setOf(row.horizontal.id, row.vertical.id), row.horizontal.id)
		}

		is ParameterRow.GroupHeader -> {
			null
		}
	}

/**
 * The display name of the row currently being dragged (a parameter name, a pad's horizontal axis name,
 * or a group name), for the floating drag ghost.
 *
 * @param List    rows        The current render rows.
 * @param String? draggingKey The dragged row's key, or null.
 * @return String The dragged row's display name, or empty when none.
 */
internal fun draggedRowLabel(rows: List<ParameterRow>, draggingKey: String?): String {
	val row = rows.firstOrNull { candidate -> rowKey(candidate) == draggingKey } ?: return ""

	return when (row) {
		is ParameterRow.Single -> row.parameter.name
		is ParameterRow.Pair2D -> row.horizontal.name
		is ParameterRow.GroupHeader -> row.name
	}
}