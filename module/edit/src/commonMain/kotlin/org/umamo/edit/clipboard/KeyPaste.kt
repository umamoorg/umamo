package org.umamo.edit.clipboard

import org.umamo.edit.Pose
import org.umamo.edit.keyform.TrackForms
import org.umamo.edit.keyform.trackFormsOf
import org.umamo.edit.parameter.isAnimatable
import org.umamo.runtime.eval.EPS_KEY
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.keyform.FormInterpolator
import org.umamo.runtime.keyform.axisIndexOf
import org.umamo.runtime.keyform.isDense
import org.umamo.runtime.keyform.nearestKeyIndex
import org.umamo.runtime.keyform.withAxisCollapsedKeepingCell
import org.umamo.runtime.keyform.withAxisSeeded
import org.umamo.runtime.keyform.withKeyInserted
import org.umamo.runtime.keyform.withKeyRemoved
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.channelGridsOf

/**
 * Where along the parameter pasted keys land.
 *
 * @property String choiceKey The key the strip's Position row stores for it.
 */
enum class KeyPastePosition(val choiceKey: String) {
	/** The first key at the parameter's current value, and the rest at their distances from it. */
	AtPlayhead("atPlayhead"),

	/** Each key at the value it was copied from. */
	OriginalValues("originalValues"),

	/**
	 * Each key as far along the parameter's range as it was along the one it was copied from, the minimum at the minimum
	 * and the maximum at the maximum.  The defaults need not meet, so the pose at rest can change.
	 */
	ScaleToRange("scaleToRange"),
}

/**
 * What a paste does with the keys a track already has.  One right where a pasted key lands is overwritten either way.
 *
 * @property String choiceKey The key the strip's Merge row stores for it.
 */
enum class KeyPasteMerge(val choiceKey: String) {
	/** The others stay. */
	Mix("mix"),

	/** The ones between the first and the last pasted key are removed. */
	ReplaceRange("replaceRange"),
}

/** Why a copied key was not pasted. */
enum class KeyLeftOutReason {
	/** It would land outside the parameter's range, where no pose could reach it. */
	OutOfRange,

	/** The object is gone. */
	ObjectGone,

	/** The keys are from another document, and none of the selected objects has the id of theirs. */
	NotSelected,

	/** The parameter is gone. */
	ParameterGone,

	/** The keys are from another document, and the parameter by that id is a blend shape's here and was not there, or the other way around. */
	OtherParameterKind,

	/** The object has no such value, or no shape at all. */
	NoSuchTrack,

	/** The object has another number of points, another lattice size, or another kind of shape. */
	OtherShape,

	/** The object has another parent, so its stored positions are measured from something else. */
	OtherParent,

	/** The parameter has no range, or one of the two tracks has holes in its grid. */
	NotKeyable,

	/** Another of the pasted keys lands so close to it that no pose could tell the two apart. */
	TooClose,
}

/**
 * Keys that were not pasted.
 *
 * @property KeyLanding       landing Where they were meant to go.
 * @property Int              count   How many they are.
 * @property KeyLeftOutReason reason  Why.
 */
class KeysLeftOut(val landing: KeyLanding, val count: Int, val reason: KeyLeftOutReason)

/**
 * A parameter the copied keys vary with and the track they went to does not.  They were read at the one value the
 * parameter was at when they were copied.
 *
 * @property KeyLanding  landing     Where the keys went.
 * @property ParameterId parameterId The parameter.
 * @property Float       value       What it was at.
 */
class KeysReadAtValue(val landing: KeyLanding, val parameterId: ParameterId, val value: Float)

/**
 * What a paste of keys did.
 *
 * @property PuppetModel           model       The model with the keys in it, or the one it was run on when they change nothing.
 * @property List                  landed      Each pasted key as its track, its parameter, and its ordinal there.
 * @property List<KeysLeftOut>     leftOut     The keys that were not pasted.
 * @property List<KeysReadAtValue> readAtValue The parameters whose effect on the copied keys was not carried over.
 */
class PastedKeys(
	val model: PuppetModel,
	val landed: List<Triple<KeyformTrackRef, Parameter, Int>>,
	val leftOut: List<KeysLeftOut>,
	val readAtValue: List<KeysReadAtValue>,
)

/**
 * Pastes copied keys where [landings] says.
 *
 * On the track and the parameter they were copied from, a key is put back as it was, at every key of the track's other
 * parameters.  On another parameter of that track, and for a shape on another object, what is added is the change the key
 * makes: how it differs from the copied track at the parameter's default.  So what the track already does with its other
 * parameters stays, and another object keeps its place.  Any other value on another object is the copied one, because a
 * copied show or hide has to show or hide whatever the object did before.  An object of another document is another
 * object, also when it has the same id.
 *
 * @param KeyCopy          copy     The copied keys.
 * @param List<KeyLanding> landings Where they are to go ([keyLandingsFor]).
 * @param Pose             playhead The pose the editor shows.
 * @param KeyPastePosition position Where along the parameter they land.
 * @param KeyPasteMerge    merge    What happens to the keys already there.
 * @return PastedKeys What the paste did.
 */
fun PuppetModel.withKeysPasted(
	copy: KeyCopy,
	landings: List<KeyLanding>,
	playhead: Pose,
	position: KeyPastePosition = KeyPastePosition.AtPlayhead,
	merge: KeyPasteMerge = KeyPasteMerge.Mix,
): PastedKeys {
	val firstValues = copy.keys.groupBy { keys -> keys.parameter.id }.mapValues { (_, group) -> group.minOf { keys -> keys.values.first() } }
	val playheadAt = poseValueLookup(playhead)
	val landed = ArrayList<Triple<KeyformTrackRef, Parameter, Int>>()
	val leftOut = ArrayList<KeysLeftOut>()
	val readAtValue = ArrayList<KeysReadAtValue>()
	var working = this

	for (landing in landings) {
		val parameter = parameters.firstOrNull { candidate -> candidate.id == landing.parameterId }
		val forms = working.trackFormsOf(landing.track)
		val refusal = working.refusalOf(landing, parameter, forms)

		if (refusal != null || parameter == null || forms == null) {
			leftOut.add(KeysLeftOut(landing, landing.keys.values.size, refusal ?: KeyLeftOutReason.NotKeyable))

			continue
		}

		val firstValue = firstValues.getValue(landing.keys.parameter.id)
		val destinations =
			landing.keys.values.mapNotNull { value ->
				val wanted =
					when (position) {
						// Measured from the playhead, so the first key lands exactly on it.
						KeyPastePosition.AtPlayhead -> playheadAt(parameter.id) + (value - firstValue)

						KeyPastePosition.OriginalValues -> value

						KeyPastePosition.ScaleToRange -> parameter.valueScaledFrom(landing.keys.parameter, value)
					}

				parameter.valueInRange(wanted)?.let { destination -> value to destination }
			}
		val outOfRange = landing.keys.values.size - destinations.size

		if (outOfRange > 0) {
			leftOut.add(KeysLeftOut(landing, outOfRange, KeyLeftOutReason.OutOfRange))
		}

		if (destinations.isEmpty()) {
			continue
		}

		val pasted = forms.keysPasted(copy, landing, parameter, destinations, merge)

		if (pasted == null) {
			leftOut.add(KeysLeftOut(landing, destinations.size, KeyLeftOutReason.NotKeyable))

			continue
		}

		val tooClose = destinations.size - pasted.keyIndices.size

		if (tooClose > 0) {
			leftOut.add(KeysLeftOut(landing, tooClose, KeyLeftOutReason.TooClose))
		}

		working = pasted.model ?: working
		pasted.keyIndices.forEach { keyIndex -> landed.add(Triple(landing.track, parameter, keyIndex)) }
		pasted.readAtCopy.forEach { parameterId -> readAtValue.add(KeysReadAtValue(landing, parameterId, copy.pose.getValue(parameterId))) }
	}

	return PastedKeys(working, landed, leftOut, readAtValue)
}

/**
 * Why the keys of [landing] cannot go where it says at all, or null when they can.
 *
 * @param KeyLanding     landing   The landing.
 * @param Parameter?     parameter Its parameter in this model, or null when it is gone.
 * @param TrackForms<*>? forms     Its track in this model, or null when there is none.
 * @return KeyLeftOutReason? The reason, or null.
 */
private fun PuppetModel.refusalOf(landing: KeyLanding, parameter: Parameter?, forms: TrackForms<*>?): KeyLeftOutReason? {
	val copiedFit = landing.keys.fit
	val fit = shapeFitOf(landing.track.owner)

	return when {
		landing.refusal != null -> landing.refusal
		channelGridsOf(landing.track.owner) == null -> KeyLeftOutReason.ObjectGone
		parameter == null -> KeyLeftOutReason.ParameterGone
		parameter.id == landing.keys.parameter.id && parameter.kind != landing.keys.parameter.kind -> KeyLeftOutReason.OtherParameterKind
		forms == null || (forms.grid == null && forms.unkeyedForm == null) -> KeyLeftOutReason.NoSuchTrack
		copiedFit != null && fit?.size != copiedFit.size -> KeyLeftOutReason.OtherShape
		copiedFit != null && (fit?.parent != copiedFit.parent || fit?.parentIsWarp != copiedFit.parentIsWarp) -> KeyLeftOutReason.OtherParent
		!parameter.isAnimatable || forms.grid?.isDense == false || !landing.keys.grid.isDense -> KeyLeftOutReason.NotKeyable
		else -> null
	}
}

/**
 * [value] when a key can be there.  One past an end by no more than a pose can tell apart is on it.
 *
 * @param Float value The value.
 * @return Float? The value to key, or null when it is outside the range.
 */
private fun Parameter.valueInRange(value: Float): Float? = if (value > min - EPS_KEY && value < max + EPS_KEY) value.coerceIn(min, max) else null

/**
 * The value as far along this parameter's range as [value] is along [source]'s.  Two equal ranges give [value] itself, and
 * so does a source with no range, which has nothing to scale by.
 *
 * @param Parameter source The parameter the value is of.
 * @param Float     value  The value.
 * @return Float The value on this parameter, outside its range when [value] is outside the source's.
 */
private fun Parameter.valueScaledFrom(source: Parameter, value: Float): Float {
	if (!source.isAnimatable || (source.min == min && source.max == max)) {
		return value
	}

	val fraction = (value - source.min) / (source.max - source.min)

	// Weighted this way around, both ends come out exact.
	return min * (1f - fraction) + max * fraction
}

/**
 * What a paste did to one track.
 *
 * @property PuppetModel?      model      The model with the track in it, or null when the paste changed nothing.
 * @property List<Int>         keyIndices The ordinals of the pasted keys.
 * @property List<ParameterId> readAtCopy The parameters the copied keys were read at the copy's pose for.
 */
private class TrackPaste(val model: PuppetModel?, val keyIndices: List<Int>, val readAtCopy: List<ParameterId>)

/**
 * Pastes the keys of [landing] on this track.
 *
 * @param KeyCopy       copy         The copy they are from.
 * @param KeyLanding    landing      The landing, whose shape or channel is known to fit.
 * @param Parameter     parameter    The parameter they go on.
 * @param List          destinations Each key's value on the copied track, with the value it lands at.
 * @param KeyPasteMerge merge        What happens to the keys already there.
 * @return TrackPaste? What was done, or null when the track cannot be keyed on the parameter.
 */
private fun <TForm> TrackForms<TForm>.keysPasted(
	copy: KeyCopy,
	landing: KeyLanding,
	parameter: Parameter,
	destinations: List<Pair<Float, Float>>,
	merge: KeyPasteMerge,
): TrackPaste? {
	val shownForm = unkeyedForm ?: grid?.cells?.firstOrNull()?.form ?: return null
	val bound = grid.withAxisSeeded(parameter, shownForm) ?: return null
	val axisIndex = bound.axisIndexOf(parameter.id)
	val source = PasteSource(this, copy, landing, parameter)
	val landedAt = ArrayList<Float>(destinations.size)
	var working = bound

	for ((copiedValue, destination) in destinations) {
		val inserted = working.withKeyInserted(parameter.id, destination, interpolator)
		// The nearest key and not the one at the destination: a key too close to another is not inserted, since no pose
		// could tell the two apart, and then that other one is the key to overwrite.
		val keyIndex = nearestKeyIndex(inserted.axes[axisIndex].keys, destination)

		working = inserted.withSliceWritten(axisIndex, keyIndex, interpolator) { valueAt -> source.formAt(copiedValue, valueAt) } ?: return null
		landedAt.add(working.axes[axisIndex].keys[keyIndex])
	}

	if (merge == KeyPasteMerge.ReplaceRange) {
		working = working.withKeysBetweenRemoved(parameter.id, landedAt)
	}

	val landedKeys = working.axes[axisIndex].keys
	val keyedOn = working.axes.mapTo(HashSet()) { axis -> axis.parameterId }
	val readAtCopy =
		landing.keys.grid.axes
			.map { axis -> axis.parameterId }
			.filterNot { id -> id in keyedOn || id == landing.keys.parameter.id }

	return TrackPaste(
		model = if (working === grid) null else withGrid(working),
		keyIndices = landedAt.map { value -> nearestKeyIndex(landedKeys, value) }.distinct(),
		readAtCopy = readAtCopy,
	)
}

/**
 * What a pasted key holds at each combination of the track's other parameters.
 *
 * @property TrackForms<TForm> track     The track that gets the keys, as it was before the paste.
 * @property KeyCopy           copy      The copy.
 * @property KeyLanding        landing   Where the keys go.
 * @property Parameter         parameter The parameter that gets them.
 */
private class PasteSource<TForm>(
	private val track: TrackForms<TForm>,
	private val copy: KeyCopy,
	landing: KeyLanding,
	private val parameter: Parameter,
) {
	private val copiedParameter = landing.keys.parameter
	private val addsChange = if (landing.isOwnTrack) parameter.id != copiedParameter.id else landing.track is KeyformTrackRef.Geometry

	/**
	 * The copied track's keys, which hold this track's form type: a landing keeps the channel, and a shape goes only to
	 * one of its own size and kind.
	 */
	@Suppress("UNCHECKED_CAST")
	private val copiedGrid = landing.keys.grid as KeyformGrid<TForm>

	/**
	 * The form to store in one cell of the pasted key.
	 *
	 * @param Float    copiedValue Where the key was on the copied parameter.
	 * @param Function valueAt     The cell's value on each parameter the track is keyed on, and null for any other.
	 * @return TForm? The form, or null when one of the grids has no form there.
	 */
	fun formAt(copiedValue: Float, valueAt: (ParameterId) -> Float?): TForm? {
		val copied = copiedFormAt(copiedValue, valueAt) ?: return null

		if (!addsChange) {
			return copied
		}

		val start = copiedFormAt(copiedParameter.default, valueAt) ?: return null
		val shown =
			if (track.grid == null) {
				track.unkeyedForm
			} else {
				track.grid.formAt(track.interpolator) { id -> if (id == parameter.id) parameter.default else valueAt(id) ?: 0f }
			}

		return shown?.let { onto -> track.addition.added(onto, start, copied) }
	}

	/**
	 * What the copied track holds at [copiedValue] and the cell's other values.
	 *
	 * @param Float    copiedValue The value on the copied parameter.
	 * @param Function valueAt     The cell's value on each parameter the pasted track is keyed on, and null for any other.
	 * @return TForm? The form, or null when the grid has none there.
	 */
	private fun copiedFormAt(copiedValue: Float, valueAt: (ParameterId) -> Float?): TForm? =
		copiedGrid.formAt(track.interpolator) { id ->
			when (id) {
				copiedParameter.id -> copiedValue

				// The parameter being keyed is where the keys go and not where they are read.
				parameter.id -> parameter.default

				else -> valueAt(id) ?: copy.pose.getValue(id)
			}
		}
}

/**
 * The form this grid blends to at one value on each of its parameters, one parameter at a time.  Past an axis's last key
 * the last key holds.
 *
 * @param FormInterpolator interpolator Blends two neighboring forms.
 * @param Function         valueAt      The value on each parameter.
 * @return TForm? The form, or null when the grid has a hole there.
 */
private fun <TForm> KeyformGrid<TForm>.formAt(interpolator: FormInterpolator<TForm>, valueAt: (ParameterId) -> Float): TForm? {
	var working = this

	for (axis in axes) {
		val value = valueAt(axis.parameterId)

		working = working.withKeyInserted(axis.parameterId, value, interpolator).withAxisCollapsedKeepingCell(axis.parameterId, value) ?: return null
	}

	return working.cells.singleOrNull()?.form
}

/**
 * This grid with every form at one key of an axis replaced.
 *
 * @param Int              axisIndex    The axis.
 * @param Int              keyIndex     The key's ordinal on it.
 * @param FormInterpolator interpolator Tells whether a form is the one already there.
 * @param Function         formFor      The form for a cell, given its value on each parameter of the grid and null for any
 *   other.  Null when there is none, which refuses the whole write.
 * @return KeyformGrid? The grid, this one when every form is already there, or null when the write was refused.
 */
private fun <TForm> KeyformGrid<TForm>.withSliceWritten(
	axisIndex: Int,
	keyIndex: Int,
	interpolator: FormInterpolator<TForm>,
	formFor: (valueAt: (ParameterId) -> Float?) -> TForm?,
): KeyformGrid<TForm>? {
	var changed = false
	val written: List<KeyformCell<TForm>> =
		cells.map { cell ->
			if (cell.coordinate[axisIndex] != keyIndex) {
				return@map cell
			}

			val form =
				formFor { id ->
					val cellAxisIndex = axisIndexOf(id)

					if (cellAxisIndex < 0) null else axes[cellAxisIndex].keys[cell.coordinate[cellAxisIndex]]
				} ?: return null

			if (interpolator.isExactlyEqual(cell.form, form)) {
				cell
			} else {
				changed = true
				KeyformCell(cell.coordinate, form)
			}
		}

	return if (changed) KeyformGrid(axes, written) else this
}

/**
 * This grid without the keys of [parameterId] that lie between the lowest and the highest of [kept] and are none of them.
 *
 * @param ParameterId parameterId The axis.
 * @param List<Float> kept        The keys to keep, each by its exact value.
 * @return KeyformGrid The grid.
 */
private fun <TForm> KeyformGrid<TForm>.withKeysBetweenRemoved(parameterId: ParameterId, kept: List<Float>): KeyformGrid<TForm> {
	val axisIndex = axisIndexOf(parameterId)
	val lowest = kept.min()
	val highest = kept.max()

	// From the top down, so that no removal renumbers a key still to be looked at.
	return axes[axisIndex].keys.indices.reversed().fold(this) { grid, keyIndex ->
		val value = axes[axisIndex].keys[keyIndex]

		if (value > lowest && value < highest && value !in kept) grid.withKeyRemoved(parameterId, keyIndex) ?: grid else grid
	}
}