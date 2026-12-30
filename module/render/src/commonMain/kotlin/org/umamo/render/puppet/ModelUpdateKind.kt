package org.umamo.render.puppet

/**
 * Classifies how a pushed model relates to the previously held one so consumers know what state survives.
 */
enum class ModelUpdateKind {
	/** Only drawable mesh positions changed; consumers can keep state that does not read positions. */
	PositionsOnly,

	/** Anything else changed, or no prior pose exists yet; rebuild fully. */
	Structural,
}