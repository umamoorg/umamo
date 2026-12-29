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
 * Where pasted keys land along the target parameter.
 *
 * @property String choiceKey Key stored for the settings strip's Position row.
 */
enum class KeyPastePosition(val choiceKey: String) {
	/** Places the first key at the parameter's current value, preserving relative spacing. */
	AtPlayhead("atPlayhead"),

	/** Places each key at its copied value. */
	OriginalValues("originalValues"),

	/**
	 * Maps each key proportionally from the source parameter's range to the target parameter's range.  Defaults need not
	 * align, so the rest pose may shift.
	 */
	ScaleToRange("scaleToRange"),
}

/**
 * How pasted keys combine with existing keys on the target track.  Existing keys at exact landing values are always
 * overwritten.
 *
 * @property String choiceKey Key stored for the settings strip's Merge row.
 */
enum class KeyPasteMerge(val choiceKey: String) {
	/** Preserves existing keys at other values. */
	Mix("mix"),

	/** Removes existing keys strictly between the first and last pasted keys. */
	ReplaceRange("replaceRange"),
}

/** Reason a copied key was skipped during paste. */
enum class KeyLeftOutReason {
	/** Lands outside the target parameter's range. */
	OutOfRange,

	/** Target object no longer exists. */
	ObjectGone,

	/** Copied from another document and no selected object shares this owner's id. */
	NotSelected,

	/** Target parameter no longer exists. */
	ParameterGone,

	/** Copied from another document and the parameter with the same id has a different kind. */
	OtherParameterKind,

	/** Target object lacks the channel or shape track. */
	NoSuchTrack,

	/** Target shape has a different vertex count, lattice size, or geometry kind. */
	OtherShape,

	/** Target object has a different parent deformer coordinate space. */
	OtherParent,

	/** Target parameter has no range, or either track grid is sparse. */
	NotKeyable,

	/** Lands within [EPS_KEY] of another pasted key. */
	TooClose,
}

/**
 * Summary of keys skipped during paste.
 *
 * @property KeyLanding       landing Intended destination.
 * @property Int              count   Number of skipped keys.
 * @property KeyLeftOutReason reason  Skip reason.
 */
class KeysLeftOut(val landing: KeyLanding, val count: Int, val reason: KeyLeftOutReason)

/**
 * Records a source parameter absent from the target track, sampled at the copy-time pose.
 *
 * @property KeyLanding  landing     Destination where the keys landed.
 * @property ParameterId parameterId Sampled parameter.
 * @property Float       value       Parameter value at copy time.
 */
class KeysReadAtValue(val landing: KeyLanding, val parameterId: ParameterId, val value: Float)

/**
 * Result of pasting keys into a model.
 *
 * @property PuppetModel           model       Updated model, or the original model if unchanged.
 * @property List                  landed      Landed keys as (track, parameter, key ordinal) triples.
 * @property List<KeysLeftOut>     leftOut     Skipped keys.
 * @property List<KeysReadAtValue> readAtValue Source parameters collapsed to their copy-time values.
 */
class PastedKeys(
	val model: PuppetModel,
	val landed: List<Triple<KeyformTrackRef, Parameter, Int>>,
	val leftOut: List<KeysLeftOut>,
	val readAtValue: List<KeysReadAtValue>,
)

/**
 * Pastes copied keys into this model at [landings].
 *
 * On the exact source track and parameter, keys overwrite their full slices directly.  On another parameter of that
 * track, or for shape keys on another object, the delta from the source parameter's default is added.  Channel keys on
 * another object copy their absolute values.  Objects from another document are treated as distinct even when ids match.
 *
 * @param KeyCopy          copy     Copied keys.
 * @param List<KeyLanding> landings Destinations from [keyLandingsFor].
 * @param Pose             playhead Current editor pose.
 * @param KeyPastePosition position Placement mode along the target parameter.
 * @param KeyPasteMerge    merge    Merge mode for existing keys.
 * @return PastedKeys Result of the paste operation.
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
						// Offset from the playhead so the first key lands on it.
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
 * Returns the reason [landing] cannot be pasted, or null if it is valid.
 *
 * @param KeyLanding     landing   Destination entry.
 * @param Parameter?     parameter Target parameter, or null if missing.
 * @param TrackForms<*>? forms     Target track forms, or null if missing.
 * @return KeyLeftOutReason? Refusal reason, or null.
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
 * Clamps [value] to this parameter's range if within [EPS_KEY], or returns null if outside.
 *
 * @param Float value Candidate key value.
 * @return Float? Clamped value, or null.
 */
private fun Parameter.valueInRange(value: Float): Float? = if (value > min - EPS_KEY && value < max + EPS_KEY) value.coerceIn(min, max) else null

/**
 * Maps [value] proportionally from [source]'s range onto this parameter's range.  Returns [value] unchanged if ranges
 * match or [source] is not animatable.
 *
 * @param Parameter source Source parameter.
 * @param Float     value  Source key value.
 * @return Float Scaled value, possibly outside this parameter's range.
 */
private fun Parameter.valueScaledFrom(source: Parameter, value: Float): Float {
	if (!source.isAnimatable || (source.min == min && source.max == max)) {
		return value
	}

	val fraction = (value - source.min) / (source.max - source.min)

	// Interpolate from both endpoints so min and max remain exact.
	return min * (1f - fraction) + max * fraction
}

/**
 * Result of pasting keys into one track.
 *
 * @property PuppetModel?      model      Updated model, or null if unchanged.
 * @property List<Int>         keyIndices Ordinals of pasted keys.
 * @property List<ParameterId> readAtCopy Source parameters sampled at the copy-time pose.
 */
private class TrackPaste(val model: PuppetModel?, val keyIndices: List<Int>, val readAtCopy: List<ParameterId>)

/**
 * Pastes [landing]'s keys onto this track.
 *
 * @param KeyCopy       copy         Source key copy.
 * @param KeyLanding    landing      Validated destination entry.
 * @param Parameter     parameter    Target parameter.
 * @param List          destinations Pairs of (copied value, destination value).
 * @param KeyPasteMerge merge        Merge mode for existing keys.
 * @return TrackPaste? Track paste result, or null if the track cannot be keyed on [parameter].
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
		// A destination within EPS_KEY of an existing key is not inserted, so overwrite that nearest key instead.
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
 * Resolves the form values written into each cell of a pasted key slice.
 *
 * @property TrackForms<TForm> track     Target track before the paste.
 * @property KeyCopy           copy      Source key copy.
 * @property KeyLanding        landing   Destination entry.
 * @property Parameter         parameter Target parameter.
 */
private class PasteSource<TForm>(
	private val track: TrackForms<TForm>,
	private val copy: KeyCopy,
	landing: KeyLanding,
	private val parameter: Parameter,
) {
	private val copiedParameter = landing.keys.parameter
	private val addsChange = if (landing.isOwnTrack) parameter.id != copiedParameter.id else landing.track is KeyformTrackRef.Geometry

	/** Validated to match [track]'s form type by [refusalOf]. */
	@Suppress("UNCHECKED_CAST")
	private val copiedGrid = landing.keys.grid as KeyformGrid<TForm>

	/**
	 * Computes the form to store in one cell of the pasted key.
	 *
	 * @param Float    copiedValue Value on the copied parameter.
	 * @param Function valueAt     Maps each axis parameter id to the cell's value, or null for absent parameters.
	 * @return TForm? Computed form, or null if unavailable.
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
	 * Evaluates the copied grid at [copiedValue] and the cell's remaining parameter values.
	 *
	 * @param Float    copiedValue Value on the copied parameter.
	 * @param Function valueAt     Maps each target-grid parameter id to the cell's value, or null.
	 * @return TForm? Evaluated form, or null if unavailable.
	 */
	private fun copiedFormAt(copiedValue: Float, valueAt: (ParameterId) -> Float?): TForm? =
		copiedGrid.formAt(track.interpolator) { id ->
			when (id) {
				copiedParameter.id -> copiedValue

				// Read the target parameter at default because it is the destination axis here.
				parameter.id -> parameter.default

				else -> valueAt(id) ?: copy.pose.getValue(id)
			}
		}
}

/**
 * Evaluates this grid at [valueAt] by collapsing one axis at a time, clamping past axis endpoints.
 *
 * @param FormInterpolator interpolator Form blender.
 * @param Function         valueAt      Value lookup per parameter id.
 * @return TForm? Evaluated form, or null if a cell is missing.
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
 * Returns a copy of this grid with every cell at [keyIndex] on [axisIndex] replaced by [formFor].
 *
 * @param Int              axisIndex    Target axis index.
 * @param Int              keyIndex     Target key ordinal on that axis.
 * @param FormInterpolator interpolator Equality check for unchanged forms.
 * @param Function         formFor      Supplies the replacement form for a cell, or null to abort the write.
 * @return KeyformGrid? Updated grid, this grid if unchanged, or null if aborted.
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
 * Removes keys on [parameterId] strictly between the minimum and maximum of [kept] that are not in [kept].
 *
 * @param ParameterId parameterId Target axis parameter id.
 * @param List<Float> kept        Exact key values to preserve.
 * @return KeyformGrid Updated grid.
 */
private fun <TForm> KeyformGrid<TForm>.withKeysBetweenRemoved(parameterId: ParameterId, kept: List<Float>): KeyformGrid<TForm> {
	val axisIndex = axisIndexOf(parameterId)
	val lowest = kept.min()
	val highest = kept.max()

	// Remove descending so earlier indices stay valid.
	return axes[axisIndex].keys.indices.reversed().fold(this) { grid, keyIndex ->
		val value = axes[axisIndex].keys[keyIndex]

		if (value > lowest && value < highest && value !in kept) grid.withKeyRemoved(parameterId, keyIndex) ?: grid else grid
	}
}