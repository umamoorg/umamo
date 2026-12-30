package org.umamo.interop.moc3.import

import org.umamo.runtime.model.DEFAULT_DRAW_ORDER
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.RenderNode

/**
 * Builds the runtime render-order tree from the moc's explicit render-order groups (group 0 is the
 * root), or null when none are present.
 *
 * Runs before [importParts] so panel indices can be reconstructed from the resulting tree.
 *
 * @param Moc3ImportContext context The import's derived state.
 * @return RenderGroup? The render root, or null when the moc has no render-order groups.
 */
internal fun importRenderRoot(context: Moc3ImportContext): RenderGroup? {
	val mocDocument = context.mocDocument

	if (mocDocument.renderOrderGroups.isEmpty()) {
		return null
	}

	val visitedGroups = HashSet<Int>()

	/**
	 * Builds the render nodes of a render-order group, recursing into draw-order groups and visiting each group
	 * once.
	 *
	 * @param Int groupIndex The group's index in the render-order group list.
	 * @return List<RenderNode> The group's nodes, empty for an unknown or already visited group.
	 */
	fun childrenOf(groupIndex: Int): List<RenderNode> {
		val group = mocDocument.renderOrderGroups.getOrNull(groupIndex) ?: return emptyList()

		if (!visitedGroups.add(groupIndex)) {
			return emptyList()
		}

		return group.children.mapNotNull { child ->
			when (child.kind) {
				// MOC3 §5.6 render-order child kind 0: a drawable leaf.
				0 -> {
					context.drawableIdsByFileIndex.getOrNull(child.index)?.let(::RenderDrawable)
				}

				// Kind 1: a draw-order group part; its members live in the referenced sub-group record.
				1 -> {
					val part = mocDocument.parts.getOrNull(child.index) ?: return@mapNotNull null
					val partId = context.partIds.getOrNull(child.index) ?: return@mapNotNull null
					RenderGroup(
						partId = partId,
						drawOrder = partStaticDrawOrder(context, part),
						children = childrenOf(child.groupIndex),
						channelGrids = partChannelsOf(context, part, child.index),
						composite = partCompositeOf(context, part, child.index),
					)
				}

				else -> {
					null
				}
			}
		}
	}

	val root = RenderGroup(null, DEFAULT_DRAW_ORDER, childrenOf(0))
	// Append drawables omitted by malformed or truncated render-order groups so they still render.
	val placedLeaves = ArrayList<DrawableId>()
	collectRenderLeaves(root, placedLeaves)
	val placedDrawableIds = placedLeaves.toHashSet()
	val missingLeaves =
		context.drawableIdsByFileIndex.filter { drawableId -> drawableId !in placedDrawableIds }.map(::RenderDrawable)

	return if (missingLeaves.isEmpty()) {
		root
	} else {
		root.copy(children = root.children + missingLeaves)
	}
}

/**
 * Reconstructs each drawable's panel index from [renderRoot].
 *
 * Render order is back-to-front, so reversing the leaf sequence gives front-to-back panel order.
 *
 * @param RenderGroup? renderRoot The render tree, or null when the moc carried none.
 * @return Map<DrawableId, Int> Panel index per placed drawable, front-most at 0.
 */
internal fun panelIndexesFrom(renderRoot: RenderGroup?): Map<DrawableId, Int> =
	buildMap {
		if (renderRoot != null) {
			val leaves = ArrayList<DrawableId>()
			collectRenderLeaves(renderRoot, leaves)
			leaves.asReversed().forEachIndexed { panelIndex, drawableId ->
				if (drawableId !in this) {
					put(drawableId, panelIndex)
				}
			}
		}
	}

/**
 * Collects a render tree's drawable leaves depth-first into [into] (back-to-front order).
 *
 * @param RenderNode            node The subtree root.
 * @param ArrayList<DrawableId> into The destination leaf list.
 */
private fun collectRenderLeaves(
	node: RenderNode,
	into: ArrayList<DrawableId>,
) {
	when (node) {
		is RenderDrawable -> into.add(node.id)
		is RenderGroup -> node.children.forEach { child -> collectRenderLeaves(child, into) }
	}
}