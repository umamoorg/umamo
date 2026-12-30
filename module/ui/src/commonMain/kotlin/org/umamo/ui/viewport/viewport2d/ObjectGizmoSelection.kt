package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.selectsWhole
import org.umamo.edit.structure.selectableOf
import org.umamo.render.ViewportCamera
import org.umamo.render.pick.anchorsInBox
import org.umamo.render.pick.anchorsInCircle
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.visibleDrawableIds
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.viewport.asObjectPickCandidates
import org.umamo.ui.viewport.gizmo.HIT_RADIUS_PX
import org.umamo.ui.viewport.gizmo.MarqueeSelectController
import org.umamo.ui.viewport.gizmo.ObjectPickController
import org.umamo.ui.viewport.gizmo.objectMarquee
import org.umamo.ui.viewport.gizmo.resolveObjectBoxSelection
import org.umamo.ui.viewport.gizmo.screenToWorld
import org.umamo.ui.viewport.gizmo.selectableDeformerTargets
import kotlin.math.max
import kotlin.math.min

/**
 * How near a deformer's line a click must land to take it, in screen pixels: narrower than a dotted point's
 * [HIT_RADIUS_PX], so the art between a dense lattice's lines stays clickable.
 */
internal const val DEFORMER_LINE_HIT_RADIUS_PX = 4f

/**
 * Holds the snapshotted world anchor for each selectable object, shared by an area's marquee, pick
 * controller, and box select so they test against the same points during a gesture.
 *
 * @param Function takeSnapshot Reads the current anchors.
 */
internal class ObjectSelectionAnchors(
	private val takeSnapshot: () -> Map<SelectionTarget, FloatArray>,
) {
	/** Each object's world anchor as of the last [refresh]. */
	var anchors by mutableStateOf<Map<SelectionTarget, FloatArray>>(emptyMap())
		private set

	/** Takes a fresh snapshot, at the press that starts a select gesture. */
	fun refresh() {
		anchors = takeSnapshot()
	}
}

/**
 * Returns the world anchors box and circle select test in [areaId]: drawn deformer centers and visible
 * drawable centroids ([visibleDrawableIds]), filtered to kinds [session] selects whole ([selectsWhole]).
 *
 * @param PuppetViewportService service The render service.
 * @param String                areaId  The area.
 * @param EditorSession         session The session, whose mode decides which kinds a region takes.
 * @return Map<SelectionTarget, FloatArray> The anchors, with deformers first.
 */
internal fun viewportSelectionAnchors(service: PuppetViewportService, areaId: String, session: EditorSession): Map<SelectionTarget, FloatArray> {
	val anchors = LinkedHashMap<SelectionTarget, FloatArray>()

	for ((deformerId, center) in service.deformerWorldCenters(areaId)) {
		val target = SelectionTarget.Deformer(deformerId)

		if (session.selectsWhole(target)) {
			anchors[target] = center
		}
	}

	// A hidden drawable is still deformed, for the masks and glue that read it, so the service has a centroid for it.
	val shownDrawables = session.model.value.visibleDrawableIds()

	for ((drawableId, centroid) in service.drawableWorldCentroids()) {
		val target = SelectionTarget.Drawable(drawableId)

		if (drawableId in shownDrawables && session.selectsWhole(target)) {
			anchors[target] = centroid
		}
	}

	return anchors
}

/**
 * Returns the topmost target at [position] in [areaId]: the first clickable deformer under it
 * ([clickableDeformerUnder]), or the front-most drawable when [session] selects art whole.
 *
 * @param PuppetViewportService service  The render service.
 * @param String                areaId   The clicked area.
 * @param Offset                position The click in area-local pixels.
 * @param EditorSession         session  The session, whose mode decides which kinds a click takes.
 * @return SelectionTarget? The target, or null on empty canvas.
 */
internal fun viewportTopmostTarget(service: PuppetViewportService, areaId: String, position: Offset, session: EditorSession): SelectionTarget? {
	clickableDeformerUnder(service, areaId, position, session)?.let { deformerId -> return SelectionTarget.Deformer(deformerId) }

	return service.pickAt(areaId, position.x, position.y)?.let { drawableId -> SelectionTarget.Drawable(drawableId) }?.takeIf { art -> session.selectsWhole(art) }
}

/**
 * Returns the first selectable deformer under [position] in [areaId] that [session] selects whole, so
 * locked deformers (and lattices in Pose mode) are skipped.  Shared by clicks and [DeformerHover].
 *
 * @param PuppetViewportService service  The render service.
 * @param String                areaId   The area.
 * @param Offset                position The pointer in area-local pixels.
 * @param EditorSession         session  The session, whose mode decides which kinds a click takes.
 * @return DeformerId? The deformer, or null if none matches.
 */
internal fun clickableDeformerUnder(service: PuppetViewportService, areaId: String, position: Offset, session: EditorSession): DeformerId? =
	selectableDeformerTargets(deformersUnder(service, areaId, position), session.model.value).firstOrNull { target -> session.selectsWhole(target) }?.id

/**
 * Returns the first selectable lattice or bone under [position] in [areaId], used by Alt+Q switching
 * and hover while a lattice is posed.
 *
 * @param PuppetViewportService service  The render service.
 * @param String                areaId   The area.
 * @param Offset                position The pointer in area-local pixels.
 * @param PuppetModel           model    The model containing selectable flags.
 * @return DeformerId? The deformer, or null if none is under the pointer.
 */
internal fun selectableDeformerUnder(service: PuppetViewportService, areaId: String, position: Offset, model: PuppetModel): DeformerId? =
	selectableDeformerTargets(deformersUnder(service, areaId, position), model).firstOrNull()?.id

/**
 * Returns deformers under [position] in [areaId], best first, using [HIT_RADIUS_PX] for control dots
 * and [DEFORMER_LINE_HIT_RADIUS_PX] for lines.
 *
 * @param PuppetViewportService service  The render service.
 * @param String                areaId   The area.
 * @param Offset                position The pointer in area-local pixels.
 * @return List<DeformerId> The deformers, best first.
 */
internal fun deformersUnder(service: PuppetViewportService, areaId: String, position: Offset): List<DeformerId> =
	service.deformerPicksAt(areaId, position.x, position.y, HIT_RADIUS_PX, DEFORMER_LINE_HIT_RADIUS_PX)

/**
 * Everything under [position] in [areaId] an Alt click could list: the deformers whose drawn lattice or bone is
 * there, best first, then every drawable whose art is, front to back.
 *
 * @param PuppetViewportService service  The render service.
 * @param String                areaId   The clicked area.
 * @param Offset                position The click in area-local pixels.
 * @return List<ObjectPickCandidate> The stack, unfiltered.
 */
internal fun viewportPickStack(service: PuppetViewportService, areaId: String, position: Offset): List<ObjectPickCandidate> {
	val deformers = deformersUnder(service, areaId, position).map { deformerId -> ObjectPickCandidate(SelectionTarget.Deformer(deformerId)) }

	return deformers + service.pickAllAt(areaId, position.x, position.y).asObjectPickCandidates()
}

/**
 * The drawable ids a selection holds, which are what the viewport tints.
 *
 * @return Set<DrawableId> The selected drawables.
 */
internal fun Selection.selectedDrawableIds(): Set<DrawableId> = targets.mapNotNull { target -> (target as? SelectionTarget.Drawable)?.id }.toSet()

/**
 * One Circle-select brush stamp: adds the selectable objects whose world anchor is within the brush to (or
 * removes them from) the working selection.  A stamp that encloses nothing returns [working] itself.
 *
 * @param Selection                        working      The stroke's working selection.
 * @param Boolean                          erasing      True when the stroke removes what it paints.
 * @param Offset                           screenPos    The brush center in area-local pixels.
 * @param Float                            radiusPx     The brush radius in screen pixels.
 * @param ViewportCamera                   activeCamera The area camera.
 * @param IntSize                          size         The area size in pixels.
 * @param Map<SelectionTarget, FloatArray> anchors      Each object's world anchor.
 * @param PuppetModel                      model        The model the selectable filter reads.
 * @return Selection The painted working selection.
 */
internal fun circleStampSelection(
	working: Selection,
	erasing: Boolean,
	screenPos: Offset,
	radiusPx: Float,
	activeCamera: ViewportCamera,
	size: IntSize,
	anchors: Map<SelectionTarget, FloatArray>,
	model: PuppetModel,
): Selection {
	val (worldX, worldZ) = screenToWorld(screenPos.x, screenPos.y, activeCamera, size)
	val worldRadius = radiusPx / activeCamera.zoom
	val enclosed = anchorsInCircle(anchors, worldX, worldZ, worldRadius).filter { target -> model.selectableOf(target) }

	if (enclosed.isEmpty()) {
		return working
	}

	return if (erasing) {
		val remaining = working.targets - enclosed.toSet()
		Selection(remaining, working.active?.takeIf { it in remaining } ?: remaining.lastOrNull())
	} else {
		Selection(working.targets + enclosed, enclosed.last())
	}
}

/**
 * A finished box drag's selection: every selectable object whose world anchor the box encloses
 * (Shift adds to the current selection).  Shared by armed and un-armed paths.
 *
 * @param Selection                        current      The selection the box applies to.
 * @param Offset                           start        The box's press corner in area-local pixels.
 * @param Offset                           end          The box's release corner.
 * @param Boolean                          additive     True to add to [current] rather than replace it.
 * @param ViewportCamera                   activeCamera The area camera.
 * @param IntSize                          size         The area size in pixels.
 * @param Map<SelectionTarget, FloatArray> anchors      Each object's world anchor.
 * @param PuppetModel                      model        The model the selectable filter reads.
 * @return Selection The new selection.
 */
internal fun boxSelection(
	current: Selection,
	start: Offset,
	end: Offset,
	additive: Boolean,
	activeCamera: ViewportCamera,
	size: IntSize,
	anchors: Map<SelectionTarget, FloatArray>,
	model: PuppetModel,
): Selection {
	val (worldStartX, worldStartZ) = screenToWorld(start.x, start.y, activeCamera, size)
	val (worldEndX, worldEndZ) = screenToWorld(end.x, end.y, activeCamera, size)
	val enclosed =
		anchorsInBox(anchors, min(worldStartX, worldEndX), min(worldStartZ, worldEndZ), max(worldStartX, worldEndX), max(worldStartZ, worldEndZ))
			.filter { target -> model.selectableOf(target) }

	return resolveObjectBoxSelection(current, enclosed, additive)
}

/**
 * Builds an area's object marquee controller backed by [anchors], refreshing the snapshot at each stroke
 * start and previewing live brush strokes through [session].
 *
 * @param EditorSession          session The session owning the object selection and armed tool.
 * @param ObjectSelectionAnchors anchors The area's anchor holder.
 * @return MarqueeSelectController<Selection> The marquee controller.
 */
internal fun viewportObjectMarquee(session: EditorSession, anchors: ObjectSelectionAnchors): MarqueeSelectController<Selection> =
	objectMarquee(
		session = session,
		stampStroke = { working, erasing, center, radiusPx, stampCamera, stampSize ->
			circleStampSelection(working, erasing, center, radiusPx, stampCamera, stampSize, anchors.anchors, session.model.value)
		},
		applyBox = { start, end, additive, boxCamera, boxSize ->
			session.setSelection(boxSelection(session.selection.value, start, end, additive, boxCamera, boxSize, anchors.anchors, session.model.value))
		},
		onStrokeBegin = { anchors.refresh() },
		previewStroke = session::setPreviewSelection,
	)

/**
 * Builds the [ObjectPickController] for [areaId], wired to this viewport's deformer and raster pickers
 * and filtered to kinds [session] selects whole.
 *
 * @param String                             areaId           The overlay's area (the pick target).
 * @param EditorSession                      session          The session owning the selection and cursor.
 * @param PuppetViewportService              service          The render service.
 * @param MarqueeSelectController<Selection> marquee          The area's marquee controller.
 * @param ObjectSelectionAnchors             anchors          The area's anchor holder.
 * @param Function                           onOverlapRequest Opens the overlap picker for an Alt click with 2+ candidates.
 * @return ObjectPickController The controller.
 */
internal fun viewportObjectPick(
	areaId: String,
	session: EditorSession,
	service: PuppetViewportService,
	marquee: MarqueeSelectController<Selection>,
	anchors: ObjectSelectionAnchors,
	onOverlapRequest: (Offset, List<ObjectPickCandidate>) -> Unit,
): ObjectPickController =
	ObjectPickController(
		session = session,
		marquee = marquee,
		pickTopmost = { position -> viewportTopmostTarget(service, areaId, position, session) },
		pickStack = { position -> viewportPickStack(service, areaId, position).filter { candidate -> session.selectsWhole(candidate.target) } },
		onOverlapRequest = onOverlapRequest,
		placeCursor = session::setCursor2d,
		onBoxBegin = { anchors.refresh() },
	)