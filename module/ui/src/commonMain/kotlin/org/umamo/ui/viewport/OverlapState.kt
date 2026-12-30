package org.umamo.ui.viewport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import org.umamo.edit.SelectionTarget
import org.umamo.render.pick.PickCandidate
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.theme.LocalUmamoIcons
import kotlin.math.roundToInt

/**
 * A target found under the cursor by an Alt click, listed in the overlap picker.
 *
 * @property SelectionTarget target     What picking this row selects.
 * @property Float           centrality How unambiguously the click hit a drawable's art ([PickCandidate.centrality]);
 *                                      unused for deformers.
 */
class ObjectPickCandidate(
	val target: SelectionTarget,
	val centrality: Float = 0f,
)

/**
 * Art pick candidates as object pick candidates, each its drawable with its centrality.
 *
 * @return List<ObjectPickCandidate> The candidates, in the same order.
 */
internal fun List<PickCandidate>.asObjectPickCandidates(): List<ObjectPickCandidate> =
	map { candidate -> ObjectPickCandidate(SelectionTarget.Drawable(candidate.id), candidate.centrality) }

/**
 * The overlap-picker popup's state: area-local anchor, candidate rows, default highlight, and pick callback.
 */
internal data class OverlapState(
	val anchor: IntOffset,
	val entries: List<OverlapEntry>,
	val defaultIndex: Int,
	val pick: (SelectionTarget) -> Unit,
)

/**
 * Builds overlap-popup state from [candidates] at [position], pre-highlighting the first deformer or
 * else the highest-centrality drawable.
 *
 * @param PuppetViewportService     service    The service that supplies the drawable names and (cached) thumbnails.
 * @param PuppetModel               model      The model the deformer names and parts are read from.
 * @param Offset                    position   The cursor position to anchor the popup at, in area-local pixels.
 * @param List<ObjectPickCandidate> candidates The candidates under the cursor, in the stack's order.
 * @param Function                  pick       Applies the chosen target per the requesting overlay's mode.
 * @return OverlapState The popup state.
 */
internal fun overlapStateFrom(
	service: PuppetViewportService,
	model: PuppetModel,
	position: Offset,
	candidates: List<ObjectPickCandidate>,
	pick: (SelectionTarget) -> Unit,
): OverlapState {
	val firstDeformer = candidates.indexOfFirst { candidate -> candidate.target is SelectionTarget.Deformer }
	val defaultIndex =
		if (firstDeformer >= 0) {
			firstDeformer
		} else {
			candidates.indices.maxByOrNull { index -> candidates[index].centrality } ?: 0
		}

	return OverlapState(
		anchor = IntOffset(position.x.roundToInt(), position.y.roundToInt()),
		entries = candidates.map { candidate -> overlapEntryOf(service, model, candidate.target) },
		defaultIndex = defaultIndex,
		pick = pick,
	)
}

/**
 * Formats one popup row for [target] as "Name (Part)", falling back to the stable id when unnamed.
 *
 * @param PuppetViewportService service The service that supplies the drawable names and thumbnails.
 * @param PuppetModel           model   The model the deformer names and parts are read from.
 * @param SelectionTarget       target  The row's target.
 * @return OverlapEntry The row.
 */
private fun overlapEntryOf(service: PuppetViewportService, model: PuppetModel, target: SelectionTarget): OverlapEntry =
	when (target) {
		is SelectionTarget.Drawable -> {
			val drawableName = service.drawableNameFor(target.id)?.ifBlank { null } ?: target.id.raw
			val partName = service.partNameFor(target.id)?.ifBlank { null }
			OverlapEntry(target, labelOf(drawableName, partName), thumbnail = service.thumbnailFor(target.id))
		}

		is SelectionTarget.Deformer -> {
			val deformer = model.deformers.firstOrNull { candidate -> candidate.id == target.id }
			val deformerName = deformer?.name?.ifBlank { null } ?: target.id.raw
			val partName = deformer?.partId?.let { partId -> model.parts.firstOrNull { part -> part.id == partId }?.name?.ifBlank { null } }
			val icon = if (deformer is Deformer.Rotation) LocalUmamoIcons.bone else LocalUmamoIcons.warpDeformer
			OverlapEntry(target, labelOf(deformerName, partName), icon = icon)
		}

		is SelectionTarget.Part -> {
			val partName = model.parts.firstOrNull { part -> part.id == target.id }?.name?.ifBlank { null } ?: target.id.raw
			OverlapEntry(target, partName, icon = LocalUmamoIcons.part)
		}
	}

/**
 * Formats a row label as the name, with the owning part in parentheses when there is one.
 *
 * @param String  name     The entity's name.
 * @param String? partName Its part's name, or null.
 * @return String The label.
 */
private fun labelOf(name: String, partName: String?): String = if (partName != null) "$name ($partName)" else name