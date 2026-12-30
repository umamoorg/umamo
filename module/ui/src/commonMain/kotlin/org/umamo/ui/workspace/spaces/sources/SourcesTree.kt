package org.umamo.ui.workspace.spaces.sources

import androidx.compose.runtime.Immutable
import org.umamo.reimport.LayerMatch
import org.umamo.reimport.tileCarriesNoRigWork
import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.drawableIdsByAtlasTile
import org.umamo.runtime.model.originRelativeX
import org.umamo.runtime.model.originRelativeZ
import org.umamo.ui.model.artwork.SourceFilePresence

/*
 * The Sources table as a tree: artwork file -> its layers (the inventory as of the last read) -> the
 * tiles bound to each layer -> the drawables over each tile, plus a trailing group for art bound to
 * no layer.  A pure function over the model so it unit-tests without a composition; the space renders it.
 */

/** The id of the synthetic unbound-art group row. */
internal const val SOURCES_UNBOUND_GROUP_ID: String = "unbound"

/** Whether an artwork file is still where the document last read it. */
internal enum class SourcePresence {
	Present,
	Missing,
	Unknown,
}

/**
 * The kinds of row the Sources space can show or hide, each toggled on its own: the table shows the
 * rows of every enabled kind, with their descendants and the ancestors that give them context.  With
 * every kind enabled nothing is hidden at all.
 */
internal enum class SourcesFilter {
	/** Layers some tile is bound to, by a stable key or by name. */
	Bound,

	/** Layers no tile is bound to (the ignored ones among them), and tiles bound to no layer. */
	Unbound,

	/** Artwork files that are no longer where the document read them, with everything under them. */
	Missing,

	/** Bindings a reload could not resolve, covering tiles bound to a layer their file no longer lists, has erased to nothing, or a replacement file lacks. */
	NeedsReview,
}

/** The status a row shows at its right edge. */
internal enum class SourcesStatus {
	Present,
	Missing,
	Unknown,

	/** A layer some tile is bound to through a format-minted key. */
	Bound,

	/** A layer some tile is bound to through a name-and-order key, which only holds while the layer keeps its name and place. */
	BoundByName,

	/** A layer no tile is bound to, or a tile bound to no layer. */
	Unbound,

	/** A tile that is in the document but on no page. */
	Unplaced,

	/** A binding to a layer its file no longer lists: the tile keeps its art until a person decides. */
	NeedsReview,

	/** A binding to a layer the file still has but erased to nothing: the tile keeps its art until a person decides. */
	Emptied,

	/** A binding to a layer the replacement file has no key for (Replace Artwork repointed the record): the same wait, with its own reason. */
	SourceReplaced,

	/** A present layer no tile binds that the rigger keeps out of the rig: a reload never mints it. */
	Ignored,

	/**
	 * A tile bound to a file the document does not list - a file whose sources entry this version could not
	 * read, or one a foreign writer dropped (docs/format/UMA.md §3.6).  The binding is carried as it is and
	 * waits on a person, like a lost layer.
	 */
	SourceNotListed,

	/** A row with no status of its own. */
	None,
	;

	/** Whether the row stands for a binding waiting on a person: a layer lost, erased, or lost to a replacement, or a file the document does not list. */
	val isReview: Boolean
		get() = this == NeedsReview || this == Emptied || this == SourceReplaced || this == SourceNotListed

	/**
	 * Whether a layer row carries the ignore toggle: an unbound present layer, or one already ignored.  A
	 * bound row is matched by key and needs no mark; a review row has a binding to settle first.
	 */
	val isIgnorable: Boolean
		get() = this == Unbound || this == Ignored
}

/** What a row stands for, and the identity a click or a drop acts on. */
internal sealed interface SourcesNodeKind {
	/** An artwork file the document lists. */
	data class Source(val sourceId: ArtSourceId) : SourcesNodeKind

	/** One layer of a file, as the binding a tile would carry to it. */
	data class Layer(val ref: SourceLayerRef) : SourcesNodeKind

	/** One piece of art in the document's atlas. */
	data class Tile(val tileId: AtlasTileId) : SourcesNodeKind

	/** A drawable sampling a tile. */
	data class Drawable(val drawableId: DrawableId) : SourcesNodeKind

	/** The synthetic group holding every tile bound to no layer or to a file the document does not list. */
	data object UnboundGroup : SourcesNodeKind
}

/** The secondary text a row shows after its label, as data so the space localizes it. */
internal sealed interface SourcesDetail {
	/** A file's format and inventory size, and whether a path is recorded. */
	data class Source(val format: String, val layerCount: Int, val hasPath: Boolean) : SourcesDetail

	/**
	 * A layer's size and position in the file's own canvas coordinates (source offset removed),
	 * matching what the art program displays.
	 */
	data class Layer(val width: Int, val height: Int, val left: Int, val top: Int) : SourcesDetail

	/**
	 * A layer's size and top-left position in world axes (x right, z up), used when
	 * `import.layerPositionsFromWorldAxes` is enabled.
	 */
	data class LayerOnAxes(val width: Int, val height: Int, val x: Float, val z: Float) : SourcesDetail

	/** The 1-based page a placed tile sits on. */
	data class TilePage(val pageNumber: Int) : SourcesDetail

	/** The binding a tile carries to a file the document does not list, shown as the tile carries it. */
	data class UnlistedBinding(val sourceId: ArtSourceId, val layerKey: String) : SourcesDetail

	/** No secondary text. */
	data object None : SourcesDetail
}

/**
 * What the document proposes for a binding its file no longer resolves: the layer it would move to,
 * how sure the matcher is, and the tiles that go with the move.
 *
 * @property String            candidateKey  The proposed layer's key.
 * @property String            candidateName The proposed layer's name, for the chip.
 * @property Float             score         The confidence, 0..1.
 * @property List<AtlasTileId> retires       The tiles bound to the proposed layer that accepting retires
 *                                           with their drawables - a fresh, untouched drawable a reload minted for the layer - so the chip can
 *                                           say so; empty when the layer is unbound.
 */
internal data class LayerSuggestion(
	val candidateKey: String,
	val candidateName: String,
	val score: Float,
	val retires: List<AtlasTileId> = emptyList(),
)

/**
 * One immutable row of the Sources tree.
 *
 * @property String            id          Stable, unique key for expand state and drop hit-testing.
 * @property String            label       Display text (document name, except the localized unbound group).
 * @property SourcesDetail     detail      Secondary text.
 * @property SourcesNodeKind   kind        What the row stands for.
 * @property SourcesStatus     status      Status chip.
 * @property List              children    Child rows in display order.
 * @property LayerSuggestion?  suggestion  Proposed relink for a review row, or null.
 * @property List<DrawableId>  drawableIds Drawables represented by this row (selected on click).
 * @property SourceLayerRef?   binding     Tile's bound layer ref, or null.
 * @property List<AtlasTileId> tileIds     Tiles bound to a layer row (used for review and hover preview).
 */
@Immutable
internal data class SourcesNode(
	val id: String,
	val label: String,
	val detail: SourcesDetail,
	val kind: SourcesNodeKind,
	val status: SourcesStatus,
	val children: List<SourcesNode>,
	val suggestion: LayerSuggestion? = null,
	val drawableIds: List<DrawableId> = emptyList(),
	val binding: SourceLayerRef? = null,
	val tileIds: List<AtlasTileId> = emptyList(),
)

/**
 * Probes each artwork file's presence; missing paths, null probes, or indeterminate answers report
 * [SourcePresence.Unknown] rather than [SourcePresence.Missing].
 *
 * @param List<ArtSource>     sources The document's artwork files.
 * @param SourceFilePresence? probe   The platform's probe, or null when unavailable.
 * @return Map<ArtSourceId, SourcePresence> Presence by source id.
 */
internal suspend fun probeSourcePresence(sources: List<ArtSource>, probe: SourceFilePresence?): Map<ArtSourceId, SourcePresence> {
	val answers = LinkedHashMap<ArtSourceId, SourcePresence>()

	for (source in sources) {
		val path = source.path
		val present = if (path == null || probe == null) null else probe(path)
		answers[source.id] =
			when (present) {
				null -> SourcePresence.Unknown
				true -> SourcePresence.Present
				false -> SourcePresence.Missing
			}
	}

	return answers
}

/**
 * The id of the row a layer's binding is listed under: the file and the reader's key, which is what a
 * tile bound to the layer carries.  The tree names the row by it and a drop opens the row by it, so the
 * row opened is the row the art lands under.
 *
 * @param ArtSourceId sourceId The file the layer belongs to.
 * @param String      layerKey The reader's key for the layer.
 * @return String The row's node id.
 */
internal fun sourcesLayerRowId(sourceId: ArtSourceId, layerKey: String): String = "layer:${sourceId.raw}/$layerKey"

/**
 * Builds the Sources tree with one node per artwork file holding its layers, bound tiles, and drawables,
 * plus an unbound group for tiles not listed under any file.
 *
 * @param PuppetModel puppet                      The rig to walk.
 * @param Function    presenceOf                  Returns each file's disk presence.
 * @param String      unboundGroupLabel           Localized label for the unbound-art group.
 * @param Boolean     layerPositionsFromWorldAxes Whether layer positions use world axes instead of file canvas coordinates.
 * @param Function    suggestionsFor              Candidate relink proposals ordered best first; first valid match wins.
 * @return List<SourcesNode> The top-level rows.
 */
internal fun buildSourcesTree(
	puppet: PuppetModel,
	presenceOf: (ArtSource) -> SourcePresence,
	unboundGroupLabel: String,
	layerPositionsFromWorldAxes: Boolean = false,
	suggestionsFor: (ArtSourceId, String) -> List<LayerMatch> = { _, _ -> emptyList() },
): List<SourcesNode> {
	val drawableIdsByTile = puppet.drawableIdsByAtlasTile()
	val drawableNameById = puppet.drawables.associate { drawable -> drawable.id to drawable.name }
	val tilesByBinding = puppet.atlas.tiles.filter { tile -> tile.source != null }.groupBy { tile -> tile.source!!.sourceId to tile.source!!.layerKey }
	val listedSourceIds = puppet.sources.mapTo(HashSet()) { source -> source.id }

	/**
	 * Builds the tree node for a tile, with the drawables that use it as its children.
	 *
	 * @param AtlasTileId tileId The tile.
	 * @return SourcesNode The tile's node.
	 */
	fun tileNode(tileId: AtlasTileId): SourcesNode {
		val tile = puppet.atlas.tileById.getValue(tileId)
		val placement = tile.placement
		val drawableIds = drawableIdsByTile[tile.id].orEmpty()
		val unlisted = tile.source?.takeIf { ref -> ref.sourceId !in listedSourceIds }

		return SourcesNode(
			id = "tile:${tile.id.raw}",
			label = tile.name,
			detail =
				when {
					unlisted != null -> SourcesDetail.UnlistedBinding(unlisted.sourceId, unlisted.layerKey)
					placement != null -> SourcesDetail.TilePage(placement.pageIndex + 1)
					else -> SourcesDetail.None
				},
			kind = SourcesNodeKind.Tile(tile.id),
			status =
				when {
					unlisted != null -> SourcesStatus.SourceNotListed
					placement == null -> SourcesStatus.Unplaced
					else -> SourcesStatus.None
				},
			children =
				drawableIds.map { drawableId ->
					SourcesNode(
						id = "drawable:${drawableId.raw}",
						label = drawableNameById[drawableId] ?: drawableId.raw,
						detail = SourcesDetail.None,
						kind = SourcesNodeKind.Drawable(drawableId),
						status = SourcesStatus.None,
						children = emptyList(),
					)
				},
			drawableIds = drawableIds,
			binding = tile.source,
		)
	}

	/**
	 * Builds the tree node for a source layer, its status read from the tiles bound to it.
	 *
	 * @param ArtSource     source   The artwork file the layer is in.
	 * @param String        key      The layer's key.
	 * @param String        label    The row's label.
	 * @param SourcesDetail detail   The row's detail.
	 * @param Boolean       listed   Whether the file's inventory lists the layer.
	 * @param Boolean       emptied  Whether the layer was read with no pixels.
	 * @param Boolean       replaced Whether the layer is gone because the artwork file was replaced.
	 * @param Boolean       ignored  Whether the rigger marked the layer ignored.
	 * @return SourcesNode The layer's node.
	 */
	fun layerNode(
		source: ArtSource,
		key: String,
		label: String,
		detail: SourcesDetail,
		listed: Boolean = true,
		emptied: Boolean = false,
		replaced: Boolean = false,
		ignored: Boolean = false,
	): SourcesNode {
		val sourceId = source.id
		val bound = tilesByBinding[sourceId to key].orEmpty()
		val stable = bound.any { tile -> tile.source?.stableKey == true }
		val status =
			when {
				!listed && replaced -> SourcesStatus.SourceReplaced

				!listed -> SourcesStatus.NeedsReview

				// The ignore mark means nothing for a bound layer, so a bound row reads bound whatever it says.
				bound.isEmpty() && ignored -> SourcesStatus.Ignored

				bound.isEmpty() -> SourcesStatus.Unbound

				emptied -> SourcesStatus.Emptied

				stable -> SourcesStatus.Bound

				else -> SourcesStatus.BoundByName
			}
		val suggestion =
			if (status.isReview) {
				suggestionsFor(sourceId, key).firstNotNullOfOrNull { match ->
					val candidate = source.layers.firstOrNull { layer -> layer.key == match.key && layer.present && !layer.empty }
					val boundToCandidate = tilesByBinding[sourceId to match.key].orEmpty()

					when {
						candidate == null -> null
						boundToCandidate.any { tile -> !puppet.tileCarriesNoRigWork(tile.id) } -> null
						else -> LayerSuggestion(match.key, candidate.name, match.score, boundToCandidate.map { tile -> tile.id })
					}
				}
			} else {
				null
			}

		return SourcesNode(
			id = sourcesLayerRowId(sourceId, key),
			label = label,
			detail = detail,
			kind = SourcesNodeKind.Layer(relinkTargetRef(bound, sourceId, key)),
			status = status,
			children = bound.map { tile -> tileNode(tile.id) },
			suggestion = suggestion,
			drawableIds = bound.flatMap { tile -> drawableIdsByTile[tile.id].orEmpty() },
			tileIds = bound.map { tile -> tile.id },
		)
	}

	val sourceNodes =
		puppet.sources.map { source ->
			val inventoryKeys = source.layers.mapTo(HashSet()) { layer -> layer.key }
			// Suffix duplicate keys (possible only from broken or foreign files) so list keys stay unique.
			val rowCountByKey = HashMap<String, Int>()
			val inventoryRows =
				source.layers.mapNotNull { layer ->
					// Keep missing layers only while a tile binds them for review.
					if (!layer.present && !tilesByBinding.containsKey(source.id to layer.key)) {
						return@mapNotNull null
					}

					val detail =
						if (layerPositionsFromWorldAxes) {
							// The inventory sits on the document canvas (canvas x, y down), and world z is the
							// negated canvas y, so the corner converts through the origin like any position.
							SourcesDetail.LayerOnAxes(layer.width, layer.height, puppet.originRelativeX(layer.left.toFloat()), puppet.originRelativeZ(-layer.top.toFloat()))
						} else {
							SourcesDetail.Layer(layer.width, layer.height, layer.left - source.offsetX, layer.top + source.offsetZ)
						}
					val node =
						layerNode(
							source,
							layer.key,
							layer.name,
							detail,
							listed = layer.present,
							emptied = layer.empty,
							replaced = layer.replaced,
							ignored = layer.ignored,
						)
					val ordinal = (rowCountByKey[layer.key] ?: 0) + 1
					rowCountByKey[layer.key] = ordinal

					if (ordinal == 1) {
						node
					} else {
						node.copy(id = "${node.id}~$ordinal", status = SourcesStatus.Unbound, children = emptyList(), suggestion = null, drawableIds = emptyList(), tileIds = emptyList())
					}
				}
			// Include tiles bound under keys absent from this source's inventory so no binding is hidden.
			val strayRows =
				tilesByBinding.keys
					.filter { (sourceId, key) -> sourceId == source.id && key !in inventoryKeys }
					.sortedBy { (_, key) -> key }
					.map { (_, key) -> layerNode(source, key, key.removePrefix("name:"), SourcesDetail.None, listed = false) }
			SourcesNode(
				id = "source:${source.id.raw}",
				label = source.name,
				detail = SourcesDetail.Source(source.format, source.layers.size, hasPath = source.path != null),
				kind = SourcesNodeKind.Source(source.id),
				status =
					when (presenceOf(source)) {
						SourcePresence.Present -> SourcesStatus.Present
						SourcePresence.Missing -> SourcesStatus.Missing
						SourcePresence.Unknown -> SourcesStatus.Unknown
					},
				children = inventoryRows + strayRows,
			)
		}
	// The trailing group holds every tile no file row lists: the ones bound to no layer, and the ones bound to a
	// file the document does not list, which would otherwise appear nowhere (UMA §3.6).
	val unboundTiles = puppet.atlas.tiles.filter { tile -> tile.source == null || tile.source!!.sourceId !in listedSourceIds }

	if (unboundTiles.isEmpty()) {
		return sourceNodes
	}

	return sourceNodes +
		SourcesNode(
			id = SOURCES_UNBOUND_GROUP_ID,
			label = unboundGroupLabel,
			detail = SourcesDetail.None,
			kind = SourcesNodeKind.UnboundGroup,
			status = SourcesStatus.None,
			children = unboundTiles.map { tile -> tileNode(tile.id) },
		)
}

/**
 * Filters the Sources tree by [filters] and [query], keeping ancestors of matching rows for context.
 *
 * @param List<SourcesNode>  nodes   The top-level rows.
 * @param String             query   Name search; blank matches everything.
 * @param Set<SourcesFilter> filters Enabled row kinds.
 * @return List<SourcesNode> The surviving rows.
 */
internal fun filterSourcesTree(nodes: List<SourcesNode>, query: String, filters: Set<SourcesFilter>): List<SourcesNode> {
	val trimmed = query.trim()
	val unfiltered = filters.size == SourcesFilter.entries.size

	/**
	 * Tells whether a node satisfies any of the active status filters.
	 *
	 * @param SourcesNode node The node to test.
	 * @return Boolean True when it does, or when no filter narrows the tree.
	 */
	fun matchesFilter(node: SourcesNode): Boolean =
		unfiltered ||
			filters.any { filter ->
				when (filter) {
					SourcesFilter.Bound -> node.status == SourcesStatus.Bound || node.status == SourcesStatus.BoundByName
					SourcesFilter.Unbound -> node.status == SourcesStatus.Unbound || node.status == SourcesStatus.Ignored || node.kind == SourcesNodeKind.UnboundGroup
					SourcesFilter.Missing -> node.kind is SourcesNodeKind.Source && node.status == SourcesStatus.Missing
					SourcesFilter.NeedsReview -> node.status.isReview
				}
			}

	/**
	 * Prunes a node to what the filters and the search text keep.
	 *
	 * @param SourcesNode node           The node to prune.
	 * @param Boolean     satisfiedAbove Whether an ancestor already satisfied the filters.
	 * @return SourcesNode? The node with its surviving children, or null when nothing under it is kept.
	 */
	fun prune(node: SourcesNode, satisfiedAbove: Boolean): SourcesNode? {
		val satisfied = satisfiedAbove || matchesFilter(node)
		val children = node.children.mapNotNull { child -> prune(child, satisfied) }
		val labelMatches = trimmed.isEmpty() || node.label.contains(trimmed, ignoreCase = true)

		return when {
			children.isNotEmpty() -> node.copy(children = children)
			satisfied && labelMatches -> node
			else -> null
		}
	}

	return nodes.mapNotNull { node -> prune(node, satisfiedAbove = false) }
}