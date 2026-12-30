package org.umamo.ui.workspace.spaces.sources

import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.ui.workspace.rowdrag.RowDragController

/** What a dragged row carries: the binding a layer row stands for, or the tile a tile row stands for. */
internal sealed interface SourcesDragPayload {
	data class Layer(val ref: SourceLayerRef) : SourcesDragPayload

	data class Tile(val tileId: AtlasTileId) : SourcesDragPayload
}

/**
 * Returns the drag payload for [node], or null if the row cannot be dragged (files, drawables,
 * unbound groups, layers under review, and ignored layers).
 *
 * @param SourcesNode node The row.
 * @return SourcesDragPayload? What the row carries, or null.
 */
internal fun sourcesDragPayload(node: SourcesNode): SourcesDragPayload? =
	when (val kind = node.kind) {
		is SourcesNodeKind.Layer -> if (node.status.isReview || node.status == SourcesStatus.Ignored) null else SourcesDragPayload.Layer(kind.ref)
		is SourcesNodeKind.Tile -> SourcesDragPayload.Tile(kind.tileId)
		else -> null
	}

/**
 * Resolves a drop into a `(tileId, targetRef)` rebind, or null if the pair is invalid.
 * Layers under review and ignored layers are rejected as drop targets.
 *
 * @param SourcesDragPayload payload The dragged row.
 * @param SourcesNode        target  The row dropped on.
 * @return Pair? The tile to rebind and its new binding, or null.
 */
internal fun relinkFor(payload: SourcesDragPayload, target: SourcesNode): Pair<AtlasTileId, SourceLayerRef>? {
	val kind = target.kind

	return when {
		payload is SourcesDragPayload.Layer && kind is SourcesNodeKind.Tile -> kind.tileId to payload.ref
		payload is SourcesDragPayload.Tile && kind is SourcesNodeKind.Layer && !target.status.isReview && target.status != SourcesStatus.Ignored -> payload.tileId to kind.ref
		else -> null
	}
}

/**
 * Applies a Sources drag drop through [relinkFor] and expands the target layer row identified by the
 * resulting binding (not the hovered duplicate row, if any).
 *
 * @param RowDragController controller The drag state (read then ended).
 * @param Map               nodeById   Visible rows by node id.
 * @param Function?         onRelink   Rebinds the tile to the layer, or null for a no-op.
 * @param Function          expand     Expands the given node id.
 */
internal fun performSourcesDrop(
	controller: RowDragController<SourcesDragPayload>,
	nodeById: Map<String, SourcesNode>,
	onRelink: ((List<AtlasTileId>, SourceLayerRef?, List<AtlasTileId>) -> Unit)?,
	expand: (String) -> Unit,
) {
	val payload = controller.draggedPayload
	val target = controller.dropTargetKey?.let { key -> nodeById[key] }
	val rebind = if (payload != null && target != null) relinkFor(payload, target) else null

	if (onRelink != null && rebind != null) {
		val (tileId, ref) = rebind
		onRelink(listOf(tileId), ref, emptyList())
		expand(sourcesLayerRowId(ref.sourceId, ref.layerKey))
	}

	controller.end()
}