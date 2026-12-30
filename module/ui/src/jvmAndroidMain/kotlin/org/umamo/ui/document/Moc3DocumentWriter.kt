package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.write
import okio.FileSystem
import okio.Path.Companion.toPath
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.storage.UmamoLog

/*
 * Writes an exported MOC3 bundle to disk and returns retained import sidecars.
 *
 * Companion files are written beside the picked `.moc3` using the bundle's manifest-relative names.
 * Android SAF `content://` handles have no resolvable parent directory, so only the `.moc3` itself
 * can be written there.
 */

/**
 * Returns the relative bundle file names that already exist beside [destination], in bundle order.
 *
 * Drives the pre-export overwrite warning because the native save dialog only confirms replacing
 * the picked `.moc3`, not sibling files or case-colliding names.  Returns empty on handles with
 * no resolvable parent directory (Android SAF).
 *
 * @param PlatformFile destination The picked `.moc3` handle.
 * @param Bundle       bundle      The family to be written.
 * @return List Existing relative names, in bundle order.
 */
fun existingBundleFiles(destination: PlatformFile, bundle: Moc3Sidecars.Bundle): List<String> {
	val directory = runCatching { destination.absolutePath().toPath().parent }.getOrNull() ?: return emptyList()

	return bundle.files
		.map { file -> file.name }
		.filter { name -> FileSystem.SYSTEM.exists(directory / name) }
}

/**
 * Writes every file of [bundle] beside [destination].
 *
 * Writes the `.moc3` through the picker's handle (required on sandboxed platforms) and resolves
 * sibling files against its parent directory, creating subdirectories as needed.
 *
 * @param PlatformFile destination The picked `.moc3` handle.
 * @param Bundle       bundle      The family to write.
 * @return Int The number of files written, including the `.moc3`.
 */
suspend fun writeMoc3Bundle(destination: PlatformFile, bundle: Moc3Sidecars.Bundle): Int {
	// Match by bundle.mocFileName so a picked extension with different casing still finds the moc.
	val mocFile = bundle.files.first { file -> file.name == bundle.mocFileName }
	destination.write(mocFile.bytes)

	val directory = runCatching { destination.absolutePath().toPath().parent }.getOrNull()

	if (directory == null) {
		// Log partial writes loudly because a lone .moc3 cannot load on its own.
		UmamoLog.error("exported ${destination.absolutePath()} alone: its directory is not writable from here")

		return 1
	}

	var written = 1

	for (file in bundle.files) {
		if (file === mocFile) {
			continue
		}

		val target = directory / file.name
		runCatching {
			target.parent?.let { parent -> FileSystem.SYSTEM.createDirectories(parent) }
			FileSystem.SYSTEM.write(target) { write(file.bytes) }
			written++
		}.onFailure { failure ->
			UmamoLog.error("could not write ${file.name} beside the exported moc", failure)
		}
	}

	return written
}

/**
 * Returns the pass-through sidecars retained by [document], preserving their manifest classification.
 *
 * @param Moc3Document? document The imported document, or null for a non-MOC3 origin.
 * @return List The sidecars to re-emit, or empty if none.
 */
fun passThroughSidecars(document: Moc3Document?): List<Moc3Sidecars.PassThroughSidecar> =
	document?.sidecars.orEmpty()