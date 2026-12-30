package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.runtime.Immutable
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PuppetModel

/** The stable node id of the synthetic puppet root - the one row open by default in the outliner. */
internal const val OUTLINER_ROOT_ID = "root"

/** The stable node id of the synthetic Deformers row, which holds every warp and bone (UMA § 7.3 `expanded`). */
internal const val OUTLINER_DEFORMERS_ID = "deformers"

/**
 * Row icon kind, drawn from the shared UmamoIcons set inside a fixed-width slot.
 */
internal enum class OutlinerIcon {
	/** The puppet root. */
	PuppetRoot,

	/** The deformer-hierarchy group node. */
	Deformers,

	/** An organizational part / folder. */
	Part,

	/** A drawable art mesh. */
	Drawable,

	/** A warp (FFD lattice) deformer. */
	WarpDeformer,

	/** A bone (rotation/pivot deformer). */
	Bone,
}

/**
 * Immutable node in the unified outliner tree: a part, drawable, deformer, or synthetic grouping row
 * (puppet root or Deformers).  Synthetic rows carry a null [target].
 *
 * @property String           id         A stable, unique key for expand-state and reveal lookup.
 * @property String           label      The display text (localized for synthetic rows; document name otherwise).
 * @property OutlinerIcon     icon       The icon kind.
 * @property Boolean          dimmed     Whether the row renders muted (hidden or sketch).
 * @property SelectionTarget? target     What the row selects when clicked, or null for a synthetic row.
 * @property List             children   The child rows in display order.
 * @property Boolean          selectable Whether the row's entity is viewport-selectable.
 */
@Immutable
internal data class OutlinerNode(
	val id: String,
	val label: String,
	val icon: OutlinerIcon,
	val dimmed: Boolean,
	val target: SelectionTarget?,
	val children: List<OutlinerNode>,
	val selectable: Boolean = true,
)

/**
 * The stable node id of the row that stands for [target] (UMA § 7.3 `expanded`).
 *
 * @param SelectionTarget target The part, drawable, or deformer.
 * @return String The node id.
 */
internal fun outlinerNodeId(target: SelectionTarget): String =
	when (target) {
		is SelectionTarget.Drawable -> "drawable:${target.id.raw}"
		is SelectionTarget.Part -> "part:${target.id.raw}"
		is SelectionTarget.Deformer -> "deformer:${target.id.raw}"
	}

/**
 * The ids of every node that has children, at or under any of [nodeIds].
 *
 * @param OutlinerNode root    The tree.
 * @param Set<String>  nodeIds The nodes whose hierarchies are looked through.
 * @return List<String> The branches' ids; empty when none of the nodes holds anything.
 */
internal fun branchIdsUnder(root: OutlinerNode, nodeIds: Set<String>): List<String> {
	val branchIds = ArrayList<String>()

	/**
	 * Adds [node]'s id when it is a branch inside one of the hierarchies, then looks through its children.
	 *
	 * @param OutlinerNode node   The node.
	 * @param Boolean      within Whether one of its ancestors is among the nodes asked for.
	 */
	fun visit(node: OutlinerNode, within: Boolean) {
		val inside = within || node.id in nodeIds

		if (inside && node.children.isNotEmpty()) {
			branchIds.add(node.id)
		}

		node.children.forEach { child -> visit(child, inside) }
	}

	visit(root, within = false)

	return branchIds
}

/**
 * Builds the outliner tree from [puppet]: a root holding the Deformers hierarchy followed by the
 * top-level org tree in order.  Dangling ids are dropped.
 *
 * @param PuppetModel puppet         The rig to walk.
 * @param String      rootLabel      The localized label for the puppet root row.
 * @param String      deformersLabel The localized label for the deformer-hierarchy row.
 * @return OutlinerNode The root node of the unified tree.
 */
internal fun buildOutlinerTree(puppet: PuppetModel, rootLabel: String = "Puppet", deformersLabel: String = "Deformers"): OutlinerNode {
	val deformers = buildDeformersNode(puppet, deformersLabel)

	val partsById = puppet.parts.associateBy { part -> part.id }
	val drawablesById = puppet.drawables.associateBy { drawable -> drawable.id }

	/**
	 * Builds the outliner node for a drawable.
	 *
	 * @param Drawable drawable The drawable.
	 * @return OutlinerNode The leaf node.
	 */
	fun drawableNode(drawable: Drawable): OutlinerNode =
		OutlinerNode(
			id = outlinerNodeId(SelectionTarget.Drawable(drawable.id)),
			label = drawable.name,
			icon = OutlinerIcon.Drawable,
			dimmed = !drawable.isVisible,
			target = SelectionTarget.Drawable(drawable.id),
			children = emptyList(),
			selectable = drawable.isSelectable,
		)

	// Assigned after partNode because childNodes and partNode are mutually recursive.
	var childNodes: (List<OrgChild>) -> List<OutlinerNode> = { emptyList() }

	/**
	 * Builds the outliner node for a part, with its children under it.
	 *
	 * @param Part part The part.
	 * @return OutlinerNode The part's node.
	 */
	fun partNode(part: Part): OutlinerNode =
		OutlinerNode(
			id = outlinerNodeId(SelectionTarget.Part(part.id)),
			label = part.name,
			icon = OutlinerIcon.Part,
			dimmed = !part.isVisible || part.isSketch,
			target = SelectionTarget.Part(part.id),
			children = childNodes(part.children),
			selectable = part.isSelectable,
		)

	childNodes = { children ->
		children.mapNotNull { child ->
			when (child) {
				is OrgChild.Drawable -> drawablesById[child.id]?.let { drawableNode(it) }
				is OrgChild.Part -> partsById[child.id]?.let { partNode(it) }
			}
		}
	}

	return OutlinerNode(
		id = OUTLINER_ROOT_ID,
		label = rootLabel,
		icon = OutlinerIcon.PuppetRoot,
		dimmed = false,
		target = null,
		children = listOf(deformers) + childNodes(puppet.rootChildren),
	)
}

/**
 * Filters [root] by kind toggles and then by [query], always keeping the puppet root so the panel
 * never goes blank.  Hidden parts hoist their kept children upward.
 *
 * @param OutlinerNode root          The full tree.
 * @param String       query         The case-insensitive name filter (blank disables filtering).
 * @param Boolean      showParts     Whether to keep part rows.
 * @param Boolean      showDrawables Whether to keep drawable rows.
 * @param Boolean      showDeformers Whether to keep the Deformers hierarchy.
 * @return OutlinerNode The pruned root.
 */
internal fun filterOutliner(root: OutlinerNode, query: String, showParts: Boolean, showDrawables: Boolean, showDeformers: Boolean): OutlinerNode {
	val kindRoot = kindFiltered(root, showParts, showDrawables, showDeformers).firstOrNull() ?: root.copy(children = emptyList())

	return queryPruned(kindRoot, query.trim()) ?: kindRoot.copy(children = emptyList())
}

/**
 * Adds the contiguous range of visible targets between the active anchor and [clickedIndex] to
 * [current], making [clickedTarget] active.
 *
 * @param List            orderedTargets The visible rows' targets in display order (null for non-selectable rows).
 * @param Selection       current        The selection before the click.
 * @param Int             clickedIndex   The clicked row's index in [orderedTargets].
 * @param SelectionTarget clickedTarget  The clicked row's target (becomes active).
 * @return Selection The selection after the range add.
 */
internal fun outlinerRangeSelection(orderedTargets: List<SelectionTarget?>, current: Selection, clickedIndex: Int, clickedTarget: SelectionTarget): Selection {
	val anchorIndex = current.active?.let { active -> orderedTargets.indexOfFirst { it == active } }?.takeIf { it >= 0 } ?: clickedIndex
	val low = minOf(anchorIndex, clickedIndex)
	val high = maxOf(anchorIndex, clickedIndex)
	val rangeTargets = orderedTargets.subList(low, high + 1).filterNotNull()

	return Selection(current.targets + rangeTargets, clickedTarget)
}

/**
 * Filters a subtree by kind toggles, returning a list so a hidden part can hoist its kept children
 * directly into its parent.
 *
 * @param OutlinerNode node          The node to filter.
 * @param Boolean      showParts     Whether part rows are kept.
 * @param Boolean      showDrawables Whether drawable rows are kept.
 * @param Boolean      showDeformers Whether the deformer hierarchy is kept.
 * @return List The kept node, hoisted children, or an empty list.
 */
private fun kindFiltered(node: OutlinerNode, showParts: Boolean, showDrawables: Boolean, showDeformers: Boolean): List<OutlinerNode> {
	val isDeformerKind = node.icon == OutlinerIcon.Deformers || node.icon == OutlinerIcon.WarpDeformer || node.icon == OutlinerIcon.Bone

	if (!showDeformers && isDeformerKind) {
		return emptyList()
	}

	if (!showDrawables && node.icon == OutlinerIcon.Drawable) {
		return emptyList()
	}

	val keptChildren = node.children.flatMap { child -> kindFiltered(child, showParts, showDrawables, showDeformers) }

	return if (!showParts && node.icon == OutlinerIcon.Part) {
		keptChildren
	} else {
		listOf(node.copy(children = keptChildren))
	}
}

/**
 * Prunes a subtree to paths whose label matches [query], keeping the puppet root even with no match.
 *
 * @param OutlinerNode node  The kind-filtered node.
 * @param String       query The trimmed, case-insensitive name filter (empty matches everything).
 * @return OutlinerNode? The pruned node, or null when nothing in this subtree matches.
 */
private fun queryPruned(node: OutlinerNode, query: String): OutlinerNode? {
	if (query.isEmpty()) {
		return node
	}

	val selfMatches = node.label.contains(query, ignoreCase = true)
	val keptChildren = node.children.mapNotNull { child -> queryPruned(child, query) }

	return when {
		selfMatches || keptChildren.isNotEmpty() -> node.copy(children = keptChildren)
		node.icon == OutlinerIcon.PuppetRoot -> node.copy(children = emptyList())
		else -> null
	}
}

/**
 * Builds the Deformers node, nesting deformers by [Deformer.parent] in model list order.  Always
 * present even when empty; [visited] guards against cyclic parent references.
 *
 * @param PuppetModel puppet         The rig whose deformers populate the node.
 * @param String      deformersLabel The localized label for the node.
 * @return OutlinerNode The Deformers hierarchy node.
 */
private fun buildDeformersNode(puppet: PuppetModel, deformersLabel: String): OutlinerNode {
	val childrenByParent = puppet.deformers.groupBy { deformer -> deformer.parent }
	val visited = HashSet<String>()

	/**
	 * Builds the outliner node for a deformer, with the deformers nested in it; a deformer already visited gets no
	 * children.
	 *
	 * @param Deformer deformer The deformer.
	 * @return OutlinerNode The deformer's node.
	 */
	fun deformerNode(deformer: Deformer): OutlinerNode {
		val icon =
			when (deformer) {
				is Deformer.Warp -> OutlinerIcon.WarpDeformer
				is Deformer.Rotation -> OutlinerIcon.Bone
			}
		val children =
			if (visited.add(deformer.id.raw)) {
				childrenByParent[deformer.id].orEmpty().map { child -> deformerNode(child) }
			} else {
				emptyList()
			}

		return OutlinerNode(
			id = outlinerNodeId(SelectionTarget.Deformer(deformer.id)),
			label = deformer.name,
			icon = icon,
			dimmed = !deformer.isVisible,
			target = SelectionTarget.Deformer(deformer.id),
			children = children,
			selectable = deformer.isSelectable,
		)
	}

	val roots = childrenByParent[null].orEmpty().map { deformer -> deformerNode(deformer) }

	return OutlinerNode(
		id = OUTLINER_DEFORMERS_ID,
		label = deformersLabel,
		icon = OutlinerIcon.Deformers,
		dimmed = false,
		target = null,
		children = roots,
	)
}