package org.umamo.interop

/**
 * Encoded atlas pages extracted from a source document, plus the page index each drawable samples.
 * Keeps container-specific atlas walks in `:interop` and pixel decoding in `:render`.
 *
 * Pages are referenced by position: each value in [atlasIndexByDrawableId] indexes [pageBytes].
 *
 * @property List<ByteArray>  pageBytes              The encoded pages, in the source's own page order.
 * @property Map<String, Int> atlasIndexByDrawableId Raw drawable id to its page's index in [pageBytes].
 * @property Boolean          premultipliedAlpha     The source's texture-upload convention flag (the encoded
 *                                                   bytes are always straight alpha).  Only CMO3 sets it.
 */
public class AtlasPageSet(
	public val pageBytes: List<ByteArray>,
	public val atlasIndexByDrawableId: Map<String, Int>,
	public val premultipliedAlpha: Boolean = false,
) {
	public companion object {
		/** No pages and nothing bound - what a document with no atlas ingests to. */
		public val EMPTY: AtlasPageSet = AtlasPageSet(emptyList(), emptyMap())
	}
}