package org.umamo.ui.document

/**
 * Why a file failed to open in the editor.  A stable reason the shell maps to a localized message -
 * the document layer never carries display text.
 */
enum class DocumentOpenError {
	/** The file could not be read at all (missing, unreadable, permission revoked). */
	ReadFailed,

	/** The contents match no format Umamo recognizes. */
	Unrecognized,

	/** A recognized format the editor shell cannot open as a document (a JSON sidecar on its own). */
	NotOpenable,

	/** A recognized format whose contents failed to parse or import. */
	ParseFailed,

	/** A `.moc3` whose required model3.json manifest was not found next to it (or failed to parse). */
	MissingManifest,

	/** A `.moc3` whose model3.json references a texture that is missing or unreadable. */
	MissingTexture,

	/** An artwork file with no raster layer containing pixels above the alpha threshold. */
	NoArtLayers,

	/** A `.uma` whose container version is newer than this build supports. */
	NewerFormat,
}

/**
 * Payload of the `document.openFailed` command so the shell can alert the user.  Lives in commonMain so the
 * command handler works on every platform.
 *
 * @property DocumentOpenError error       The failure reason.
 * @property String            displayName The file's display name, the alert message's format argument.
 */
class DocumentOpenFailure(
	val error: DocumentOpenError,
	val displayName: String,
)