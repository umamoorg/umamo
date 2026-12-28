package org.umamo.edit.clipboard

import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel

/**
 * The document copied objects are from, seen from the one they are pasted into.  It decides what an id in the copy means.
 */
sealed interface CopiedFrom {
	/** The same document, where an id still names the object it named when it was copied. */
	data object ThisDocument : CopiedFrom

	/**
	 * Another document, where the same id says nothing: that one's Warp_001 is not this one's.  Only a parameter is still
	 * told by its id, since ParamAngleX means the same in every puppet.
	 *
	 * @property PuppetModel        opened              The document pasted into, as it was opened.  No pasted object takes
	 *   the id of one it held, deleted since or not, because an export patches the opened file by id and would write the
	 *   pasted object over the old one.
	 * @property Set<ParameterId>   claimedParameterIds The ids a parameter that needs a new one must not be given: the
	 *   session's own claimedParameterIds.
	 * @property MatchingParameters matchingParameters  What happens with a parameter both documents have.
	 */
	class AnotherDocument(
		val opened: PuppetModel,
		val claimedParameterIds: Set<ParameterId> = emptySet(),
		val matchingParameters: MatchingParameters = MatchingParameters.UseDocuments,
	) : CopiedFrom
}

/** What a paste from another document does with a parameter both documents have. */
enum class MatchingParameters {
	/** The pasted objects are keyed on this document's parameter. */
	UseDocuments,

	/** The copied parameter is added as well, under a new id and name, and the pasted objects are keyed on that. */
	AddAsNew,
}