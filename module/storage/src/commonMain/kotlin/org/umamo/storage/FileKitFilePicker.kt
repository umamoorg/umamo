package org.umamo.storage

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import io.github.vinceglb.filekit.dialogs.openFileSaver

/**
 * [FilePicker] implementation backed by FileKit's native dialogs on desktop and Android.
 * Call `FileKit.init` once at startup before invoking this picker.
 */
class FileKitFilePicker : FilePicker {
	override suspend fun openFile(extensions: List<String>): PlatformFile? =
		FileKit.openFilePicker(type = fileKitType(extensions))

	override suspend fun saveFile(suggestedName: String, extension: String): PlatformFile? =
		// `defaultExtension` appends the hint to the saved name; the `extension` parameter is deprecated.
		FileKit.openFileSaver(suggestedName = suggestedName, defaultExtension = extension)

	/**
	 * Maps an extension allow-list to a FileKit filter.  An empty list selects "any file" because an
	 * empty filter would allow nothing.
	 *
	 * @param List<String> extensions Allowed extensions without the dot; empty = any.
	 * @return FileKitType The matching FileKit type filter.
	 */
	private fun fileKitType(extensions: List<String>): FileKitType =
		if (extensions.isEmpty()) {
			FileKitType.File()
		} else {
			FileKitType.File(extensions)
		}
}