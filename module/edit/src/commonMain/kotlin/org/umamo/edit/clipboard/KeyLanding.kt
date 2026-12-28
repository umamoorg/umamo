package org.umamo.edit.clipboard

import org.umamo.edit.ParameterSelection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.ParameterId

/**
 * Where the keys copied from one track are to go.
 *
 * @property CopiedKeys        keys        The keys.
 * @property KeyformTrackRef   track       The track that is to get them.
 * @property ParameterId       parameterId The parameter that is to get them.
 * @property Boolean           isOwnTrack  Whether that is the very track they were copied from, and not one that only has
 *   the same id in another document.
 * @property KeyLeftOutReason? refusal     Why they go nowhere, or null when it is up to the track and the parameter.
 */
class KeyLanding(
	val keys: CopiedKeys,
	val track: KeyformTrackRef,
	val parameterId: ParameterId,
	val isOwnTrack: Boolean,
	val refusal: KeyLeftOutReason? = null,
)

/**
 * Where pasted keys go.
 *
 * To the tracks they came from, unless all are of one object and other objects were selected after the copy: then to the
 * same track of each selected object.  A selection that is still the one the copy was made under says nothing about the
 * keys, because clicking a key does not select its object.  The objects Paste was picked on take the place of the
 * selection, whatever it was.  A glue cannot be selected, so its keys always go back to it.
 *
 * In another document the objects they came from are not there, so they go to the selected ones, whatever was selected at
 * the copy.  Keys of one object go to each of them.  Keys of several go to those with the same ids, which is all there is
 * to tell which gets which by, and the others are left out.
 *
 * On the parameter they came from, unless all are of one parameter and only others are targeted: then on the active one.
 *
 * @param KeyCopy              copy                The copied keys.
 * @param Set<SelectionTarget> selection           The selected objects.
 * @param ParameterSelection   parameters          The targeted parameters.
 * @param Set<SelectionTarget> clicked             The objects Paste was picked on, empty when it was picked on none.
 * @param Boolean              fromAnotherDocument Whether the keys were copied in another document.
 * @return List<KeyLanding> Every place the keys are meant for, those that turn out not to take them included.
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

/** The selected object as the owner of its tracks. */
private val SelectionTarget.keyformOwner: KeyformOwner
	get() =
		when (this) {
			is SelectionTarget.Drawable -> KeyformOwner.Drawable(id)
			is SelectionTarget.Part -> KeyformOwner.Part(id)
			is SelectionTarget.Deformer -> KeyformOwner.Deformer(id)
		}

/**
 * The same track of [owner]: its shape for a shape, and its channel for a channel.
 *
 * @param KeyformOwner owner The entity.
 * @return KeyformTrackRef Its track, which it may not have.
 */
private fun KeyformTrackRef.ofOwner(owner: KeyformOwner): KeyformTrackRef =
	when (this) {
		is KeyformTrackRef.Channel -> KeyformTrackRef.Channel(KeyableTarget(owner, target.channel))
		is KeyformTrackRef.Geometry -> KeyformTrackRef.Geometry(owner)
	}