package org.umamo.ui.viewport

import org.umamo.edit.EditorSession

/**
 * Camera operations an editor area registers with `AreaCameraHub` for the shell's view commands
 * (Fit, 1:1, zoom, Zoom Region, Frame Selected).
 */
internal interface CameraController {
	/** Frames the area's content to fit. */
	fun fit()

	/** Sets true 1:1 (one content unit per screen pixel). */
	fun actualSize()

	/**
	 * Zooms in one step about the view center.
	 *
	 * @param Boolean coarse Use the larger (Shift) step.
	 */
	fun zoomIn(coarse: Boolean)

	/**
	 * Zooms out one step about the view center.
	 *
	 * @param Boolean coarse Use the larger (Shift) step.
	 */
	fun zoomOut(coarse: Boolean)

	/**
	 * Arms the drag-a-box-to-frame Zoom Region gesture over this area.  The area's
	 * mounted region overlay captures the drag and frames the box on release.
	 */
	fun armZoomRegion()

	/** Frames the selection's covered bounds; a no-op with nothing covered. */
	fun frameSelected()
}

/**
 * Shared [CameraController] backed by [PuppetViewportService] for a fixed [areaId], leaving
 * [frameSelected] to each concrete space.
 *
 * @property PuppetViewportService service The render service holding this area's camera.
 * @property EditorSession         session The session, for Zoom Region arming and Frame Selected bounds.
 * @property String                areaId  The area this controller drives.
 */
internal abstract class ServiceCameraController(
	protected val service: PuppetViewportService,
	protected val session: EditorSession,
	protected val areaId: String,
) : CameraController {
	override fun fit() {
		service.fit(areaId)
	}

	override fun actualSize() {
		service.actualSize(areaId)
	}

	override fun zoomIn(coarse: Boolean) {
		service.zoomCentered(areaId, zoomIn = true, coarse = coarse)
	}

	override fun zoomOut(coarse: Boolean) {
		service.zoomCentered(areaId, zoomIn = false, coarse = coarse)
	}

	override fun armZoomRegion() {
		// Arms the session flag for this area; the area's top-level region overlay captures the drag and
		// calls service.zoomToRegion on release.  Works in Object and Edit mode alike.
		session.armZoomRegion(areaId)
	}
}