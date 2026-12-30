package org.umamo.ui.workspace.spaces.sources

import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.layerKeyLooksStable

/**
 * One artwork file's rows in the relink list: the file as a heading, the layers beneath it.
 *
 * @property ArtSource source The file.
 * @property List      layers The layers to list under it, in inventory order.
 */
internal class RelinkGroup(
	val source: ArtSource,
	val layers: List<ArtSourceLayer>,
)

/**
 * Filters and groups [sources] for the relink picker.  A blank query keeps everything; otherwise a
 * file matches whole by name, or keeps only its matching layers.  Files with no remaining layers drop out.
 *
 * @param List<ArtSource> sources The document's artwork files.
 * @param String          query   The search text, matched case-insensitively after trimming.
 * @return List<RelinkGroup> The matching files and layers in document order.
 */
internal fun relinkGroups(sources: List<ArtSource>, query: String): List<RelinkGroup> {
	val trimmed = query.trim()

	return sources.mapNotNull { source ->
		// A row the file lost is kept for the review, never offered as a target; a layer erased to nothing
		// has no art to give; an ignored layer is kept out of the rig until its row says otherwise.
		val present = source.layers.filter { layer -> layer.present && !layer.empty && !layer.ignored }
		val layers =
			if (trimmed.isEmpty() || source.name.contains(trimmed, ignoreCase = true)) {
				present
			} else {
				present.filter { layer -> layer.name.contains(trimmed, ignoreCase = true) }
			}
		if (layers.isEmpty()) null else RelinkGroup(source, layers)
	}
}

/**
 * Constructs a [SourceLayerRef] for [layerKey] in [sourceId], inheriting key stability from any
 * existing bound tile in [tiles] and falling back to [layerKeyLooksStable].
 *
 * @param List<AtlasTile> tiles    Tiles whose bindings inform key stability.
 * @param ArtSourceId     sourceId The file the layer belongs to.
 * @param String          layerKey The reader's key for the layer.
 * @return SourceLayerRef The binding, marked stable or name-based.
 */
internal fun relinkTargetRef(tiles: List<AtlasTile>, sourceId: ArtSourceId, layerKey: String): SourceLayerRef {
	val bound =
		tiles
			.mapNotNull { tile -> tile.source }
			.filter { ref -> ref.sourceId == sourceId && ref.layerKey == layerKey }
	val stable = if (bound.isEmpty()) layerKeyLooksStable(layerKey) else bound.any { ref -> ref.stableKey }

	return SourceLayerRef(sourceId, layerKey, stableKey = stable)
}