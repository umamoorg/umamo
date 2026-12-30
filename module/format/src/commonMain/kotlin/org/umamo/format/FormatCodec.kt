package org.umamo.format

/**
 * Read/write contract for a binary container format (`.uma`, `.cmo3`, `.moc3`).  Callers and
 * [FormatRegistry] hold heterogeneous codecs as `FormatCodec<*>` and branch on [kind].  Text
 * sidecars sit outside this contract.
 */
public interface FormatCodec<TModel> {
	/** Format kind metadata for this codec. */
	public val kind: FileKind

	/**
	 * Checks leading magic bytes to test whether [candidateBytes] belongs to this format without
	 * parsing the file.
	 *
	 * @param ByteArray candidateBytes File contents to inspect.
	 * @return Boolean True if the leading bytes match this format's signature.
	 */
	public fun matches(candidateBytes: ByteArray): Boolean

	/**
	 * Probes the format version from [bytes] without a full [read].  Returns null if the codec
	 * exposes no version or the input cannot be identified.
	 *
	 * @param ByteArray bytes Complete file contents.
	 * @return FormatVersion? Probed version, or null when unavailable.
	 */
	public fun getVersion(bytes: ByteArray): FormatVersion? = null

	/**
	 * Parses a complete file into this format's in-memory model.
	 *
	 * @param ByteArray bytes Complete file contents.
	 * @return TModel Parsed model.
	 */
	public fun read(bytes: ByteArray): TModel

	/**
	 * Serializes a model to complete file bytes.
	 *
	 * @param TModel model Model to write.
	 * @return ByteArray Complete file bytes.
	 */
	public fun write(model: TModel): ByteArray
}

/**
 * [FormatCodec] for read-only ingestion formats (PSD, CLIP, KRA).  Provides a throwing [write] so
 * readers register uniformly in [FormatRegistry] as `FormatCodec<*>`.
 */
public interface ReadOnlyCodec<TModel> : FormatCodec<TModel> {
	/**
	 * Always throws because this format is read-only.
	 *
	 * @param TModel model Ignored.
	 * @return ByteArray Never returns.
	 */
	override fun write(model: TModel): ByteArray =
		throw UnsupportedOperationException("${kind.extension.uppercase()} is read-only")
}