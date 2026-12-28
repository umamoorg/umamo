package org.umamo.ui.workspace.layout

/**
 * Paces layout disk writes around splitter drags: holds debounced writes while a drag is active and
 * commits immediately once the last drag ends.  Reference equality against the last-saved immutable
 * instance suppresses duplicate and no-op writes.
 *
 * @property InterfaceLayout initialSavedLayout The layout already persisted at startup (loaded or seeded).
 * @property Function        save               Performs the actual write (the settings-backed saveLayout).
 */
internal class LayoutSavePacer(
	initialSavedLayout: InterfaceLayout,
	private val save: (InterfaceLayout) -> Unit,
) {
	// Depth counter for overlapping touch drags; clamped at zero so an unmatched release cannot wedge it.
	private var activeDragCount: Int = 0
	private var lastSavedLayout: InterfaceLayout = initialSavedLayout

	/**
	 * Writes [layout] unless a drag is active or this instance is already saved.
	 *
	 * @param InterfaceLayout layout The layout the debounce settled on.
	 */
	fun saveDebounced(layout: InterfaceLayout) {
		if (activeDragCount > 0 || layout === lastSavedLayout) {
			return
		}

		save(layout)
		lastSavedLayout = layout
	}

	/**
	 * Tracks active splitter drags and commits [latestLayout] when the last one releases.
	 *
	 * @param Boolean         active       True at a drag start, false at a drag end.
	 * @param InterfaceLayout latestLayout The most recently published layout.
	 */
	fun setDragActive(active: Boolean, latestLayout: InterfaceLayout) {
		activeDragCount =
			if (active) {
				activeDragCount + 1
			} else {
				maxOf(0, activeDragCount - 1)
			}

		if (activeDragCount == 0 && latestLayout !== lastSavedLayout) {
			save(latestLayout)
			lastSavedLayout = latestLayout
		}
	}
}