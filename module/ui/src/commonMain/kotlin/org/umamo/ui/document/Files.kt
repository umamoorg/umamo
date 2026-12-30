package org.umamo.ui.document

/** The longest extension a source file plausibly carries (`.webp`, `.jpeg`, `.tiff`, `.clip`). */
private const val MAXIMUM_EXTENSION_LENGTH = 5

/**
 * Returns the display name for a stored path or URI string without touching the filesystem.  For Android
 * SAF `content://` URIs, returns the trailing segment.
 *
 * @param String path The stored path or URI string.
 * @return String The trailing segment, handling both `/` and `\`.
 */
fun fileDisplayName(path: String): String = path.substringAfterLast('/').substringAfterLast('\\')

/**
 * Reports whether [path] is a filesystem path that can be probed, read, and watched, rather than a
 * platform URI such as an Android SAF `content://` handle.
 *
 * @param String path The stored path or uri string.
 * @return Boolean True for a file-system path, false for a uri.
 */
fun isFileSystemPath(path: String): Boolean = !path.contains("://")

/**
 * Returns [displayName] without its trailing file extension, for seeding Save As and export dialogs
 * (FileKit appends the destination extension).
 *
 * @param String displayName The document's file name.
 * @return String The name without its extension.
 */
fun saveSuggestedName(displayName: String): String {
	val dot = displayName.lastIndexOf('.')
	val extension = if (dot > 0) displayName.substring(dot + 1) else ""

	// Only a short alphanumeric tail is an extension, so a name with a dot in it (`v1.2 sketch`) is left alone.
	return if (extension.length in 1..MAXIMUM_EXTENSION_LENGTH && extension.all { character -> character.isLetterOrDigit() }) {
		displayName.substring(0, dot)
	} else {
		displayName
	}
}