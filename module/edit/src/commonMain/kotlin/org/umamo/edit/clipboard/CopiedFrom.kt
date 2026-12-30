package org.umamo.edit.clipboard

import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel

/**
 * Origin document of copied objects relative to the paste target, determining how copied ids are resolved.
 */
sealed interface CopiedFrom {
	/** Same document; copied ids refer to the original objects. */
	data object ThisDocument : CopiedFrom

	/**
	 * A different document; object ids are unrelated except for parameters, whose ids carry meaning across puppets.
	 *
	 * @property PuppetModel        opened              Target document as opened.  Pasted objects avoid its ids (even
	 *                                                  deleted ones) so export patching does not overwrite existing entries.
	 * @property Map                art                 Pixel metadata for each copied tile, keyed by its source id.
	 * @property Set<ParameterId>   claimedParameterIds Parameter ids already reserved by the session and unavailable for
	 *                                                  newly generated parameters.
	 * @property MatchingParameters matchingParameters  How to handle parameters that exist in both documents.
	 */
	class AnotherDocument(
		val opened: PuppetModel,
		val art: Map<AtlasTileId, CopiedTile> = emptyMap(),
		val claimedParameterIds: Set<ParameterId> = emptySet(),
		val matchingParameters: MatchingParameters = MatchingParameters.UseDocuments,
	) : CopiedFrom
}

/**
 * Pixel metadata for a tile copied from another document.
 *
 * @property AtlasTileId pastedId    Content-derived tile id assigned on import; matches an existing tile only if
 *                                   identical art was already pasted.
 * @property String      contentHash Hash of the tile pixels, matching [ArtSourceLayer.contentHash].
 */
class CopiedTile(
	val pastedId: AtlasTileId,
	val contentHash: String,
)

/**
 * Policy for parameters present in both the source and target documents during a cross-document paste.
 *
 * @property String choiceKey Key stored by the Matching Parameters option strip.
 */
enum class MatchingParameters(val choiceKey: String) {
	/** Bind pasted objects to the target document's existing parameter. */
	UseDocuments("useDocuments"),

	/** Import the copied parameter under a new id and name, and bind pasted objects to it. */
	AddAsNew("addAsNew"),
}