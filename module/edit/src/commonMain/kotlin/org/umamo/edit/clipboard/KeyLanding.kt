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
 * @property CopiedKeys      keys        The keys.
 * @property KeyformTrackRef track       The track that is to get them.
 * @property ParameterId     parameterId The parameter that is to get them.
 */
class KeyLanding(
	val keys: CopiedKeys,
	val track: KeyformTrackRef,
	val parameterId: ParameterId,
)

/**
 * Where pasted keys go.
 *
 * To the tracks they came from, unless all are of one object and other objects were selected after the copy: then to the
 * same track of each selected object.  A selection that is still the one the copy was made under says nothing about the
 * keys, because clicking a key does not select its object.  A glue cannot be selected, so its keys always go back to it.
 *
 * On the parameter they came from, unless all are of one parameter and only others are targeted: then on the active one.
 *
 * @param KeyCopy              copy       The copied keys.
 * @param Set<SelectionTarget> selection  The selected objects.
 * @param ParameterSelection   parameters The targeted parameters.
 * @return List<KeyLanding> Every place the keys are meant for, those that turn out not to take them included.
 */
fun keyLandingsFor(copy: KeyCopy, selection: Set<SelectionTarget>, parameters: ParameterSelection): List<KeyLanding> {
	val sourceOwner = copy.keys.map { keys -> keys.track.owner }.distinct().singleOrNull()
	val sourceParameter = copy.keys.map { keys -> keys.parameter.id }.distinct().singleOrNull()
	val goesToSelection = sourceOwner != null && sourceOwner !is KeyformOwner.Glue && selection.isNotEmpty() && selection != copy.selection
	val otherParameter = if (sourceParameter == null || sourceParameter in parameters.ids) null else parameters.active

	return copy.keys.flatMap { keys ->
		val tracks = if (goesToSelection) selection.map { target -> keys.track.ofOwner(target.keyformOwner) } else listOf(keys.track)

		tracks.map { track -> KeyLanding(keys, track, otherParameter ?: keys.parameter.id) }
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