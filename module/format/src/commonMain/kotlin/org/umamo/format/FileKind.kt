package org.umamo.format

/**
 * How the editor handles a file of a given kind.
 *
 * A document replaces the open document (behind the unsaved-changes gate); artwork is added to it.
 * A sidecar is found beside an open document rather than opened directly.
 */
enum class FileRole {
	/** Opens as the whole document (`.uma`, `.cmo3`, `.moc3`). */
	Document,

	/** Added as source art to the open document (layered formats and flat rasters). */
	Artwork,

	/** Read beside a document, never opened as one (MOC3 JSON sidecars). */
	Sidecar,
}

/**
 * File formats Umamo reads, writes, or ingests as artwork.
 *
 * Sealed so `when` expressions are exhaustive.  Each kind declares its capabilities ([readable],
 * [writable], [role]), [extension], and [extensionAliases].
 */
sealed interface FileKind {
	/** Conventional file extension without the dot, e.g. `"cmo3"`. */
	val extension: String

	/**
	 * Alternate extensions without the dot, used by the name fallback in
	 * [FormatRegistry.kindForFileName] and file picker filters.
	 */
	val extensionAliases: List<String> get() = emptyList()
	val readable: Boolean
	val writable: Boolean

	/** How the editor handles files of this kind. */
	val role: FileRole

	data object Uma : FileKind {
		override val extension = "uma"
		override val readable = true
		override val writable = true
		override val role = FileRole.Document
	}

	data object Cmo3 : FileKind {
		override val extension = "cmo3"
		override val readable = true
		override val writable = true
		override val role = FileRole.Document
	}

	data object Moc3 : FileKind {
		override val extension = "moc3"
		override val readable = true
		override val writable = true
		override val role = FileRole.Document
	}

	// model3/physics3/cdi3/pose3/exp3/motion3/userdata3 sidecars.
	data object Json : FileKind {
		override val extension = "json"
		override val readable = true
		override val writable = true
		override val role = FileRole.Sidecar
	}

	data object Psd : FileKind {
		override val extension = "psd"
		override val readable = true
		override val writable = false
		override val role = FileRole.Artwork
	}

	data object Clip : FileKind {
		override val extension = "clip"
		override val readable = true
		override val writable = false
		override val role = FileRole.Artwork
	}

	data object Kra : FileKind {
		override val extension = "kra"
		override val readable = true
		override val writable = false
		override val role = FileRole.Artwork
	}

	data object Png : FileKind {
		override val extension = "png"
		override val readable = true
		override val writable = true
		override val role = FileRole.Artwork
	}

	data object Bmp : FileKind {
		override val extension = "bmp"
		override val readable = true
		override val writable = true
		override val role = FileRole.Artwork
	}

	data object Jpeg : FileKind {
		override val extension = "jpg"
		override val extensionAliases = listOf("jpeg")
		override val readable = true
		override val writable = false
		override val role = FileRole.Artwork
	}

	data object WebP : FileKind {
		override val extension = "webp"
		override val readable = true
		override val writable = false
		override val role = FileRole.Artwork
	}

	data object Tiff : FileKind {
		override val extension = "tiff"
		override val extensionAliases = listOf("tif")
		override val readable = true
		override val writable = false
		override val role = FileRole.Artwork
	}
}