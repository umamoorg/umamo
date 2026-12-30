package org.umamo.format

import org.umamo.format.bmp.BmpCodec
import org.umamo.format.clip.ClipReader
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.jpeg.JpegReader
import org.umamo.format.kra.KraReader
import org.umamo.format.moc3.Moc3
import org.umamo.format.png.PngCodec
import org.umamo.format.psd.PsdReader
import org.umamo.format.tiff.TiffReader
import org.umamo.format.uma.Uma
import org.umamo.format.webp.WebPReader

/**
 * Registry of binary container codecs and entry point for dispatching unknown files.
 *
 * Lives in `jvmAndroidMain` because it references [Cmo3], whose JDOM/reflection serializer is
 * JVM/Android-only.  Callers hold codecs as `FormatCodec<*>` and branch on [FormatCodec.kind].
 * Text sidecars sit outside this registry as helpers on [Moc3].
 */
public object FormatRegistry {
	/**
	 * Registered codecs in priority order (first magic match wins in [detect]).  UMA and KRA match
	 * distinct ZIP mimetype entries; raster codecs sit last so BMP's 2-byte "BM" magic runs after
	 * longer signatures.
	 */
	private val codecs: List<FormatCodec<*>> =
		listOf(Uma, Cmo3, Moc3, ClipReader, KraReader, PsdReader, PngCodec, BmpCodec, JpegReader, WebPReader, TiffReader)

	/**
	 * Identifies the codec for [bytes] by magic bytes, falling back to [fileName]'s extension when
	 * no magic matches (e.g. a `.kra` whose mimetype entry was stripped).
	 *
	 * @param ByteArray bytes    The file contents to identify.
	 * @param String?   fileName The file name or path for the extension fallback.
	 * @return FormatCodec<*>? The matching codec, or null when unrecognized.
	 */
	public fun detect(bytes: ByteArray, fileName: String? = null): FormatCodec<*>? {
		codecs.firstOrNull { codec -> codec.matches(bytes) }?.let { return it }
		val kind = fileName?.let(::kindForFileName) ?: return null

		return forKind(kind)
	}

	/**
	 * Identifies a file kind from [fileName]'s extension or aliases, case-insensitively.
	 *
	 * @param String fileName The file name or path; only its extension is read.
	 * @return FileKind? The matching kind, or null when none matches.
	 */
	public fun kindForFileName(fileName: String): FileKind? {
		val extension = fileName.substringAfterLast('.', "").lowercase()

		if (extension.isEmpty()) {
			return null
		}

		return codecs.map { codec -> codec.kind }
			.firstOrNull { kind -> kind.extension == extension || extension in kind.extensionAliases }
	}

	/**
	 * Returns the registered codec for [kind], or null when none is registered.
	 *
	 * @param FileKind kind The file kind to look up.
	 * @return FormatCodec<*>? The codec for that kind, or null.
	 */
	public fun forKind(kind: FileKind): FormatCodec<*>? = codecs.firstOrNull { codec -> codec.kind == kind }

	/**
	 * Distinct readable extensions derived from the registered codecs.
	 *
	 * @return List The distinct readable extensions, without the leading dot.
	 */
	public fun readableExtensions(): List<String> =
		codecs.filter { codec -> codec.kind.readable }.map { codec -> codec.kind.extension }.distinct()

	/**
	 * Distinct extensions (including aliases) for every registered kind with the given [role].
	 *
	 * @param FileRole role The role to filter by.
	 * @return List The distinct extensions, without the leading dot, in registry order.
	 */
	public fun extensionsFor(role: FileRole): List<String> =
		codecs.map { codec -> codec.kind }
			.filter { kind -> kind.role == role }
			.flatMap { kind -> listOf(kind.extension) + kind.extensionAliases }
			.distinct()
}