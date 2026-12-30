package org.umamo.storage

import io.github.vinceglb.filekit.PlatformFile

/**
 * Native open/save file dialog contract backed by FileKit ([FileKitFilePicker]).
 * Returns [PlatformFile] because Android SAF returns `content://` URIs that have no filesystem path.
 */
interface FilePicker {
	/**
	 * Prompts the user to choose an existing file to open.
	 *
	 * @param List<String> extensions Allowed extensions without the dot (e.g. `["cmo3", "psd"]`); empty = any.
	 * @return PlatformFile? The chosen file, or null if cancelled.
	 */
	suspend fun openFile(extensions: List<String>): PlatformFile?

	/**
	 * Prompts the user to choose a destination to save to.
	 *
	 * @param String suggestedName Pre-filled file name without extension (e.g. "MyModel").
	 * @param String extension     Target extension without the dot (e.g. "cmo3").
	 * @return PlatformFile? The chosen destination, or null if cancelled.
	 */
	suspend fun saveFile(suggestedName: String, extension: String): PlatformFile?
}