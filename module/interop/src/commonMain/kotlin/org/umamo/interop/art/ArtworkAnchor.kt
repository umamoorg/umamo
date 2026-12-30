package org.umamo.interop.art

/**
 * Anchor point used when placing an imported artwork canvas onto the document canvas, matching the
 * nine positions of standard Canvas Size dialogs.
 *
 * @property String key        The stable setting and strip value.
 * @property Float  horizontal Horizontal anchor along the document width (0 left, 0.5 center, 1 right).
 * @property Float  vertical   Vertical anchor along the document height (0 top, 0.5 middle, 1 bottom).
 */
enum class ArtworkAnchor(val key: String, val horizontal: Float, val vertical: Float) {
	TopLeft("topLeft", 0f, 0f),
	Top("top", 0.5f, 0f),
	TopRight("topRight", 1f, 0f),
	Left("left", 0f, 0.5f),
	Center("center", 0.5f, 0.5f),
	Right("right", 1f, 0.5f),
	BottomLeft("bottomLeft", 0f, 1f),
	Bottom("bottom", 0.5f, 1f),
	BottomRight("bottomRight", 1f, 1f),
	;

	companion object {
		/** Default anchor for newly installed configurations. */
		val Default: ArtworkAnchor = Center

		/**
		 * The anchor a setting or strip value names, or [Default] for a value no anchor carries.
		 *
		 * @param String? key The value.
		 * @return ArtworkAnchor The anchor.
		 */
		fun fromKey(key: String?): ArtworkAnchor = entries.firstOrNull { anchor -> anchor.key == key } ?: Default
	}
}