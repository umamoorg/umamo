package org.umamo.ui.workspace.layout

import org.umamo.ui.workspace.SpaceKind

/**
 * A structural edit to an area tree, addressed by leaf id and applied by [reduce].  Ratio drags
 * bypass this and rewrite their subtree directly.
 *
 * @property String areaId The leaf the command targets.
 */
sealed interface AreaCommand {
	val areaId: String

	/**
	 * Splits the target leaf along [orientation] at [ratio]; the new sibling copies its space.
	 */
	data class SplitArea(
		override val areaId: String,
		val orientation: SplitOrientation,
		val ratio: Float = 0.5f,
	) : AreaCommand

	/** Close the target leaf, collapsing its parent split into the surviving sibling. */
	data class CloseArea(override val areaId: String) : AreaCommand

	/** Switch the target leaf to a different editor [kind], keeping its id. */
	data class SwitchSpace(override val areaId: String, val kind: SpaceKind) : AreaCommand

	/**
	 * Joins two direct-sibling leaves by collapsing their shared split into [survivorId].
	 */
	data class JoinAreas(val survivorId: String, val consumedId: String) : AreaCommand {
		override val areaId: String get() = survivorId
	}

	/**
	 * Lifts [sourceId] out of its slot and docks it as a full-span strip along [edge] taking [ratio]
	 * of the perpendicular axis.  A no-op if it is the sole area.
	 */
	data class DockArea(val sourceId: String, val edge: DockEdge, val ratio: Float) : AreaCommand {
		override val areaId: String get() = sourceId
	}
}

/**
 * Which edge of the workspace a [AreaCommand.DockArea] docks its leaf against.  Bottom/Top dock a
 * full-width strip; Left/Right dock a full-height one.
 */
enum class DockEdge {
	Top,
	Bottom,
	Left,
	Right,
}

/**
 * Applies [command] to [root] without mutating it.  Unknown ids are no-ops.
 *
 * @param AreaNode    root    The tree to edit.
 * @param AreaCommand command The structural edit to apply.
 * @return AreaNode The resulting tree.
 */
fun reduce(root: AreaNode, command: AreaCommand): AreaNode =
	when (command) {
		is AreaCommand.SplitArea -> {
			mapLeaf(root, command.areaId) { leaf ->
				SplitNode(
					orientation = command.orientation,
					ratio = command.ratio,
					first = leaf,
					second = LeafArea(newAreaId(), leaf.space),
				)
			}
		}

		is AreaCommand.SwitchSpace -> {
			mapLeaf(root, command.areaId) { leaf -> leaf.copy(space = command.kind) }
		}

		is AreaCommand.CloseArea -> {
			closeArea(root, command.areaId)
		}

		is AreaCommand.JoinAreas -> {
			// removeLeaf collapses a split to its OTHER child, so removing the consumed sibling promotes
			// the survivor - but only valid when the two really are direct siblings, else a no-op.
			if (command.survivorId != command.consumedId &&
				areDirectSiblings(root, command.survivorId, command.consumedId)
			) {
				removeLeaf(root, command.consumedId) ?: root
			} else {
				root
			}
		}

		is AreaCommand.DockArea -> {
			dockArea(root, command.sourceId, command.edge, command.ratio)
		}
	}

/**
 * Lifts [sourceId] out of its slot and docks it along [edge] with fraction [ratio].  Returns [root]
 * when missing or the sole area.
 *
 * @param AreaNode root     The tree to edit.
 * @param String   sourceId The leaf to dock.
 * @param DockEdge edge     The workspace edge to dock against.
 * @param Float    ratio    The docked strip's fraction of the perpendicular axis.
 * @return AreaNode The restructured tree, or [root] unchanged on a no-op.
 */
private fun dockArea(root: AreaNode, sourceId: String, edge: DockEdge, ratio: Float): AreaNode {
	val sourceLeaf = findLeaf(root, sourceId)
	val remainder = removeLeaf(root, sourceId)

	if (sourceLeaf == null || remainder == null) {
		return root
	}

	val stripRatio = ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO)

	return when (edge) {
		// The strip is the first child for Top/Left and the second for Bottom/Right, so the ratio (always
		// the leading child's fraction) is the strip's share where it leads and the complement otherwise.
		DockEdge.Top -> SplitNode(SplitOrientation.Vertical, stripRatio, sourceLeaf, remainder)

		DockEdge.Bottom -> SplitNode(SplitOrientation.Vertical, 1f - stripRatio, remainder, sourceLeaf)

		DockEdge.Left -> SplitNode(SplitOrientation.Horizontal, stripRatio, sourceLeaf, remainder)

		DockEdge.Right -> SplitNode(SplitOrientation.Horizontal, 1f - stripRatio, remainder, sourceLeaf)
	}
}

/**
 * Finds the leaf with id [areaId] anywhere in [node], or null if absent.
 *
 * @param AreaNode node   The subtree to search.
 * @param String   areaId The leaf id to find.
 * @return LeafArea? The matching leaf, or null.
 */
private fun findLeaf(node: AreaNode, areaId: String): LeafArea? =
	when (node) {
		is LeafArea -> if (node.id == areaId) node else null
		is SplitNode -> findLeaf(node.first, areaId) ?: findLeaf(node.second, areaId)
	}

/**
 * Whether [firstId] and [secondId] are the two direct leaf children of the same [SplitNode].
 *
 * @param AreaNode node     The subtree to search.
 * @param String   firstId  One leaf id.
 * @param String   secondId The other leaf id.
 * @return Boolean True when the two are direct sibling leaves somewhere in [node].
 */
internal fun areDirectSiblings(node: AreaNode, firstId: String, secondId: String): Boolean =
	when (node) {
		is LeafArea -> {
			false
		}

		is SplitNode -> {
			val firstChild = node.first
			val secondChild = node.second
			val matchedHere =
				firstChild is LeafArea &&
					secondChild is LeafArea &&
					(
						(firstChild.id == firstId && secondChild.id == secondId) ||
							(firstChild.id == secondId && secondChild.id == firstId)
					)
			matchedHere ||
				areDirectSiblings(firstChild, firstId, secondId) ||
				areDirectSiblings(secondChild, firstId, secondId)
		}
	}

/**
 * Returns a copy of [node] with leaf [areaId] replaced by [transform]'s result.
 *
 * @param AreaNode node      The subtree to walk.
 * @param String   areaId    The leaf id to replace.
 * @param Function transform Maps the matched leaf to its replacement node.
 * @return AreaNode The rewritten subtree.
 */
private fun mapLeaf(node: AreaNode, areaId: String, transform: (LeafArea) -> AreaNode): AreaNode =
	when (node) {
		is LeafArea -> {
			if (node.id == areaId) {
				transform(node)
			} else {
				node
			}
		}

		is SplitNode -> {
			node.copy(
				first = mapLeaf(node.first, areaId, transform),
				second = mapLeaf(node.second, areaId, transform),
			)
		}
	}

/**
 * Closes leaf [areaId] by collapsing its parent split.  Refuses to close the sole leaf.
 *
 * @param AreaNode root   The tree to edit.
 * @param String   areaId The leaf id to close.
 * @return AreaNode The tree with the leaf removed (or unchanged if it is the sole area / not found).
 */
private fun closeArea(root: AreaNode, areaId: String): AreaNode {
	if (root is LeafArea) {
		return root
	}

	return removeLeaf(root, areaId) ?: root
}

/**
 * Removes leaf [areaId] from [node], collapsing its parent split to the surviving sibling, or
 * returns null if absent.
 *
 * @param AreaNode node   The subtree to search.
 * @param String   areaId The leaf id to remove.
 * @return AreaNode? The rewritten subtree, or null if the leaf was not found here.
 */
private fun removeLeaf(node: AreaNode, areaId: String): AreaNode? =
	when (node) {
		is LeafArea -> {
			null
		}

		is SplitNode -> {
			val firstChild = node.first
			val secondChild = node.second

			when {
				firstChild is LeafArea && firstChild.id == areaId -> {
					secondChild
				}

				secondChild is LeafArea && secondChild.id == areaId -> {
					firstChild
				}

				else -> {
					val rewrittenFirst = removeLeaf(firstChild, areaId)

					if (rewrittenFirst != null) {
						node.copy(first = rewrittenFirst)
					} else {
						val rewrittenSecond = removeLeaf(secondChild, areaId)

						if (rewrittenSecond != null) {
							node.copy(second = rewrittenSecond)
						} else {
							null
						}
					}
				}
			}
		}
	}