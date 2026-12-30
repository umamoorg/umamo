package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.clipboard.KeyLeftOutReason
import org.umamo.edit.clipboard.KeysLeftOut
import org.umamo.edit.clipboard.KeysReadAtValue
import org.umamo.edit.clipboard.PastedKeys
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.storage.UmamoLog

/**
 * Emits a paste summary notice and logs omitted keys or keys flattened to a single parameter value.
 *
 * @param PastedKeys pasted The completed key paste result.
 */
internal fun EditorSession.reportKeysPasted(pasted: PastedKeys) {
	val (notSelected, refused) = pasted.leftOut.partition { leftOut -> leftOut.reason == KeyLeftOutReason.NotSelected }

	refused.forEach { leftOut -> UmamoLog.warn("paste: ${describeKeysLeftOut(leftOut)}") }
	describeNotSelected(notSelected).forEach { line -> UmamoLog.warn("paste: $line") }
	pasted.readAtValue.forEach { read -> UmamoLog.warn("paste: ${describeKeysReadAtValue(read)}") }

	val landedCount = pasted.landed.size.toString()
	val leftOutCount = pasted.leftOut.sumOf { leftOut -> leftOut.count }

	when {
		leftOutCount == 0 -> {
			emitNotice("notice.clipboard.pastedKeys", arguments = listOf(landedCount))
		}

		pasted.leftOut.all { leftOut -> leftOut.reason == KeyLeftOutReason.OutOfRange } -> {
			emitNotice("notice.clipboard.pastedKeysInRange", arguments = listOf(landedCount, leftOutCount.toString()))
		}

		else -> {
			emitNotice("notice.clipboard.pastedKeysThatFit", arguments = listOf(landedCount, leftOutCount.toString()))
		}
	}
}

/**
 * Formats a log entry describing keys skipped during paste.
 *
 * @param KeysLeftOut leftOut The skipped keys and reason.
 * @return String Formatted log message.
 */
private fun describeKeysLeftOut(leftOut: KeysLeftOut): String =
	"left out ${leftOut.count} key(s) for ${describeTrack(leftOut.landing.track)} on parameter '${leftOut.landing.parameterId.raw}': ${describeReason(leftOut.reason)}"

/**
 * Formats log lines listing objects whose keys were skipped because they were not selected.
 *
 * @param List<KeysLeftOut> leftOut The skipped key entries.
 * @return List<String> Formatted log lines, or empty when none were skipped for selection.
 */
private fun describeNotSelected(leftOut: List<KeysLeftOut>): List<String> {
	val names =
		leftOut
			.map { keys -> keys.landing.track.owner }
			.distinct()
			.map { owner -> if (owner is KeyformOwner.Glue) "${describeOwner(owner)} (a glue cannot be selected)" else describeOwner(owner) }

	return describeList("object(s) whose keys were left out, because ${describeReason(KeyLeftOutReason.NotSelected)}", names)
}

/**
 * Formats a [KeyLeftOutReason] for log output.
 *
 * @param KeyLeftOutReason reason The skip reason.
 * @return String Human-readable reason clause.
 */
private fun describeReason(reason: KeyLeftOutReason): String =
	when (reason) {
		KeyLeftOutReason.OutOfRange -> "they would be outside its range"
		KeyLeftOutReason.ObjectGone -> "the object is not in the document"
		KeyLeftOutReason.NotSelected -> "no selected object has the same id"
		KeyLeftOutReason.ParameterGone -> "the parameter is not in the document"
		KeyLeftOutReason.OtherParameterKind -> "the parameter is for blend shapes in only one of the two puppets"
		KeyLeftOutReason.NoSuchTrack -> "the object has no such track"
		KeyLeftOutReason.OtherShape -> "the object's points do not match those the keys were copied from"
		KeyLeftOutReason.OtherParent -> "the object is not under the parent the keys were copied under"
		KeyLeftOutReason.NotKeyable -> "the parameter has no range, or the track is missing keys"
		KeyLeftOutReason.TooClose -> "another of the pasted keys lands at the same value"
	}

/**
 * Formats a log entry for copied keys sampled at a fixed value of an unkeyed parameter.
 *
 * @param KeysReadAtValue read The parameter and sampled value.
 * @return String Formatted log message.
 */
private fun describeKeysReadAtValue(read: KeysReadAtValue): String =
	"${describeTrack(read.landing.track)} is not keyed on parameter '${read.parameterId.raw}', which the copied keys vary with, so it got them as they were at ${read.value}"

/**
 * Formats a [KeyformTrackRef] for log output.
 *
 * @param KeyformTrackRef track The track reference.
 * @return String Channel or shape label with its owner.
 */
private fun describeTrack(track: KeyformTrackRef): String {
	val held =
		when (track) {
			is KeyformTrackRef.Geometry -> "shape"
			is KeyformTrackRef.Channel -> track.target.channel.name
		}

	return "$held of ${describeOwner(track.owner)}"
}

/**
 * Formats a [KeyformOwner] for log output.
 *
 * @param KeyformOwner owner The track owner.
 * @return String Kind and id label.
 */
private fun describeOwner(owner: KeyformOwner): String =
	when (owner) {
		is KeyformOwner.Part -> "part '${owner.id.raw}'"
		is KeyformOwner.Drawable -> "drawable '${owner.id.raw}'"
		is KeyformOwner.Deformer -> "deformer '${owner.id.raw}'"
		is KeyformOwner.Glue -> "the glue of '${owner.meshA.raw}' and '${owner.meshB.raw}'"
	}