package org.umamo.ui.model.clipboard

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.CopiedFrom
import org.umamo.edit.clipboard.DroppedReference
import org.umamo.edit.clipboard.MatchedParameter
import org.umamo.interop.art.SourceArtImportNotice
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.unsupportedFeaturesInUse
import org.umamo.storage.UmamoLog
import org.umamo.ui.model.artwork.describeImportNotice
import org.umamo.ui.transform.PreparedPaste
import org.umamo.ui.transform.describeList
import org.umamo.ui.transform.reportRehome

/*
 * User notices and diagnostic log entries for object pastes.
 */

/**
 * Emits a paste notice and logs dropped links, findings, and cross-document changes.
 *
 * @param EditorSession session     Target document session.
 * @param PreparedPaste prepared    The paste plan.
 * @param PuppetModel   landed      The resulting model.
 * @param List          packNotices Notices from atlas packing.
 */
internal fun reportObjectsPasted(session: EditorSession, prepared: PreparedPaste, landed: PuppetModel, packNotices: List<SourceArtImportNotice> = emptyList()) {
	val dropped = prepared.objects.droppedReferences
	val fromAnotherDocument = prepared.from is CopiedFrom.AnotherDocument
	val findings = bonesNotEdited(session, prepared) + if (fromAnotherDocument) keysOutOfReach(prepared) + featuresTheRuntimeLacks(prepared.base, landed) else emptyList()

	if (fromAnotherDocument) {
		describeArrival(prepared, landed).forEach { line -> UmamoLog.info("paste: $line") }
	}

	buildList {
		dropped.mapTo(this) { reference -> describeDroppedReference(reference, fromAnotherDocument) }
		addAll(findings)
		packNotices.mapTo(this, ::describeImportNotice)
	}.forEach { line -> UmamoLog.warn("paste: $line") }

	val count = prepared.objects.copies.size.toString()

	when (val findingCount = dropped.size + findings.size + packNotices.size) {
		0 -> {
			session.emitNotice("notice.clipboard.pasted", arguments = listOf(count))
		}

		dropped.size -> {
			session.emitNotice(if (fromAnotherDocument) "notice.clipboard.pastedWithoutUncopied" else "notice.clipboard.pastedWithoutLinks", arguments = listOf(count, findingCount.toString()))
		}

		packNotices.count { notice -> notice is SourceArtImportNotice.LayerLargerThanPage } -> {
			session.emitNotice("notice.clipboard.pastedTooLarge", arguments = listOf(count, findingCount.toString()))
		}

		else -> {
			session.emitNotice("notice.clipboard.pastedNotes", arguments = listOf(count, findingCount.toString()))
		}
	}

	// Emit last so it takes precedence over the count notice; moved art needs attention.
	session.reportRehome(landed, prepared.rehome, "pasted")
}

/**
 * Formats log lines summarizing objects imported from another document.
 *
 * @param PreparedPaste prepared The paste plan.
 * @param PuppetModel   landed   The resulting model.
 * @return List<String> Formatted log lines.
 */
private fun describeArrival(prepared: PreparedPaste, landed: PuppetModel): List<String> {
	val pasted = prepared.objects
	val (sameRange, otherRange) = pasted.matchedParameters.partition { matched -> !matched.gotEndKeys && rangeOf(matched.copied) == rangeOf(matched.used) }

	return buildList {
		add("${pasted.partCopies.size} part(s), ${pasted.drawableCopies.size} drawable(s), and ${pasted.deformerCopies.size} deformer(s) from another puppet")

		if (canvasOf(prepared.base) != canvasOf(landed)) {
			add("this puppet was empty, so it takes the canvas and world origin of the other one: ${canvasOf(landed)}")
		}

		addAll(describeList("parameter(s) added", pasted.addedParameters.map { (copied, added) -> if (copied == added) "'${added.raw}'" else "'${copied.raw}' as '${added.raw}'" }))
		addAll(describeList("parameter(s) this puppet has too, so its own are used", sameRange.map { matched -> "'${matched.used.id.raw}'" }))
		otherRange.forEach { matched -> add(describeOtherRange(matched)) }
		addAll(describeRenames(prepared, landed))
		addAll(describeList("object(s) taken out of a parent that was not copied", objectsWithoutTheirParent(prepared)))
	}
}

/**
 * Formats a model's canvas dimensions and world origin.
 *
 * @param PuppetModel model The model to describe.
 * @return String Formatted canvas summary.
 */
private fun canvasOf(model: PuppetModel): String = "${model.canvasWidth} x ${model.canvasHeight} with the origin at ${model.worldOriginX}, ${model.worldOriginZ}"

/**
 * Formats a parameter whose range or default differs from the copied parameter.
 *
 * @param MatchedParameter matched The copied and target parameters.
 * @return String Formatted comparison summary.
 */
private fun describeOtherRange(matched: MatchedParameter): String {
	val endKeys = if (matched.gotEndKeys) ", so keys were added where its range goes further" else ""

	return "parameter '${matched.used.id.raw}' is this puppet's own, which goes from ${rangeOf(matched.used)}, where the copied one goes from ${rangeOf(matched.copied)}$endKeys"
}

/**
 * Formats a parameter's min, max, and default values.
 *
 * @param Parameter parameter The parameter to describe.
 * @return String Formatted range summary.
 */
private fun rangeOf(parameter: Parameter): String = "${parameter.min} to ${parameter.max} with the default ${parameter.default}"

/**
 * Formats log lines for objects whose id or name changed on paste.
 *
 * @param PreparedPaste prepared The paste plan.
 * @param PuppetModel   landed   The resulting model.
 * @return List<String> Formatted log lines grouped by object kind.
 */
private fun describeRenames(prepared: PreparedPaste, landed: PuppetModel): List<String> {
	val copied = prepared.copied.model
	val pasted = prepared.objects

	/**
	 * Formats rename log lines for one object kind.
	 *
	 * @param String           kind   Object kind label.
	 * @param Map<TId, TId>    copies Mapping from source ids to pasted ids.
	 * @param Map<TId, String> before Source object names.
	 * @param Map<TId, String> after  Resulting object names.
	 * @param Function         raw    Formats an id as a string.
	 * @return List<String> Formatted log lines, or empty when nothing changed.
	 */
	fun <TId> renamesOf(kind: String, copies: Map<TId, TId>, before: Map<TId, String>, after: Map<TId, String>, raw: (TId) -> String): List<String> {
		val renamed = copies.filter { (original, copy) -> original != copy || before[original] != after[copy] }

		return describeList("$kind(s) with another id or name here", renamed.map { (original, copy) -> "'${raw(original)}' (${before[original]}) is '${raw(copy)}' (${after[copy]})" })
	}

	return buildList {
		addAll(renamesOf("part", pasted.partCopies, copied.parts.associate { part -> part.id to part.name }, landed.parts.associate { part -> part.id to part.name }) { id -> id.raw })
		addAll(renamesOf("drawable", pasted.drawableCopies, copied.drawables.associate { drawable -> drawable.id to drawable.name }, landed.drawables.associate { drawable -> drawable.id to drawable.name }) { id -> id.raw })
		addAll(renamesOf("deformer", pasted.deformerCopies, copied.deformers.associate { deformer -> deformer.id to deformer.name }, landed.deformers.associate { deformer -> deformer.id to deformer.name }) { id -> id.raw })
	}
}

/**
 * Lists pasted objects whose original parent deformer was not included in the copy.
 *
 * @param PreparedPaste prepared The paste plan.
 * @return List<String> Formatted entries with each object's pasted id and former parent.
 */
private fun objectsWithoutTheirParent(prepared: PreparedPaste): List<String> {
	val copied = prepared.copied.model
	val pasted = prepared.objects
	val children =
		pasted.drawableCopies.mapNotNull { (original, copy) -> copied.drawables.first { drawable -> drawable.id == original }.parentDeformerId?.let { parent -> copy.raw to parent } } +
			pasted.deformerCopies.mapNotNull { (original, copy) -> copied.deformerById.getValue(original).parent?.let { parent -> copy.raw to parent } }

	return children.filter { (_, parent) -> parent !in pasted.deformerCopies }.map { (id, parent) -> "'$id' (was in '${parent.raw}')" }
}

/**
 * Lists bones pasted in Edit mode that are excluded from the editable bone set.
 *
 * @param EditorSession session  Target document session.
 * @param PreparedPaste prepared The paste plan.
 * @return List<String> Warning lines, or empty outside Edit mode.
 */
private fun bonesNotEdited(session: EditorSession, prepared: PreparedPaste): List<String> {
	if (session.mode.value != EditorMode.Edit) {
		return emptyList()
	}

	return (prepared.objects.deformerCopies.values - session.meshSelection.value.boneIds.toSet()).map { boneId -> "bone '${boneId.raw}' is not drawn at the default pose, so it cannot be edited" }
}

/**
 * Lists pasted keys that fall outside the target parameter's range.
 *
 * @param PreparedPaste prepared The paste plan.
 * @return List<String> Warning lines for affected parameters.
 */
private fun keysOutOfReach(prepared: PreparedPaste): List<String> =
	prepared.objects.matchedParameters
		.filter { matched -> matched.keysPastRange.isNotEmpty() }
		.map { matched -> "the keys at ${matched.keysPastRange.joinToString()} on parameter '${matched.used.id.raw}' are outside its range of ${matched.used.min} to ${matched.used.max}" }

/**
 * Lists features introduced by pasted objects that the target runtime does not support.
 *
 * @param PuppetModel before The model before pasting.
 * @param PuppetModel landed The resulting model.
 * @return List<String> Warning lines for newly used unsupported features.
 */
private fun featuresTheRuntimeLacks(before: PuppetModel, landed: PuppetModel): List<String> =
	(landed.unsupportedFeaturesInUse(landed.runtimeTarget) - before.unsupportedFeaturesInUse(landed.runtimeTarget)).map { feature ->
		"the pasted objects use ${feature.name}, which this puppet's runtime target, ${landed.runtimeTarget.displayName}, does not have"
	}

/**
 * Formats a dropped cross-object reference for log output.
 *
 * @param DroppedReference dropped             The dropped link.
 * @param Boolean          fromAnotherDocument Whether the objects came from another document.
 * @return String Formatted warning message.
 */
private fun describeDroppedReference(dropped: DroppedReference, fromAnotherDocument: Boolean): String {
	val why = if (fromAnotherDocument) "which was not copied" else "which is not in the document"

	return when (dropped) {
		is DroppedReference.Mask -> "${describeTarget(dropped.pasted)} is no longer clipped by ${describeTarget(dropped.mask)}, $why"
		is DroppedReference.Weights -> "drawable '${dropped.pasted.raw}' lost its weights to '${dropped.deformer.raw}', $why"
	}
}

/**
 * Formats a [SelectionTarget] for log output.
 *
 * @param SelectionTarget target The object target.
 * @return String Kind and id label.
 */
private fun describeTarget(target: SelectionTarget): String =
	when (target) {
		is SelectionTarget.Part -> "part '${target.id.raw}'"
		is SelectionTarget.Drawable -> "drawable '${target.id.raw}'"
		is SelectionTarget.Deformer -> "deformer '${target.id.raw}'"
	}