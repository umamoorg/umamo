package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.shownSelection
import org.umamo.render.puppet.DeformerOverlay
import org.umamo.render.puppet.DeformerRole
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.visibleDeformerIds
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.workspace.PickKind
import org.umamo.ui.workspace.RelationPickRequest

/*
 * The 2D viewport's deformers: which warps the renderer draws a lattice over and which rotations it draws as bones,
 * in which role, which of them hold an unkeyed Pose-mode form, and which bones' envelopes, published to the render
 * service.  The renderer reads each one's shape off the pose it draws, so the value carries no positions but those of a
 * bone being dragged, and a pose change publishes nothing.
 */

/**
 * The deformer layer's sizes for a screen density: a 2.5 dp dot radius and a 1 dp line, in the display pixels the
 * renderer multiplies by its render scale.  The face-dot size is unused.
 *
 * @param Density density The screen density.
 * @return MeshOverlaySizes The sizes in display pixels.
 */
internal fun deformerOverlaySizes(density: Density): MeshOverlaySizes =
	with(density) {
		MeshOverlaySizes(
			vertexDotRadiusPx = 2.5.dp.toPx(),
			edgeWidthPx = 1.dp.toPx(),
			faceDotRadiusPx = 0f,
		)
	}

/**
 * The deformers the 2D viewport draws in [mode], each shown one in its selection role: a warp as its lattice, a
 * rotation as a bone.  An idle one is drawn only by an area that shows every deformer of its kind.  Edit mode draws
 * none, showing only what it edits, and Pose mode leaves the warps being posed to the session's cage, which draws
 * their points.
 *
 * While a relation pick that takes a deformer is armed, an idle deformer is listed only when the pick would bind
 * it, so one the field refuses (the owner's own subtree) is neither drawn nor hit and the ones left are the
 * choices.  A selected or active one stays whatever the pick says, so the owner's own keeps its place.
 *
 * @param EditorMode           mode           The editor mode.
 * @param Selection            selection      The object selection.
 * @param PuppetModel          model          The model.
 * @param Set<DeformerId>      shownDeformers The deformers shown after the visibility cascade ([visibleDeformerIds]).
 * @param MeshOverlaySizes     sizes          The dot and line sizes.
 * @param Set<DeformerId>      posedIds       The warps the Pose-mode session shapes, which its cage draws.
 * @param Set<DeformerId>      pendingIds     The deformers holding an unkeyed Pose-mode form, a warp's lattice or a bone's
 *                                            pivot.
 * @param RelationPickRequest? pick           The armed relation pick, or null for none.
 * @return DeformerOverlay? The deformers, or null when there is none to draw.
 */
internal fun deformerOverlayOf(
	mode: EditorMode,
	selection: Selection,
	model: PuppetModel,
	shownDeformers: Set<DeformerId>,
	sizes: MeshOverlaySizes,
	posedIds: Set<DeformerId> = emptySet(),
	pendingIds: Set<DeformerId> = emptySet(),
	pick: RelationPickRequest? = null,
): DeformerOverlay? {
	if (mode == EditorMode.Edit) {
		return null
	}

	val roles = LinkedHashMap<DeformerId, DeformerRole>()
	val choosing = pick?.takeIf { request -> PickKind.Deformer in request.accepts }

	for (deformer in model.deformers) {
		if (deformer.id !in shownDeformers) {
			continue
		}

		if (deformer is Deformer.Warp && mode == EditorMode.Pose && deformer.id in posedIds) {
			continue
		}

		val target = SelectionTarget.Deformer(deformer.id)
		val role =
			when {
				selection.active == target -> DeformerRole.Active
				target in selection -> DeformerRole.Selected
				else -> DeformerRole.Idle
			}

		if (role == DeformerRole.Idle && choosing != null && !choosing.takes(target)) {
			continue
		}

		roles[deformer.id] = role
	}

	if (roles.isEmpty()) {
		return null
	}

	return DeformerOverlay(roles, sizes, pendingIds.filterTo(HashSet()) { deformerId -> deformerId in roles })
}

/**
 * Publishes the deformer overlay to [service] for as long as it runs, only when the deformers it lists, their
 * roles, their pending marks, the envelopes, or the sizes change, so an edit that moves art or a pose change publishes
 * nothing.
 *
 * @param PuppetViewportService      service The render service to publish to.
 * @param EditorSession              session The session to derive from.
 * @param Flow<MeshOverlaySizes>     sizes   The layer's sizes, re-emitted when the density changes.
 * @param Flow<RelationPickRequest?> picks   The armed relation pick, re-emitted as one arms or ends.
 * @param OverlayDemand              demand  Which overlays any 2D area shows.
 * @param Flow<CageDragPreview?>     drag    What an edit in flight previews on the bones, or null for none.
 */
internal suspend fun publishDeformerOverlay(
	service: PuppetViewportService,
	session: EditorSession,
	sizes: Flow<MeshOverlaySizes>,
	picks: Flow<RelationPickRequest?>,
	demand: OverlayDemand,
	drag: Flow<CageDragPreview?>,
) {
	val envelopeViews = BoneEnvelopeViews()
	val shownModels = session.model.map { model -> model to model.visibleDeformerIds() }
	// A drag of a lattice's points changes nothing here.
	val boneDrags = drag.distinctUntilChanged { previous, next -> previous?.bones === next?.bones && previous?.envelopes === next?.envelopes }
	val elementParts =
		combine(session.meshSelection, session.pendingDeformerForms, demand.wanted(OverlayToggle.BoneEnvelopes), boneDrags) { meshSelection, pending, showsEnvelopes, boneDrag ->
			ElementParts(meshSelection, pending.deformerIds, showsEnvelopes, boneDrag)
		}
	val sizesAndPick = combine(sizes, picks) { layerSizes, pick -> layerSizes to pick }
	// A live circle stroke stands in for the selection, so a lattice or a bone lights as the brush paints it.
	val shownSelections = combine(session.selection, session.previewSelection, ::shownSelection)
	combine(session.mode, shownSelections, shownModels, sizesAndPick, elementParts) { mode, selection, (model, shownDeformers), (layerSizes, pick), elements ->
		val deformers = deformerOverlayOf(mode, selection, model, shownDeformers, layerSizes, elements.selection.deformerIds.toHashSet(), elements.pendingIds, pick)
		val roles = deformers?.roles.orEmpty()
		val envelopes = envelopeViews.viewsOf(mode, roles, elements.selection.boneIds, model, elements.showsEnvelopes, elements.drag)

		if (envelopes.isEmpty()) deformers else DeformerOverlay(roles, layerSizes, deformers?.pendingIds.orEmpty(), envelopes)
	}
		.distinctUntilChanged { previous, next -> sameDeformerOverlay(previous, next) }
		.collect { overlay -> service.setDeformerOverlay(overlay) }
}

/**
 * What the overlay reads of the elements being edited and posed, taken together.
 *
 * @property MeshSelection    selection      The element selection, whose lattices and bones the cage draws.
 * @property Set<DeformerId>  pendingIds     The deformers holding an unkeyed Pose-mode form.
 * @property Boolean          showsEnvelopes Whether some area shows bone envelopes.
 * @property CageDragPreview? drag           What an edit in flight previews on the bones, or null for none.
 */
private class ElementParts(
	val selection: MeshSelection,
	val pendingIds: Set<DeformerId>,
	val showsEnvelopes: Boolean,
	val drag: CageDragPreview?,
)

/**
 * Whether two deformer overlays draw the same: the same deformers, in the same roles, with the same pending marks and
 * envelopes, at the same sizes.
 *
 * @param DeformerOverlay? previous The published value.
 * @param DeformerOverlay? next     The new one.
 * @return Boolean True when publishing [next] would change nothing.
 */
private fun sameDeformerOverlay(previous: DeformerOverlay?, next: DeformerOverlay?): Boolean {
	if (previous == null || next == null) {
		return previous == null && next == null
	}

	return previous.roles == next.roles && previous.sizes == next.sizes && previous.pendingIds == next.pendingIds && previous.envelopes == next.envelopes
}