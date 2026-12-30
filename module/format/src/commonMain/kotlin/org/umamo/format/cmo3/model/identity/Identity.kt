package org.umamo.format.cmo3.model.identity

/**
 * Entity reference UUID with a debug note.  Each typed `*Guid` tag carries `uuid` and `note`
 * attributes; [kind] stores the concrete tag name.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Serializer mechanics</a>
 */
public class Guid(public val kind: String) {
	/** The UUID string, e.g. "e9fe6eff-953b-4ce2-be7c-4a7c3913686b". */
	public var uuid: String = ""

	/** The editor's debug note, e.g. "Root Parameter Group" or "(no debug info)". */
	public var note: String = ""
}

/**
 * String-keyed entity id.  Each `*Id` tag carries an `idstr` attribute; [kind] stores the
 * concrete tag name.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Serializer mechanics</a>
 */
public class Id(public val kind: String) {
	/** The id string, e.g. "filter0" or "ilf_outputLayerData". */
	public var idstr: String = ""
}