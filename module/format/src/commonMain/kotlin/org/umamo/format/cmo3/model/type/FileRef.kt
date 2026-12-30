package org.umamo.format.cmo3.model.type

/**
 * A `<file>` element, written in two shapes under the same tag:
 * - `<file path="entry.png"/>` for an embedded CAFF entry ([archivePath]).
 * - `<file>C:\path\to.psd</file>` for a filesystem path ([textPath]).
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §1 Container / §3 Payload</a>
 */
public class FileRef {
	/** Set when the file is an embedded archive entry (the `path` attribute). */
	public var archivePath: String? = null

	/** Set when the file is a plain filesystem path stored as element text. */
	public var textPath: String? = null
}