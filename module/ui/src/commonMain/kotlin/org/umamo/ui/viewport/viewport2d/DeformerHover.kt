package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import org.umamo.runtime.model.DeformerId
import org.umamo.ui.viewport.PuppetViewportService

/**
 * Tracks the hovered deformer for one 2D viewport area and publishes changes to
 * [PuppetViewportService.setDeformerHover].
 *
 * @param String                areaId        The area id.
 * @param PuppetViewportService service       The render service.
 * @param Function              deformerUnder Resolves the deformer under an area-local point, or null.
 */
internal class DeformerHover(
	private val areaId: String,
	private val service: PuppetViewportService,
	private val deformerUnder: (Offset) -> DeformerId?,
) {
	// The deformer last published for this area, or null; what a new resolve is compared against.
	private var hovered: DeformerId? = null

	/**
	 * Updates hover for an idle pointer event; clears on exit or button press.
	 *
	 * @param PointerEvent       event  The pointer event.
	 * @param PointerInputChange change The event's first change.
	 */
	fun track(event: PointerEvent, change: PointerInputChange) {
		if (event.type == PointerEventType.Exit || change.pressed) {
			clear()

			return
		}

		show(deformerUnder(change.position))
	}

	/** Clears the hover, publishing only when one was shown. */
	fun clear() {
		show(null)
	}

	/**
	 * Publishes [deformerId] when it differs from the currently hovered deformer.
	 *
	 * @param DeformerId? deformerId The hovered deformer, or null to clear.
	 */
	fun show(deformerId: DeformerId?) {
		if (deformerId == hovered) {
			return
		}

		hovered = deformerId
		service.setDeformerHover(areaId, deformerId)
	}
}