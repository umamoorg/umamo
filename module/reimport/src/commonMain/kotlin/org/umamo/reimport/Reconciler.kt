package org.umamo.reimport

import org.umamo.format.art.LayerRaster
import org.umamo.format.art.SourceArt
import org.umamo.format.art.SourceLayerKind
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.SourceLayerRef

/**
 * Reconciles existing rig bindings (the model's per-tile [SourceLayerRef]s) against freshly read
 * source art.
 *
 * Re-import never destroys rig work: matched layers update in place, added layers become new bound
 * tiles, and removed or renamed layers are flagged for review.  [ArtworkReloadPlanner] applies the
 * matched and added halves of the returned [ReconcileReport].
 */
interface Reconciler {
	/**
	 * Classifies each binding against a new read of the artwork.
	 *
	 * @param List<SourceLayerRef> bindings The rig's source-layer bindings.
	 * @param SourceArt            newArt   The artwork as just read.
	 * @return ReconcileReport What matched, what was added, and what needs review.
	 */
	fun reconcile(bindings: List<SourceLayerRef>, newArt: SourceArt): ReconcileReport
}

/**
 * Result of a reconcile pass, holding every binding's outcome plus a convenience view of the items a
 * human must adjudicate before anything is applied.
 */
data class ReconcileReport(
	val results: List<ReconcileResult>,
) {
	/** Items that must not be auto-applied - removed/renamed/fuzzy-matched layers. */
	val needsReview: List<ReconcileResult.NeedsReview>
		get() = results.filterIsInstance<ReconcileResult.NeedsReview>()
}

/**
 * Matches bindings by exact raster layer key: matching keys stay matched, unbound raster layers are
 * added, and missing keys need review.  Fuzzy matching for weak keys runs separately via
 * [InventoryLayerMatcher] and [suggestionsFor].
 *
 * Non-raster layers (folders, text, adjustment layers) are skipped because they never become tiles.
 */
object KeyReconciler : Reconciler {
	/**
	 * Classifies [bindings] against [newArt].
	 *
	 * @param List<SourceLayerRef> bindings The bindings of every tile bound to the re-read file.
	 * @param SourceArt            newArt   The file as just read.
	 * @return ReconcileReport One result per binding, then one per added layer, in the art's order.
	 */
	override fun reconcile(bindings: List<SourceLayerRef>, newArt: SourceArt): ReconcileReport {
		val rasterKeys = LinkedHashSet<String>()

		for (layer in newArt.layers.sortedBy { candidate -> candidate.order }) {
			if (layer.kind == SourceLayerKind.Raster) {
				rasterKeys.add(layer.id.raw)
			}
		}

		val boundKeys = bindings.mapTo(HashSet()) { binding -> binding.layerKey }
		val results = ArrayList<ReconcileResult>(bindings.size + rasterKeys.size)

		for (binding in bindings) {
			if (binding.layerKey in rasterKeys) {
				results.add(ReconcileResult.Matched(binding, binding.layerKey))
			} else {
				results.add(ReconcileResult.NeedsReview(binding, ReviewReason.LayerMissing))
			}
		}

		for (key in rasterKeys) {
			if (key !in boundKeys) {
				results.add(ReconcileResult.Added(key))
			}
		}

		return ReconcileReport(results)
	}
}

/**
 * One layer a missing layer's binding could move to: its inventory row and, when the file could be
 * read, its pixels on demand.
 *
 * @property ArtSourceLayer row    The candidate as the inventory records it.
 * @property Function       raster Its pixels, decoded on first use; null when they cannot be read.
 */
class MatchCandidate(
	val row: ArtSourceLayer,
	val raster: () -> LayerRaster?,
)

/**
 * How one candidate scored on each signal, kept beside the score so a person can see why.
 *
 * @property Float   name      Name similarity, 0..1.
 * @property Float   path      Folder-path agreement, 0..1.
 * @property Float?  bounds    Canvas overlap of the two rectangles, 0..1, or null when either has no known extent.
 * @property Float?  size      The smaller area over the larger, 0..1, or null when either has no known extent.
 * @property Float?  pixels    Pixel similarity, 0..1, or null when either side's pixels were not read.
 * @property Boolean hashEqual Whether both rows carry a content hash and they agree - the same pixels.
 */
data class MatchSignals(
	val name: Float,
	val path: Float,
	val bounds: Float?,
	val size: Float?,
	val pixels: Float?,
	val hashEqual: Boolean,
)

/**
 * One ranked candidate for a missing layer.
 *
 * @property String       key     The candidate's layer key.
 * @property Float        score   The combined confidence, 0..1.
 * @property MatchSignals signals The per-signal scores behind it.
 */
data class LayerMatch(
	val key: String,
	val score: Float,
	val signals: MatchSignals,
)

/**
 * Ranks unbound layers against a missing binding.  Returns scores so callers can threshold or
 * present candidates for manual override.
 */
fun interface LayerMatcher {
	/**
	 * Ranks [candidates] for [missing], best first.
	 *
	 * @param ArtSourceLayer       missing       The lost layer as the inventory recorded it.
	 * @param LayerRaster?         missingRaster The pixels the document holds for it, or null.
	 * @param List<MatchCandidate> candidates    The layers it could move to.
	 * @return List<LayerMatch> Every candidate with its score, best first; empty when there are none.
	 */
	fun rank(missing: ArtSourceLayer, missingRaster: LayerRaster?, candidates: List<MatchCandidate>): List<LayerMatch>
}