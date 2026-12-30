package org.umamo.ui.workspace.spaces.sources

import androidx.compose.runtime.Immutable
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DrawableId

/**
 * One visible row after flattening, holding the node and its nesting depth.
 *
 * Immutable so unchanged rows keep structural equality and skip recomposition when rebuilt.
 *
 * @property SourcesNode node  The node the row shows.
 * @property Int         depth How deep the row sits, 0 for a file and the unbound group.
 */
@Immutable
internal data class SourcesRow(val node: SourcesNode, val depth: Int)

/**
 * Flattens the tree into visible rows, placing a node's children after it when [isOpen] says its row
 * is expanded.
 *
 * @param List<SourcesNode> nodes  The top-level rows.
 * @param Function          isOpen Whether the row with the given id is expanded.
 * @return List<SourcesRow> The rows top to bottom, each with its depth.
 */
internal fun flattenSources(nodes: List<SourcesNode>, isOpen: (String) -> Boolean): List<SourcesRow> {
	val rows = ArrayList<SourcesRow>()

	/**
	 * Adds a node's row, then its children's when the node is open.
	 *
	 * @param SourcesNode node  The node to add.
	 * @param Int         depth The node's nesting depth.
	 */
	fun visit(node: SourcesNode, depth: Int) {
		rows.add(SourcesRow(node, depth))

		if (node.children.isNotEmpty() && isOpen(node.id)) {
			for (child in node.children) {
				visit(child, depth + 1)
			}
		}
	}

	for (node in nodes) {
		visit(node, 0)
	}

	return rows
}

/** The art a row previews on hover (a tile's source art or a drawable's crop of the atlas). */
internal sealed interface SourcesPreviewSubject {
	data class Tile(val tileId: AtlasTileId) : SourcesPreviewSubject

	data class Drawable(val drawableId: DrawableId) : SourcesPreviewSubject
}

/**
 * Returns the art a row previews on hover, or null if the document holds no pixels for it.
 *
 * Reads [SourcesNode.tileIds] directly so a search filter hiding child rows does not hide the preview.
 *
 * @param SourcesNode node The hovered row.
 * @return SourcesPreviewSubject? What the row previews, or null for nothing.
 */
internal fun sourcesPreviewSubject(node: SourcesNode): SourcesPreviewSubject? =
	when (val kind = node.kind) {
		is SourcesNodeKind.Tile -> SourcesPreviewSubject.Tile(kind.tileId)
		is SourcesNodeKind.Layer -> node.tileIds.firstOrNull()?.let { tileId -> SourcesPreviewSubject.Tile(tileId) }
		is SourcesNodeKind.Drawable -> SourcesPreviewSubject.Drawable(kind.drawableId)
		is SourcesNodeKind.Source, SourcesNodeKind.UnboundGroup -> null
	}

/**
 * Returns the drawables selected when clicking a row.
 *
 * Reads [SourcesNode.drawableIds] directly so selection stays consistent even when a search filters children.
 *
 * @param SourcesNode node The clicked row.
 * @return List The targets, possibly empty.
 */
internal fun sourcesSelectionTargets(node: SourcesNode): List<SelectionTarget> =
	when (val kind = node.kind) {
		is SourcesNodeKind.Drawable -> listOf(SelectionTarget.Drawable(kind.drawableId))
		is SourcesNodeKind.Tile, is SourcesNodeKind.Layer -> node.drawableIds.map { drawableId -> SelectionTarget.Drawable(drawableId) }
		is SourcesNodeKind.Source, SourcesNodeKind.UnboundGroup -> emptyList()
	}