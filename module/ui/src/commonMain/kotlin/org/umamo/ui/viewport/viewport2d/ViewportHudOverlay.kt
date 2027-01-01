package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import org.umamo.edit.EditorSession
import org.umamo.render.ViewportCamera
import org.umamo.ui.resources.*
import org.umamo.ui.viewport.ActiveMeshInfoLabel
import org.umamo.ui.viewport.BrushBadge
import org.umamo.ui.viewport.CircleSelectBadge
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.LocalAreaOverlays
import org.umamo.ui.viewport.ModalOperatorBadge
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.ViewportZoomBadge
import org.umamo.ui.viewport.rememberShownBrush
import kotlin.math.roundToInt

/**
 * Informational chrome drawn over every other overlay - the status badge of the modal operator, Circle select, or the
 * armed brush, the active-mesh info chip, and the zoom readout.  Draw-only - it installs no pointer input, so it can sit
 * topmost without stealing gestures from the gizmo overlays.
 *
 * The zoom readout reads the live [liveCamera]: the wheel updates it immediately, where the frame
 * camera lags the raster by a few frames.
 *
 * @param String          areaId     This viewport's area id (gates the badge to the area the tool is in).
 * @param EditorSession   session    The session whose operator state and selections this HUD surfaces.
 * @param ViewportCamera? liveCamera The area's live service camera feeding the zoom readout; null before the first fit.
 * @param Modifier        modifier   The layout modifier (the host passes a stack fill).
 */
@Composable
fun ViewportHudOverlay(
	areaId: String,
	session: EditorSession,
	liveCamera: ViewportCamera?,
	modifier: Modifier = Modifier,
) {
	val meshOperator by session.activeMeshOperator.collectAsState()
	val objectOperator by session.activeObjectOperator.collectAsState()
	val axisConstraint by session.axisConstraint.collectAsState()
	val proportionalEdit by session.proportionalEdit.collectAsState()

	// Only the initiating area shows the modal status badge.  Proportional state applies only to
	// mesh G / S / R operators (not Vertex Slide, suppressed latches, or object transforms).
	val liveOperator = meshOperator ?: objectOperator

	if (liveOperator != null && liveOperator.areaId == areaId) {
		val proportionalState = proportionalEdit
		val liveMeshOperator = meshOperator
		val showProportional =
			proportionalState != null &&
				liveMeshOperator != null &&
				session.meshOperatorTakesProportional(liveMeshOperator.kind)
		ModalOperatorBadge(
			operatorKind = liveOperator.kind,
			axisConstraint = axisConstraint,
			proportionalState = if (showProportional) proportionalState else null,
			proportionalRadius = if (showProportional) proportionalState.radiusWorld.roundToInt() else null,
			modifier = modifier,
		)
	}

	CircleSelectBadge(session = session, areaId = areaId, modifier = modifier)

	// Show the armed brush badge whenever no other tool claims the badge slot, including during an active stroke.
	rememberShownBrush(session, areaId)?.let { brush -> BrushBadge(brush = brush, modifier = modifier) }

	// The depth rotation's inset (bottom right): the initiating area's Rotate rotating in depth about a locked axis.  The
	// latch publishes its depth flag before the operator, so composing on the operator reads it settled, and only a
	// shown inset collects the depth and the surface.
	val liveMeshOperator = meshOperator

	if (
		liveMeshOperator != null &&
		liveMeshOperator.areaId == areaId &&
		axisConstraint != null &&
		session.meshOperatorRotatesInDepth(liveMeshOperator.kind)
	) {
		val pivotDepth by session.pivotDepth.collectAsState()
		val depthSurface by session.depthSurface.collectAsState()
		val gridScale = LocalAreaOverlays.current?.grid?.scale ?: GridConfig.applicationDefault(OverlaySurface.Viewport2D).scale
		PivotDepthInset(pivotDepth = pivotDepth, surface = depthSurface, gridScale = gridScale, modifier = modifier)
	}

	// The area-wide info chips: the top-left active-mesh label and the bottom-left zoom readout.  The
	// UV editor gets the same chips through its own assembly, UvHudOverlay.  They are what the area's
	// General Information overlay toggle covers; the badge above is feedback and always shows.
	if (LocalAreaOverlays.current?.shows(OverlayToggle.Info) != false) {
		ActiveMeshInfoLabel(session = session, modifier = modifier, showsDeformers = true)
		ViewportZoomBadge(camera = liveCamera, modifier = modifier)
	}
}