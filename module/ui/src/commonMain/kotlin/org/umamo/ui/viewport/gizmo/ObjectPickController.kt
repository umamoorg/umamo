package org.umamo.ui.viewport.gizmo

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionOps
import org.umamo.edit.SelectionTarget
import org.umamo.edit.brush.BrushDab
import org.umamo.edit.structure.selectableOf
import org.umamo.render.ViewportCamera
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.ObjectPickCandidate

/**
 * Resolves a primary click against the object selection.  A modified hit toggles membership, a plain
 * hit replaces, a modified miss keeps the selection, and a plain miss clears it.
 *
 * @param Selection        current          The committed object selection.
 * @param SelectionTarget? target           The selectable target under the cursor, or null on empty canvas.
 * @param Boolean          toggleMembership True when a membership modifier (Shift / Ctrl / Meta) is held.
 * @return Selection The selection the click produces.
 */
internal fun resolveObjectClickSelection(
	current: Selection,
	target: SelectionTarget?,
	toggleMembership: Boolean,
): Selection =
	when {
		target != null && toggleMembership -> SelectionOps.toggle(current, target)
		target != null -> SelectionOps.replace(target)
		toggleMembership -> current
		else -> SelectionOps.clear()
	}

/** The outcome of an Alt click over a candidate stack: open the overlap picker, select directly, or nothing. */
internal sealed class AltPickResolution {
	/** Two or more candidates are stacked under the cursor: the overlap picker disambiguates. */
	class ShowOverlap(val candidates: List<ObjectPickCandidate>) : AltPickResolution()

	/** Exactly one candidate: select it directly, no picker needed. */
	class SelectSingle(val target: SelectionTarget) : AltPickResolution()

	/** Empty canvas: the selection stays as-is (Alt is the disambiguate gesture, not a clear). */
	object None : AltPickResolution()
}

/**
 * Resolves an Alt click over the (already selectable-filtered) candidate stack under the cursor.
 *
 * @param List<ObjectPickCandidate> candidates The selectable candidates under the cursor, in the stack's order.
 * @return AltPickResolution What the click does.
 */
internal fun resolveAltOverlapPick(candidates: List<ObjectPickCandidate>): AltPickResolution =
	when {
		candidates.size > 1 -> AltPickResolution.ShowOverlap(candidates)
		candidates.size == 1 -> AltPickResolution.SelectSingle(candidates.first().target)
		else -> AltPickResolution.None
	}

/**
 * Resolves a finished box drag against the object selection, additive (Shift) or replacing: the one rule
 * for every surface that boxes whole objects.
 *
 * @param Selection             current  The committed object selection.
 * @param List<SelectionTarget> enclosed The enclosed, selectable targets in enclosure order.
 * @param Boolean               additive True when Shift extends the selection.
 * @return Selection The selection the box produces.
 */
internal fun resolveObjectBoxSelection(
	current: Selection,
	enclosed: List<SelectionTarget>,
	additive: Boolean,
): Selection =
	if (additive) {
		Selection(current.targets + enclosed, enclosed.lastOrNull() ?: current.active)
	} else {
		Selection(enclosed.toSet(), enclosed.lastOrNull())
	}

/**
 * Adds or removes the selectable objects a circle stroke's [dabs] cover, applied in order so the last object reached
 * becomes active: the one rule for every surface that paints whole objects.  Returns [working] unchanged if no dab
 * covers anything.
 *
 * @param Selection      working   The stroke's working selection.
 * @param Boolean        erasing   True when the stroke removes what it paints.
 * @param List<BrushDab> dabs      The dabs, in order.
 * @param PuppetModel    model     The model the selectable filter reads.
 * @param Function       coveredBy The objects one dab covers, unfiltered.
 * @return Selection The painted working selection.
 */
internal fun paintObjects(
	working: Selection,
	erasing: Boolean,
	dabs: List<BrushDab>,
	model: PuppetModel,
	coveredBy: (BrushDab) -> Collection<SelectionTarget>,
): Selection =
	dabs.fold(working) { painted, dab ->
		val covered = coveredBy(dab).filter { target -> model.selectableOf(target) }

		if (covered.isEmpty()) {
			painted
		} else if (erasing) {
			val remaining = painted.targets - covered.toSet()
			Selection(remaining, painted.active?.takeIf { it in remaining } ?: remaining.lastOrNull())
		} else {
			Selection(painted.targets + covered, covered.last())
		}
	}

/**
 * Returns the selectable drawables among [ids] as selection targets, preserving order.
 *
 * @param Iterable<DrawableId> ids   The drawables a region enclosed.
 * @param PuppetModel          model The model holding the selectable flags.
 * @return List<SelectionTarget.Drawable> The selectable ones, in the order given.
 */
internal fun selectableDrawableTargets(ids: Iterable<DrawableId>, model: PuppetModel): List<SelectionTarget.Drawable> =
	ids.map { drawableId -> SelectionTarget.Drawable(drawableId) }.filter { target -> model.selectableOf(target) }

/**
 * Returns the selectable warps among [ids] as selection targets, preserving order.
 *
 * @param Iterable<DeformerId> ids   The warps a region enclosed or a click hit.
 * @param PuppetModel          model The model holding the selectable flags.
 * @return List<SelectionTarget.Deformer> The selectable ones, in the order given.
 */
internal fun selectableDeformerTargets(ids: Iterable<DeformerId>, model: PuppetModel): List<SelectionTarget.Deformer> =
	ids.map { deformerId -> SelectionTarget.Deformer(deformerId) }.filter { target -> model.selectableOf(target) }

/**
 * Builds the marquee (box and circle) controller over the session's object selection.
 * [paintDabs] has no default so a new surface cannot accidentally turn the circle tool into a no-op.
 *
 * @param EditorSession      session       The session owning the object selection and armed tool.
 * @param BrushSettingsStore brushSettings Application brush settings supplying the circle radius.
 * @param Function           paintDabs     Applies a batch of circle-stroke dabs (working, erasing, dabs).
 * @param Function           applyBox      Applies a finished box drag (start, end, additive, camera, size).
 * @param Function           onStrokeBegin Runs before the first dab of a stroke.
 * @param Function           previewStroke Publishes the live stroke, and null when it ends.
 * @return MarqueeSelectController<Selection> The marquee controller.
 */
internal fun objectMarquee(
	session: EditorSession,
	brushSettings: BrushSettingsStore,
	paintDabs: (Selection, Boolean, List<BrushDab>) -> Selection,
	applyBox: (Offset, Offset, Boolean, ViewportCamera, IntSize) -> Unit,
	onStrokeBegin: () -> Unit = {},
	previewStroke: (Selection?) -> Unit = {},
): MarqueeSelectController<Selection> =
	MarqueeSelectController(
		brushSettings = brushSettings,
		seedStroke = { session.selection.value },
		paintDabs = paintDabs,
		commitStroke = { stroke -> session.setSelection(stroke) },
		applyBox = applyBox,
		clearTool = { session.clearSelectTool() },
		onStrokeBegin = onStrokeBegin,
		previewStroke = previewStroke,
		setGestureActive = { active -> session.setViewportGestureActive(active) },
	)

/**
 * Pointer flow for object-selecting surfaces (2D viewport Object mode and the UV editor).
 * Combines box select with sub-threshold click picking via caller-supplied pickers.
 *
 * @param EditorSession                      session          The session owning the model, object selection, and gesture-active flag.
 * @param MarqueeSelectController<Selection> marquee          The box controller used for rubber-banding.
 * @param Function                           pickTopmost      Unfiltered topmost target at an area-local point, or null.
 * @param Function                           pickStack        Unfiltered candidate stack at an area-local point, in priority order.
 * @param Function                           onOverlapRequest Opens the overlap picker for an Alt click with 2+ candidates.
 * @param Function                           placeCursor      Places the space's cursor at a Shift+RightClick.
 * @param Function                           onBoxBegin       Runs when a rubber-band press begins.
 */
internal class ObjectPickController(
	private val session: EditorSession,
	marquee: MarqueeSelectController<Selection>,
	private val pickTopmost: (Offset) -> SelectionTarget?,
	private val pickStack: (Offset) -> List<ObjectPickCandidate>,
	private val onOverlapRequest: (Offset, List<ObjectPickCandidate>) -> Unit,
	placeCursor: (Float, Float) -> Unit,
	onBoxBegin: () -> Unit = {},
) {
	// The box gesture, with the object click as its sub-threshold release.
	private val boxFlow =
		BoxSelectFlow(
			session = session,
			marquee = marquee,
			placeCursor = placeCursor,
			onClick = { event, change ->
				val modifiers = event.keyboardModifiers
				applyClickPick(
					position = change.position,
					toggleMembership = modifiers.isCtrlPressed || modifiers.isMetaPressed || modifiers.isShiftPressed,
					alt = modifiers.isAltPressed,
				)
			},
			onBoxBegin = onBoxBegin,
		)

	/**
	 * Handles one pointer event while no transform or circle tool owns the area: the box select, armed or
	 * not, and the click pick.
	 *
	 * @param PointerEvent       event  The full pointer event (buttons and modifiers).
	 * @param PointerInputChange change The event's first change (position and consumption).
	 * @param Boolean            armed  True while Box select is armed in this area.
	 * @param ViewportCamera     camera The area camera.
	 * @param IntSize            size   The area size in pixels.
	 */
	fun handleEvent(event: PointerEvent, change: PointerInputChange, armed: Boolean, camera: ViewportCamera, size: IntSize) {
		boxFlow.handleEvent(event, change, armed, camera, size)
	}

	/**
	 * Abandons any in-flight box drag without modifying the selection.  Safe to call when idle.
	 */
	fun cancel() {
		boxFlow.cancel()
	}

	/**
	 * Applies the sub-threshold click, an Alt click resolving the candidate stack and a plain one what the
	 * surface puts first; unselectable targets are excluded from both.
	 *
	 * @param Offset  position         The click position in area-local pixels.
	 * @param Boolean toggleMembership True when a membership modifier (Shift / Ctrl / Meta) is held.
	 * @param Boolean alt              True when Alt is held (the disambiguate gesture).
	 */
	private fun applyClickPick(position: Offset, toggleMembership: Boolean, alt: Boolean) {
		val model = session.model.value

		if (alt) {
			val candidates = pickStack(position).filter { candidate -> model.selectableOf(candidate.target) }

			when (val resolution = resolveAltOverlapPick(candidates)) {
				is AltPickResolution.ShowOverlap -> {
					onOverlapRequest(position, resolution.candidates)
				}

				is AltPickResolution.SelectSingle -> {
					session.setSelection(SelectionOps.replace(resolution.target))
				}

				AltPickResolution.None -> {}
			}

			return
		}

		val hit = pickTopmost(position)?.takeIf { target -> model.selectableOf(target) }
		session.setSelection(resolveObjectClickSelection(current = session.selection.value, target = hit, toggleMembership = toggleMembership))
	}
}