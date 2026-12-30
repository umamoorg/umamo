package org.umamo.edit.clipboard

import org.umamo.edit.ParameterSelection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.ParameterId

/**
 * Destination resolved for one [CopiedKeys] entry.
 *
 * @property CopiedKeys        keys        Source keys.
 * @property KeyformTrackRef   track       Target track.
 * @property ParameterId       parameterId Target parameter.
 * @property Boolean           isOwnTrack  Whether [track] is the exact source track in the same document.
 * @property KeyLeftOutReason? refusal     Pre-computed refusal reason, or null if eligible for paste validation.
 */
class KeyLanding(
	val keys: CopiedKeys,
	val track: KeyformTrackRef,
	val parameterId: ParameterId,
	val isOwnTrack: Boolean,
	val refusal: KeyLeftOutReason? = null,
)

/**
 * Resolves destination tracks and parameters for pasted keys.
 *
 * Keys from a single non-glue owner redirect to newly selected or [clicked] objects.  An unchanged selection in the same
 * document is ignored because clicking a key does not select its owner.  Keys from another document require explicit
 * selection, matching by id when multiple owners were copied.  Keys from a single parameter redirect to the active
 * parameter when the source parameter is not targeted.
 *
 * @param KeyCopy              copy                Copied keys.
 * @param Set<SelectionTarget> selection           Currently selected objects.
 * @param ParameterSelection   parameters          Targeted parameters.
 * @param Set<SelectionTarget> clicked             Objects targeted by the context menu, or empty.
 * @param Boolean              fromAnotherDocument Whether [copy] originated in another document.
 * @return List<KeyLanding> Resolved destinations, including refused entries.
 */
fun keyLandingsFor(
	copy: KeyCopy,
	selection: Set<SelectionTarget>,
	parameters: ParameterSelection,
	clicked: Set<SelectionTarget> = emptySet(),
	fromAnotherDocument: Boolean = false,
): List<KeyLanding> {
	val sourceOwner = copy.keys.map { keys -> keys.track.owner }.distinct().singleOrNull()
	val sourceParameter = copy.keys.map { keys -> keys.parameter.id }.distinct().singleOrNull()
	val selectedSince = if (selection == copy.selection && !fromAnotherDocument) emptySet() else selection
	val chosen = clicked.ifEmpty { selectedSince }.map { target -> target.keyformOwner }
	val goesToChosen = sourceOwner != null && sourceOwner !is KeyformOwner.Glue && chosen.isNotEmpty()
	val otherParameter = if (sourceParameter == null || sourceParameter in parameters.ids) null else parameters.active

	return copy.keys.flatMap { keys ->
		val parameterId = otherParameter ?: keys.parameter.id

		when {
			goesToChosen -> chosen.map { owner -> KeyLanding(keys, keys.track.ofOwner(owner), parameterId, isOwnTrack = owner == sourceOwner && !fromAnotherDocument) }
			fromAnotherDocument -> listOf(KeyLanding(keys, keys.track, parameterId, isOwnTrack = false, refusal = if (keys.track.owner in chosen) null else KeyLeftOutReason.NotSelected))
			else -> listOf(KeyLanding(keys, keys.track, parameterId, isOwnTrack = true))
		}
	}
}

/** This selection target as a [KeyformOwner]. */
val SelectionTarget.keyformOwner: KeyformOwner
	get() =
		when (this) {
			is SelectionTarget.Drawable -> KeyformOwner.Drawable(id)
			is SelectionTarget.Part -> KeyformOwner.Part(id)
			is SelectionTarget.Deformer -> KeyformOwner.Deformer(id)
		}

/**
 * Returns the corresponding track reference owned by [owner].
 *
 * @param KeyformOwner owner New track owner.
 * @return KeyformTrackRef Track reference under [owner].
 */
private fun KeyformTrackRef.ofOwner(owner: KeyformOwner): KeyformTrackRef =
	when (this) {
		is KeyformTrackRef.Channel -> KeyformTrackRef.Channel(KeyableTarget(owner, target.channel))
		is KeyformTrackRef.Geometry -> KeyformTrackRef.Geometry(owner)
	}