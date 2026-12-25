package org.umamo.ui.viewport.viewport2d

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DrawableId
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.viewport.gizmo.AltPickResolution
import org.umamo.ui.viewport.gizmo.resolveAltOverlapPick
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.PickKind

/**
 * The relation-pick overlay: while a Properties field's eyedropper is armed, this layer covers the whole
 * viewport and turns the next click into the picked entity, publishing what the pointer is over as it moves.
 * Mounted ABOVE the Object gizmo - that overlay owns the primary button in Object mode and would otherwise
 * change the selection before the pick ever saw the click.
 *
 * @param String                areaId           The viewport area this overlay covers.
 * @param PuppetViewportService service          The render service (the deformer and art hit tests, and the hover).
 * @param Function              onOverlapRequest Opens the overlap picker over an Alt click's stack of two or more targets.
 * @param Modifier              modifier         The layout modifier.
 */
@Composable
fun ViewportPickOverlay(
	areaId: String,
	service: PuppetViewportService,
	onOverlapRequest: (Offset, List<ObjectPickCandidate>) -> Unit,
	modifier: Modifier = Modifier,
) {
	val picker = LocalRelationPick.current
	val request = picker.request
	val puppet = LocalPuppet.current
	val requestOverlap by rememberUpdatedState(onOverlapRequest)

	if (request == null || puppet == null) {
		return
	}

	// Below the early return on purpose: the pick's end takes this effect out of the composition, and with it the
	// deformer hover this overlay lit, so no highlight outlives the pick.  It shows what this overlay resolves by
	// the pick's own rule and tracks no pointer, so it resolves nothing by itself.
	val deformerHover = remember(areaId, service) { DeformerHover(areaId, service) { null } }
	DisposableEffect(deformerHover, request) {
		onDispose { deformerHover.clear() }
	}

	val takesDeformers = PickKind.Deformer in request.accepts

	/**
	 * What a click on [drawableId]'s art binds: the first accepted kind it stands for, as the outliner's row for it
	 * binds (RelationPickRequest.targetFor), or null when it stands for none the pick takes.
	 *
	 * @param DrawableId drawableId The drawable whose art is under the pointer.
	 * @return SelectionTarget? The target, or null for a miss.
	 */
	fun artTarget(drawableId: DrawableId): SelectionTarget? = request.targetFor(SelectionTarget.Drawable(drawableId))

	/**
	 * The first drawn lattice or bone under [position] the pick takes, so a refused one (the owner's own) gives way
	 * to the one beneath it; null when the pick takes no deformer or none is there.  The selectability filter the
	 * Object gizmo applies is deliberately skipped - an eyedropper may bind an unselectable object.
	 *
	 * @param Offset position The pointer in the area, in pixels.
	 * @return SelectionTarget.Deformer? The deformer, or null.
	 */
	fun deformerAt(position: Offset): SelectionTarget.Deformer? {
		if (!takesDeformers) {
			return null
		}

		return deformersUnder(service, areaId, position).firstNotNullOfOrNull { deformerId ->
			SelectionTarget.Deformer(deformerId).takeIf { candidate -> request.takes(candidate) }
		}
	}

	/**
	 * What the front-most art under [position] binds ([artTarget]), or null for a miss.
	 *
	 * @param Offset position The pointer in the area, in pixels.
	 * @return SelectionTarget? The target, or null.
	 */
	fun artAt(position: Offset): SelectionTarget? = service.pickAt(areaId, position.x, position.y)?.let { drawableId -> artTarget(drawableId) }

	/**
	 * Everything an Alt click at [position] could bind, in the Object pick's stack order (deformers, then art front
	 * to back), each entry as the target the pick takes for it and each target once.
	 *
	 * @param Offset position The pointer in the area, in pixels.
	 * @return List<ObjectPickCandidate> The candidates.
	 */
	fun stackAt(position: Offset): List<ObjectPickCandidate> =
		viewportPickStack(service, areaId, position)
			.mapNotNull { candidate ->
				val target =
					when (val hit = candidate.target) {
						is SelectionTarget.Deformer -> hit.takeIf { deformer -> takesDeformers && request.takes(deformer) }
						is SelectionTarget.Drawable -> artTarget(hit.id)
						is SelectionTarget.Part -> null
					}
				target?.let { taken -> ObjectPickCandidate(taken, candidate.centrality) }
			}.distinctBy { candidate -> candidate.target }

	/**
	 * Publishes what the pointer at [position] is over, to the shell's badge and, for a lattice or a bone, as this
	 * area's deformer hover.  Only a deformer the pointer is on lights up; one reached through its art stays plain.
	 *
	 * @param Offset? position The pointer in the area, or null once it has left.
	 */
	fun hoverAt(position: Offset?) {
		val deformer = position?.let { pointer -> deformerAt(pointer) }
		picker.hover(deformer ?: position?.let { pointer -> artAt(pointer) })
		deformerHover.show(deformer?.id)
	}

	Box(
		modifier =
			modifier
				.fillMaxSize()
				.clipToBounds()
				.pointerInput(areaId, request, puppet) {
					awaitPointerEventScope {
						while (true) {
							val event = awaitPointerEvent()
							val change = event.changes.firstOrNull() ?: continue

							// Name what is under the pointer so the shell's badge can show it before the click.
							// The hit test runs per move, which is affordable because this overlay only exists
							// while a pick is armed - a deliberate, short-lived interaction.
							when (event.type) {
								PointerEventType.Move, PointerEventType.Enter -> {
									hoverAt(change.position)
								}

								PointerEventType.Exit -> {
									hoverAt(null)
								}

								else -> {}
							}

							if (event.type != PointerEventType.Press) {
								continue
							}

							if (event.buttons.isSecondaryPressed) {
								picker.cancel()
								change.consume()

								continue
							}

							if (!event.buttons.isPrimaryPressed) {
								continue
							}

							// Consume every primary press, hit or miss: the gizmo beneath must never see it, or a missed
							// pick would change the selection.  A miss leaves the pick armed to try again.
							change.consume()

							if (event.keyboardModifiers.isAltPressed) {
								when (val resolution = resolveAltOverlapPick(stackAt(change.position))) {
									is AltPickResolution.ShowOverlap -> {
										requestOverlap(change.position, resolution.candidates)
									}

									is AltPickResolution.SelectSingle -> {
										picker.resolve(resolution.target)
									}

									AltPickResolution.None -> {}
								}

								continue
							}

							(deformerAt(change.position) ?: artAt(change.position))?.let { target -> picker.resolve(target) }
						}
					}
				},
	)
}