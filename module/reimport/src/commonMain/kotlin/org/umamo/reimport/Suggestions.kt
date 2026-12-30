package org.umamo.reimport

import org.umamo.format.art.LayerRaster
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel

/*
 * Proposed relinks for bindings whose source layer no longer resolves.  The inventory retains a lost
 * layer's row (marked not present) while a tile binds it, so matching and the Sources space keep its
 * name, bounds, and hash; once nothing binds it, the row is dropped on the next refresh.
 */

/**
 * Builds the inventory recorded by a refresh: [fresh] plus every [previous] row missing from [fresh]
 * that a tile still binds, marked not present and flagged with [ArtSourceLayer.replaced].  Rows in
 * [untouchedKeys] keep their previous state so the next reload still sees unapplied changes; erased
 * rows keep their last non-empty canvas frame; fresh rows carry over [ArtSourceLayer.ignored].
 *
 * @param List<ArtSourceLayer> previous          The inventory as the document held it.
 * @param List<ArtSourceLayer> fresh             The inventory of the art as just read.
 * @param Set<String>          boundKeys         The keys the tiles bound to this file carry after the plan.
 * @param Set<String>          untouchedKeys     The bound keys whose tiles the plan did not update.
 * @param Boolean              lostByReplacement Whether the rows lost in this refresh were lost to a Replace Artwork.
 * @return List<ArtSourceLayer> The rows to record, fresh ones first, then retained lost ones.
 */
fun inventoryWithMissing(
	previous: List<ArtSourceLayer>,
	fresh: List<ArtSourceLayer>,
	boundKeys: Set<String>,
	untouchedKeys: Set<String> = emptySet(),
	lostByReplacement: Boolean = false,
): List<ArtSourceLayer> {
	val previousByKey = previous.associateBy { row -> row.key }
	val freshKeys = fresh.mapTo(HashSet()) { row -> row.key }
	val refreshed =
		fresh.map { row ->
			val previousRow = previousByKey[row.key]
			val carried = if (previousRow?.ignored == true) row.copy(ignored = true) else row

			when {
				row.key in untouchedKeys && previousRow != null && previousRow.present -> {
					previousRow
				}

				// The previous row already holds the last frame with art when it was itself erased.
				row.empty && previousRow != null -> {
					carried.copy(left = previousRow.left, top = previousRow.top, width = previousRow.width, height = previousRow.height)
				}

				else -> {
					carried
				}
			}
		}
	val lost =
		previous
			.filter { row -> row.key !in freshKeys && row.key in boundKeys }
			.map { row -> if (row.present) row.copy(present = false, replaced = lostByReplacement) else row }

	return refreshed + lost
}

/**
 * Returns the inventory row used to score a lost binding, synthesizing one from [tile]'s name and
 * size when the inventory never listed it (for example, a CMO3 import stray).
 *
 * @param ArtSourceLayer? row  The inventory's row for the key, or null.
 * @param AtlasTile       tile The tile bound to it.
 * @return ArtSourceLayer The row to score with.
 */
private fun missingRowFor(row: ArtSourceLayer?, tile: AtlasTile): ArtSourceLayer =
	row ?: ArtSourceLayer(tile.source?.layerKey ?: tile.id.raw, tile.name, "", 0, 0, 0, 0, visible = true, present = false)

/**
 * Returns the best unbound, non-empty, non-ignored candidate for each binding to [sourceId] that is
 * missing from its inventory or erased, keyed by the lost layer's key.  Bound layers are excluded
 * because the model alone cannot distinguish a freshly minted drawable from an untouched one.
 *
 * @param PuppetModel  model             The document's model.
 * @param ArtSourceId  sourceId          The file whose lost layers are scored.
 * @param Function     missingRasterOf   The document's pixels for a tile, or null when unread.
 * @param Function     candidateRasterOf The pixels of a present layer by key, or null when unread.
 * @param LayerMatcher matcher           The matcher to rank with.
 * @return Map<String, LayerMatch> Each lost binding's best match by its key; one with no candidate is absent.
 */
fun suggestionsFor(
	model: PuppetModel,
	sourceId: ArtSourceId,
	missingRasterOf: (AtlasTileId) -> LayerRaster? = { null },
	candidateRasterOf: (String) -> LayerRaster? = { null },
	matcher: LayerMatcher = InventoryLayerMatcher,
): Map<String, LayerMatch> {
	val source = model.sources.firstOrNull { candidate -> candidate.id == sourceId } ?: return emptyMap()
	val boundTiles = model.atlas.tiles.filter { tile -> tile.source?.sourceId == sourceId }
	val tileByKey = HashMap<String, AtlasTileId>()

	for (tile in boundTiles) {
		val key = tile.source?.layerKey ?: continue
		tileByKey.putIfAbsent(key, tile.id)
	}

	val candidates =
		source.layers
			.filter { row -> row.present && !row.empty && !row.ignored && row.key !in tileByKey && row.width > 0 && row.height > 0 }
			.map { row -> MatchCandidate(row) { candidateRasterOf(row.key) } }

	if (candidates.isEmpty()) {
		return emptyMap()
	}

	val rowByKey = source.layers.associateBy { row -> row.key }
	val suggestions = LinkedHashMap<String, LayerMatch>()

	for (tile in boundTiles) {
		val key = tile.source?.layerKey ?: continue

		if (key in suggestions || tileByKey[key] != tile.id) {
			continue
		}

		val row = rowByKey[key]

		if (row != null && row.present && !row.empty) {
			continue
		}

		val best = matcher.rank(missingRowFor(row, tile), missingRasterOf(tile.id), candidates).firstOrNull() ?: continue
		suggestions[key] = best
	}

	return suggestions
}

/**
 * Scores [sourceId]'s unresolved bindings against a freshly read [inventory], without mutating [model].
 *
 * @param PuppetModel          model             The model as it stands.
 * @param ArtSourceId          sourceId          The file.
 * @param List<ArtSourceLayer> inventory         The inventory of the file as just read.
 * @param Function             missingRasterOf   The document's pixels for a tile, or null when unread.
 * @param Function             candidateRasterOf The pixels of a present layer by key, or null when unread.
 * @param LayerMatcher         matcher           The matcher to rank with.
 * @return Map<String, LayerMatch> Each unresolved binding's best match by its key; one with no candidate is absent.
 */
fun suggestionsAgainstRead(
	model: PuppetModel,
	sourceId: ArtSourceId,
	inventory: List<ArtSourceLayer>,
	missingRasterOf: (AtlasTileId) -> LayerRaster? = { null },
	candidateRasterOf: (String) -> LayerRaster? = { null },
	matcher: LayerMatcher = InventoryLayerMatcher,
): Map<String, LayerMatch> {
	val source = model.sources.firstOrNull { candidate -> candidate.id == sourceId } ?: return emptyMap()
	val boundKeys = model.atlas.tiles.filter { tile -> tile.source?.sourceId == sourceId }.mapNotNullTo(HashSet()) { tile -> tile.source?.layerKey }
	// Every bound row keeps its previous state, since scoring carries no change into a tile.
	val refreshed = source.copy(layers = inventoryWithMissing(source.layers, inventory, boundKeys, untouchedKeys = boundKeys))
	val scoringModel = model.copy(sources = model.sources.map { candidate -> if (candidate.id == sourceId) refreshed else candidate })

	return suggestionsFor(scoringModel, sourceId, missingRasterOf, candidateRasterOf, matcher)
}

/**
 * Selects matches from [suggestions] scoring at or above [threshold], highest score first, claiming
 * each candidate at most once.
 *
 * @param Map<String, LayerMatch> suggestions The best candidate per lost key.
 * @param Float                   threshold   The confidence bar, 0..1, inclusive.
 * @return Map<String, String> The candidate key each accepted lost key moves to, most confident first.
 */
fun confidentMatches(suggestions: Map<String, LayerMatch>, threshold: Float): Map<String, String> {
	val takenCandidates = HashSet<String>()
	val accepted = LinkedHashMap<String, String>()

	for ((lostKey, match) in suggestions.entries.sortedByDescending { (_, match) -> match.score }) {
		if (match.score < threshold || !takenCandidates.add(match.key)) {
			continue
		}

		accepted[lostKey] = match.key
	}

	return accepted
}

/**
 * Returns tiles bound to [candidateKey] on [sourceId] (excluding [except]) that carry no rig work
 * and can be retired when a lost layer rebinds to [candidateKey].
 *
 * @param PuppetModel      model        The model the rebinding applies to.
 * @param ArtSourceId      sourceId     The file.
 * @param String           candidateKey The layer being claimed.
 * @param Set<AtlasTileId> except       The tiles doing the claiming.
 * @return List<AtlasTileId> The tiles to retire, in atlas order.
 */
fun retirableTiles(model: PuppetModel, sourceId: ArtSourceId, candidateKey: String, except: Set<AtlasTileId>): List<AtlasTileId> =
	model.atlas.tiles
		.filter { tile -> tile.id !in except && tile.source?.sourceId == sourceId && tile.source?.layerKey == candidateKey }
		.filter { tile -> model.tileCarriesNoRigWork(tile.id) }
		.map { tile -> tile.id }