package org.umamo.format

/**
 * Common supertype for each codec's probed version type, returned by [FormatCodec.getVersion].
 *
 * Distinct from the serialized CMO3 enum `org.umamo.format.cmo3.model.gen.FormatVersion`.
 */
public interface FormatVersion {
	/** Short human-readable token naming the version (e.g. "cmo3 / Cubism 4.x"). */
	public val label: String

	/**
	 * A human-readable support summary for this version.
	 *
	 * @return String The summary sentence.
	 */
	public fun describe(): String
}