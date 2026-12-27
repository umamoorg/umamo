package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import org.umamo.runtime.model.DeformerId
import org.umamo.ui.viewport.PuppetViewportService

/**
 * One 2D viewport area's deformer hover: the deformer whose drawn lattice or bone the free pointer is over,
 * published to the render service so that area alone draws it in the hover color
 * ([PuppetViewportService.setDeformerHover]).  It resolves by the rule its owner hands it, the same one that owner's
 * click or Alt+Q reads, so what lights up is what the next press there takes.  Edit mode draws no deformer layer, so
 * nothing resolves there and the hover stays clear.
 *
 * Both gizmo overlays' pointer loops hold one per area: they hand it every event their idle branch sees, and clear it
 * whenever the area goes inert or a gesture takes the pointer.  The overlay clears it again as it leaves, so a mode
 * switch never strands a highlight.  It publishes only on a change, so a pointer moving along one deformer renders
 * nothing new.
 *
 * @param String                areaId        The area.
 * @param PuppetViewportService service       The render service (the hover).
 * @param Function              deformerUnder The deformer a pointer at an area-local point takes, or null for none.
 */
internal class DeformerHover(
	private val areaId: String,
	private val service: PuppetViewportService,
	private val deformerUnder: (Offset) -> DeformerId?,
) {
	// The deformer last published for this area, or null; what a new resolve is compared against.
	private var hovered: DeformerId? = null

	/**
	 * Follows one idle pointer event: leaving the area or holding a button clears the hover, since a press starts
	 * a click, a drag, or a pan rather than a look; any other event resolves the deformer under the pointer anew, a
	 * wheel zoom and a release included, since each can change what is under a pointer that has not moved.
	 *
	 * @param PointerEvent       event  The pointer event.
	 * @param PointerInputChange change Its first change, the pointer's.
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
	 * Publishes [deformerId] as the area's hover when it differs from the one shown: what [track] lands on, and what
	 * a layer resolving the deformer by its own rule (an armed relation pick, which skips the selectable filter) hands
	 * over directly.
	 *
	 * @param DeformerId? deformerId The hovered deformer, or null for none.
	 */
	fun show(deformerId: DeformerId?) {
		if (deformerId == hovered) {
			return
		}

		hovered = deformerId
		service.setDeformerHover(areaId, deformerId)
	}
}