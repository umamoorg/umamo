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
 * sibling files against its parent directory, creating subdirectories as needed.  A sibling that cannot be
 * written does not stop the others; a `.moc3` that cannot be written throws.
 *
 * @param PlatformFile destination The picked `.moc3` handle.
 * @param Bundle       bundle      The family to write.
 * @return List The relative names of the siblings that were not written, in bundle order; empty when the
 *              whole family landed.
 */
suspend fun writeMoc3Bundle(destination: PlatformFile, bundle: Moc3Sidecars.Bundle): List<String> {
	// Match by bundle.mocFileName so a picked extension with different casing still finds the moc.
	val mocFile = bundle.files.first { file -> file.name == bundle.mocFileName }
	destination.write(mocFile.bytes)

	val siblings = bundle.files.filter { file -> file !== mocFile }
	val directory = runCatching { destination.absolutePath().toPath().parent }.getOrNull()

	if (directory == null) {
		UmamoLog.error("exported ${destination.absolutePath()} alone: its directory is not writable from here")

		return siblings.map { file -> file.name }
	}

	val unwritten = ArrayList<String>()

	for (file in siblings) {
		val target = directory / file.name
		runCatching {
			target.parent?.let { parent -> FileSystem.SYSTEM.createDirectories(parent) }
			FileSystem.SYSTEM.write(target) { write(file.bytes) }
		}.onFailure { failure ->
			UmamoLog.error("could not write ${file.name} beside the exported moc", failure)
			unwritten.add(file.name)
		}
	}

	return unwritten
}

/**
 * Returns the pass-through sidecars retained by [document], preserving their manifest classification.
 *
 * @param Moc3Document? document The imported document, or null for a non-MOC3 origin.
 * @return List The sidecars to re-emit, or empty if none.
 */
fun passThroughSidecars(document: Moc3Document?): List<Moc3Sidecars.PassThroughSidecar> =
	document?.sidecars.orEmpty()