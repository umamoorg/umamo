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
 * The world point each selectable object is boxed and brushed by: the single source the Object
 * overlay's box and circle selection read.  That is each shown drawable's world centroid and each drawn
 * deformer's center (see [viewportSelectionAnchors]), snapshotted when a select gesture starts.
 *
 * One instance per area: the marquee, the pick controller, and the armed box all refresh and read this
 * same holder, so a snapshot any of them takes is the one the others test against.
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
 * The anchors box and circle select test in [areaId]: the center of each deformer the area draws and each shown
 * drawable's world centroid ([visibleDrawableIds]), of the kinds [session] selects whole where it stands
 * ([selectsWhole]) - every kind in Object mode, the bones alone while bones are posed.
 *
 * @param PuppetViewportService service The render service.
 * @param String                areaId  The area.
 * @param EditorSession         session The session, whose mode decides which kinds a region takes.
 * @return Map<SelectionTarget, FloatArray> The anchors, the deformers first.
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
 * What a plain click at [position] in [areaId] takes: the first deformer whose drawn lattice or bone is under it
 * ([clickableDeformerUnder]), and failing that, the front-most drawable's art where the session selects art whole.
 * A locked deformer is passed over, so the click reaches what is under it.
 *
 * @param PuppetViewportService service  The render service (the deformer and raster picks).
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
 * The deformer a click at [position] in [areaId] takes by its drawn lattice or bone: the first one under the pointer
 * that can be selected and that [session] selects whole where it stands, so a locked one, and in Pose mode a
 * lattice, is passed over for what is under it.  The one rule a click and the hover before it read
 * ([DeformerHover]), so what lights up is what a click there takes.
 *
 * @param PuppetViewportService service  The render service.
 * @param String                areaId   The area.
 * @param Offset                position The pointer in area-local pixels.
 * @param EditorSession         session  The session, whose mode decides which kinds a click takes.
 * @return DeformerId? The deformer, or null when none a click takes is under the pointer.
 */
internal fun clickableDeformerUnder(service: PuppetViewportService, areaId: String, position: Offset, session: EditorSession): DeformerId? =
	selectableDeformerTargets(deformersUnder(service, areaId, position), session.model.value).firstOrNull { target -> session.selectsWhole(target) }?.id

/**
 * The deformer Alt+Q switches to at [position] in [areaId] while a lattice is posed: the first one under the pointer
 * that can be selected, a lattice or a bone.  What the hover shows there, since no click takes a whole deformer
 * while the lattice's points are what is picked.
 *
 * @param PuppetViewportService service  The render service.
 * @param String                areaId   The area.
 * @param Offset                position The pointer in area-local pixels.
 * @param PuppetModel           model    The model the selectable flags live in.
 * @return DeformerId? The deformer, or null when no selectable one is under the pointer.
 */
internal fun selectableDeformerUnder(service: PuppetViewportService, areaId: String, position: Offset, model: PuppetModel): DeformerId? =
	selectableDeformerTargets(deformersUnder(service, areaId, position), model).firstOrNull()?.id

/**
 * The deformers whose drawn lattice or bone lies under [position] in [areaId], best first, at the viewport's pick
 * radii: a drawn dot within [HIT_RADIUS_PX], else a drawn line within [DEFORMER_LINE_HIT_RADIUS_PX], else the
 * inside of a bone's body.  An idle lattice offers its corners and outer edges, any other its every control point
 * and grid line.  Every click and hover that can land on a deformer reads these radii here.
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
 * This viewport's object marquee (see objectMarquee): a stamp paints objects by their anchors, a box encloses
 * them by their anchors, a stroke refreshes the anchors as it begins, and the live stroke shows in the viewport.  The
 * overlay holds one per area, so every callback reads the session and [anchors] when it runs.
 *
 * @param EditorSession          session The session owning the object selection and the armed tool.
 * @param ObjectSelectionAnchors anchors The area's anchor holder.
 * @return MarqueeSelectController<Selection> The marquee.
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
 * The idle click-pick / box flow over whole objects (press rubber-bands, sub-threshold release picks,
 * Alt resolves the overlap stack, Shift+RightClick places the 2D cursor), bound to this viewport's deformer
 * and raster pickers ([viewportTopmostTarget], [viewportPickStack]) and its anchor snapshot, each kept to the
 * kinds the session selects whole where it stands; see ObjectPickController.
 *
 * @param String                             areaId           The overlay's area (the pick target).
 * @param EditorSession                      session          The session owning the selection and the cursor.
 * @param PuppetViewportService              service          The render service (the deformer and raster picks).
 * @param MarqueeSelectController<Selection> marquee          The area's marquee.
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