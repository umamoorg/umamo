package org.umamo.format.cmo3.xml

import org.jdom.Document
import org.jdom.input.SAXBuilder
import org.jdom.output.Format
import org.jdom.output.XMLOutputter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Parses and emits main.xml using the official editor's JDOM format.
 *
 * Uses `Format.getPrettyFormat()` with empty indent and `TextMode.TRIM` (CRLF, UTF-8) via
 * JDOM 1.1.3 so decompressed main.xml matches the editor byte-for-byte across the corpus.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Payload: main.xml</a>
 */
public object XmlCodec {
	/**
	 * The editor's output format: pretty layout, empty indent, TRIM text mode.
	 *
	 * @return Format A fresh Format instance (XMLOutputter mutates none of ours).
	 */
	private fun editorFormat(): Format =
		Format.getPrettyFormat().apply {
			setIndent("")
			textMode = Format.TextMode.TRIM // Normalize would collapse spaces in user intended input so use trim instead.
		}

	/**
	 * Parses model XML bytes into a JDOM document, preserving element/attribute/PI order.
	 *
	 * @param ByteArray bytes The decompressed main.xml bytes.
	 * @return Document The parsed JDOM document.
	 */
	public fun parse(bytes: ByteArray): Document =
		SAXBuilder().build(ByteArrayInputStream(bytes))

	/**
	 * Serializes a JDOM document back to bytes using the editor's exact format.
	 *
	 * @param Document document The document to emit.
	 * @return ByteArray The UTF-8 encoded XML, byte-compatible with the editor.
	 */
	public fun write(document: Document): ByteArray {
		val sink = ByteArrayOutputStream()
		XMLOutputter(editorFormat()).output(document, sink)

		return sink.toByteArray()
	}
}