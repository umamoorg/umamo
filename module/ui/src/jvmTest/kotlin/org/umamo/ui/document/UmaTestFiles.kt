package org.umamo.ui.document

import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.textures.UmaPixelSource
import org.umamo.format.uma.textures.UmaRenderPagePixels
import org.umamo.interop.uma.UmaDocumentBridge
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/*
 * Synthetic `.uma` test fixtures, including hand-patched manifests for edge cases the writer does not emit.
 */

/**
 * Serializes a blank document's puppet as a `.uma`.
 *
 * @return ByteArray Encoded `.uma` bytes.
 */
internal fun emptyDocumentBytes(): ByteArray {
	val puppet = newBlankDocument().puppet
	val written = UmaDocumentBridge.documentOf(UmaModel.create(umamoWriterInfo()), puppet, UmaPixelSource({ null }, UmaRenderPagePixels.Derived, null))

	return Uma.write(written)
}

/**
 * Re-zips [bytes] with its manifest passed through [rewrite] and [extraEntries] appended, keeping `mimetype` stored first.
 *
 * @param ByteArray bytes        Source `.uma` bytes.
 * @param List      extraEntries Additional archive entries as path-to-bytes pairs.
 * @param Function  rewrite      Transform applied to `manifest.json` text.
 * @return ByteArray Rewritten `.uma` bytes.
 */
internal fun rewritten(bytes: ByteArray, extraEntries: List<Pair<String, ByteArray>> = emptyList(), rewrite: (String) -> String): ByteArray {
	val output = ByteArrayOutputStream()
	ZipOutputStream(output).use { zip ->
		ZipInputStream(ByteArrayInputStream(bytes)).use { input ->
			generateSequence { input.nextEntry }.forEach { entry ->
				val contents = input.readBytes()

				if (entry.name == "mimetype") {
					zip.putNextEntry(
						ZipEntry(entry.name).apply {
							method = ZipEntry.STORED
							size = contents.size.toLong()
							compressedSize = contents.size.toLong()
							crc = CRC32().apply { update(contents) }.value
						},
					)
					zip.write(contents)
				} else {
					zip.putNextEntry(ZipEntry(entry.name))
					zip.write(if (entry.name == "manifest.json") rewrite(contents.decodeToString()).encodeToByteArray() else contents)
				}

				zip.closeEntry()
			}
		}

		for ((path, contents) in extraEntries) {
			zip.putNextEntry(ZipEntry(path))
			zip.write(contents)
			zip.closeEntry()
		}
	}

	return output.toByteArray()
}

/**
 * Adds a required unknown entry (`future/thing.json`) to [bytes] so the file opens read-only.
 *
 * @param ByteArray bytes Source `.uma` bytes.
 * @return ByteArray Modified `.uma` bytes.
 */
internal fun withUnknownRequiredEntry(bytes: ByteArray): ByteArray =
	rewritten(
		bytes,
		extraEntries = listOf("future/thing.json" to "{}".encodeToByteArray()),
	) { manifest ->
		val record = """{ "path": "future/thing.json", "kind": "mystery", "version": 1, "minVersion": 1, "required": true }"""
		val patched = manifest.replaceFirst("\"entries\": [", "\"entries\": [ $record,")
		check(patched != manifest) { "the manifest's entries array was not found: $manifest" }
		patched
	}

/**
 * Creates a blank `.uma` containing an unknown required entry so it opens read-only.
 *
 * @return ByteArray Encoded `.uma` bytes.
 */
internal fun umaBytesWithUnknownRequiredEntry(): ByteArray = withUnknownRequiredEntry(emptyDocumentBytes())