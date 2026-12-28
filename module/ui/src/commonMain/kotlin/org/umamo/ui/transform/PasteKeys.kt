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
 * Tells the rigger what a paste of keys did: a notice counts them, and says when some were left out, and the log names
 * each with the reason.  A key counts once for every object it was meant for.
 *
 * @param PastedKeys pasted The paste.
 */
internal fun EditorSession.reportKeysPasted(pasted: PastedKeys) {
	pasted.leftOut.forEach { leftOut -> UmamoLog.warn("paste: ${describeKeysLeftOut(leftOut)}") }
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
 * Words keys that were not pasted, for the log.
 *
 * @param KeysLeftOut leftOut The keys.
 * @return String How many, where they were to go, and why they did not.
 */
private fun describeKeysLeftOut(leftOut: KeysLeftOut): String {
	val parameter = "parameter '${leftOut.landing.parameterId.raw}'"
	val reason =
		when (leftOut.reason) {
			KeyLeftOutReason.OutOfRange -> "they would be outside its range"
			KeyLeftOutReason.ObjectGone -> "the object is not in the document"
			KeyLeftOutReason.ParameterGone -> "the parameter is not in the document"
			KeyLeftOutReason.NoSuchTrack -> "the object has no such track"
			KeyLeftOutReason.OtherShape -> "the object's points do not match those the keys were copied from"
			KeyLeftOutReason.OtherParent -> "the object is not under the parent the keys were copied under"
			KeyLeftOutReason.NotKeyable -> "the parameter has no range, or the track is missing keys"
			KeyLeftOutReason.TooClose -> "another of the pasted keys lands at the same value"
		}

	return "left out ${leftOut.count} key(s) for ${describeTrack(leftOut.landing.track)} on $parameter: $reason"
}

/**
 * Words a parameter whose effect on the copied keys was not carried over, for the log.
 *
 * @param KeysReadAtValue read The parameter and what it was at.
 * @return String Where the keys went and the value they were read at.
 */
private fun describeKeysReadAtValue(read: KeysReadAtValue): String =
	"${describeTrack(read.landing.track)} is not keyed on parameter '${read.parameterId.raw}', which the copied keys vary with, so it got them as they were at ${read.value}"

/**
 * Words a track for the log.
 *
 * @param KeyformTrackRef track The track.
 * @return String What it holds, and its object by kind and id.
 */
private fun describeTrack(track: KeyformTrackRef): String {
	val held =
		when (track) {
			is KeyformTrackRef.Geometry -> "shape"
			is KeyformTrackRef.Channel -> track.target.channel.name
		}
	val owner =
		when (val trackOwner = track.owner) {
			is KeyformOwner.Part -> "part '${trackOwner.id.raw}'"
			is KeyformOwner.Drawable -> "drawable '${trackOwner.id.raw}'"
			is KeyformOwner.Deformer -> "deformer '${trackOwner.id.raw}'"
			is KeyformOwner.Glue -> "the glue of '${trackOwner.meshA.raw}' and '${trackOwner.meshB.raw}'"
		}

	return "$held of $owner"
}