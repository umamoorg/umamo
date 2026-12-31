package org.umamo.ui.viewport.uv

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.brush.BrushDab
import org.umamo.edit.transform.UvEditFrame
import org.umamo.render.ViewportCamera
import org.umamo.render.pick.CircleRegion
import org.umamo.render.pick.verticesInCircles
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.asObjectPickCandidates
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry
import org.umamo.ui.viewport.gizmo.MarqueeSelectController
import org.umamo.ui.viewport.gizmo.ObjectPickController
import org.umamo.ui.viewport.gizmo.circleRegionOf
import org.umamo.ui.viewport.gizmo.objectMarquee
import org.umamo.ui.viewport.gizmo.paintObjects
import org.umamo.ui.viewport.gizmo.resolveObjectBoxSelection
import org.umamo.ui.viewport.gizmo.screenToWorld
import org.umamo.ui.viewport.gizmo.selectableDrawableTargets

/**
 * Adds or removes the selectable islands a circle stroke's [dabs] cover ([paintObjects]).  An island is covered when any
 * of its vertices is, the rule a box takes islands by ([uvIslandsInBox]).
 *
 * @param Selection               working    The stroke's working selection.
 * @param Boolean                 erasing    True when the stroke removes what it paints.
 * @param List<BrushDab>          dabs       The dabs in display space, in order.
 * @param List<GizmoMeshGeometry> geometries The shown islands' display geometry.
 * @param PuppetModel             model      The model the selectable filter reads.
 * @return Selection The painted working selection.
 */
internal fun uvCircleStrokeSelection(
	working: Selection,
	erasing: Boolean,
	dabs: List<BrushDab>,
	geometries: List<GizmoMeshGeometry>,
	model: PuppetModel,
): Selection {
	// Most islands are nowhere near the stroke, so they are ruled out once instead of once per dab.
	val wholeStroke = circleRegionOf(dabs)
	val reached = geometries.filter { geometry -> hasVertexIn(geometry, wholeStroke) }

	return paintObjects(working, erasing, dabs, model) { dab ->
		val circle = circleRegionOf(listOf(dab))
		reached.mapNotNull { geometry -> geometry.drawableId?.takeIf { hasVertexIn(geometry, circle) }?.let { drawableId -> SelectionTarget.Drawable(drawableId) } }
	}
}

/**
 * Whether [region] covers any vertex of an island.
 *
 * @param GizmoMeshGeometry geometry The island's display geometry.
 * @param CircleRegion      region   The circles, in display space.
 * @return Boolean True when a vertex is covered.
 */
private fun hasVertexIn(geometry: GizmoMeshGeometry, region: CircleRegion): Boolean = verticesInCircles(geometry.positions, region).isNotEmpty()

/**
 * The UV Object overlay's marquee over whole islands, previewing a circle stroke through the session so every editor
 * highlights what it has painted.
 *
 * @param EditorSession                  session       The session owning the object selection.
 * @param BrushSettingsStore             brushSettings Application brush settings.
 * @param State<List<GizmoMeshGeometry>> geometries    The shown islands' display geometry.
 * @return MarqueeSelectController<Selection> The marquee.
 */
internal fun uvObjectMarquee(
	session: EditorSession,
	brushSettings: BrushSettingsStore,
	geometries: State<List<GizmoMeshGeometry>>,
): MarqueeSelectController<Selection> =
	objectMarquee(
		session = session,
		brushSettings = brushSettings,
		paintDabs = { working, erasing, dabs -> uvCircleStrokeSelection(working, erasing, dabs, geometries.value, session.model.value) },
		applyBox = { start, end, additive, boxCamera, boxSize ->
			val enclosed = selectableDrawableTargets(uvIslandsInBox(geometries.value, start, end, boxCamera, boxSize), session.model.value)
			session.setSelection(resolveObjectBoxSelection(session.selection.value, enclosed, additive))
		},
		previewStroke = session::setPreviewSelection,
	)

/**
 * The click pick and box flow bound to the island domain.
 *
 * @param EditorSession                      session          The session owning the object selection and the UV cursor.
 * @param MarqueeSelectController<Selection> marquee          The area's marquee.
 * @param State<UvIslandPickController>      islandPick       The shown surface's island picker.
 * @param State<UvEditFrame>                 frame            The shown surface's frame.
 * @param State<ViewportCamera>              camera           The frame camera.
 * @param State<IntSize>                     size             The area size in pixels.
 * @param Function                           onOverlapRequest Opens the host's overlap picker for an Alt click with 2+ candidates.
 * @return ObjectPickController The controller.
 */
internal fun uvObjectPick(
	session: EditorSession,
	marquee: MarqueeSelectController<Selection>,
	islandPick: State<UvIslandPickController>,
	frame: State<UvEditFrame>,
	camera: State<ViewportCamera>,
	size: State<IntSize>,
	onOverlapRequest: (Offset, List<ObjectPickCandidate>) -> Unit,
): ObjectPickController =
	ObjectPickController(
		session = session,
		marquee = marquee,
		pickTopmost = { position ->
			val (displayX, displayY) = screenToWorld(position.x, position.y, camera.value, size.value)
			islandPick.value.topmostAt(displayX, displayY)?.let { drawableId -> SelectionTarget.Drawable(drawableId) }
		},
		pickStack = { position ->
			val (displayX, displayY) = screenToWorld(position.x, position.y, camera.value, size.value)
			islandPick.value.stackAt(displayX, displayY).asObjectPickCandidates()
		},
		onOverlapRequest = onOverlapRequest,
		placeCursor = { displayX, displayY -> placeUvCursor(session, frame.value, displayX, displayY) },
	)