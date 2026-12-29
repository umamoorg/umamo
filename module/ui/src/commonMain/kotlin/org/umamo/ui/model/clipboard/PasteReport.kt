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
 * What a paste of objects tells the rigger: a notice counts the objects and says when something about them wants a look,
 * and the log names everything the paste did beyond adding them.
 */

/**
 * Reports a paste that has landed.
 *
 * Into the document the objects were copied from, only what could not be kept is said, and which bones did not join the
 * ones being edited.  From another one the log also has what was added, matched, and renamed, since none of that can be
 * told from the objects.
 *
 * @param EditorSession session     The session of the document pasted into.
 * @param PreparedPaste prepared    The paste.
 * @param PuppetModel   landed      The model it left.
 * @param List          packNotices What the pack of its art could not do.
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

	// Last, since a new notice takes the place of the one before: art that moved matters more than the count.
	session.reportRehome(landed, prepared.rehome, "pasted")
}

/**
 * Words what became of objects from another document, one line for each kind of thing.
 *
 * @param PreparedPaste prepared The paste.
 * @param PuppetModel   landed   The model it left.
 * @return List<String> The lines.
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
 * Words the canvas of a model.
 *
 * @param PuppetModel model The model.
 * @return String Its size and world origin.
 */
private fun canvasOf(model: PuppetModel): String = "${model.canvasWidth} x ${model.canvasHeight} with the origin at ${model.worldOriginX}, ${model.worldOriginZ}"

/**
 * Words a parameter of this document's that is not set up as the copied one was.
 *
 * @param MatchedParameter matched The two parameters.
 * @return String Both ranges, and whether keys were added for the difference.
 */
private fun describeOtherRange(matched: MatchedParameter): String {
	val endKeys = if (matched.gotEndKeys) ", so keys were added where its range goes further" else ""

	return "parameter '${matched.used.id.raw}' is this puppet's own, which goes from ${rangeOf(matched.used)}, where the copied one goes from ${rangeOf(matched.copied)}$endKeys"
}

/**
 * Words the values a parameter takes.
 *
 * @param Parameter parameter The parameter.
 * @return String Its range and default.
 */
private fun rangeOf(parameter: Parameter): String = "${parameter.min} to ${parameter.max} with the default ${parameter.default}"

/**
 * Words which objects have another id or name than where they were copied.
 *
 * @param PreparedPaste prepared The paste.
 * @param PuppetModel   landed   The model it left.
 * @return List<String> The lines, each about one kind of object.
 */
private fun describeRenames(prepared: PreparedPaste, landed: PuppetModel): List<String> {
	val copied = prepared.copied.model
	val pasted = prepared.objects

	/**
	 * The lines about one kind of object.
	 *
	 * @param String           kind   What the kind is called.
	 * @param Map<TId, TId>    copies Each copied object's pasted one.
	 * @param Map<TId, String> before The copied objects' names.
	 * @param Map<TId, String> after  The names in the document.
	 * @param Function         raw    An id as text.
	 * @return List<String> The lines, none when all of them kept their ids and names.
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
 * The objects that were under a warp or bone that was not copied.
 *
 * @param PreparedPaste prepared The paste.
 * @return List<String> Each by its pasted id, with the parent it had.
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
 * Words the bones pasted in Edit mode that are not among the ones being edited.
 *
 * @param EditorSession session  The session of the document pasted into.
 * @param PreparedPaste prepared The paste.
 * @return List<String> A line for each such bone, none in another mode.
 */
private fun bonesNotEdited(session: EditorSession, prepared: PreparedPaste): List<String> {
	if (session.mode.value != EditorMode.Edit) {
		return emptyList()
	}

	return (prepared.objects.deformerCopies.values - session.meshSelection.value.boneIds.toSet()).map { boneId -> "bone '${boneId.raw}' is not drawn at the default pose, so it cannot be edited" }
}

/**
 * Words the pasted keys that no value of their parameter reaches.
 *
 * @param PreparedPaste prepared The paste.
 * @return List<String> A line for each parameter with such keys.
 */
private fun keysOutOfReach(prepared: PreparedPaste): List<String> =
	prepared.objects.matchedParameters
		.filter { matched -> matched.keysPastRange.isNotEmpty() }
		.map { matched -> "the keys at ${matched.keysPastRange.joinToString()} on parameter '${matched.used.id.raw}' are outside its range of ${matched.used.min} to ${matched.used.max}" }

/**
 * Words what the pasted objects brought that the runtime this document is for does not have.
 *
 * @param PuppetModel before The model without them.
 * @param PuppetModel landed The model with them.
 * @return List<String> A line for each feature the document did not use before.
 */
private fun featuresTheRuntimeLacks(before: PuppetModel, landed: PuppetModel): List<String> =
	(landed.unsupportedFeaturesInUse(landed.runtimeTarget) - before.unsupportedFeaturesInUse(landed.runtimeTarget)).map { feature ->
		"the pasted objects use ${feature.name}, which this puppet's runtime target, ${landed.runtimeTarget.displayName}, does not have"
	}

/**
 * Words a link a paste could not keep.
 *
 * @param DroppedReference dropped             The link.
 * @param Boolean          fromAnotherDocument Whether it was copied in another document, where this one can have something
 *   else by the id the link named.
 * @return String What it was, by id, and why it is gone.
 */
private fun describeDroppedReference(dropped: DroppedReference, fromAnotherDocument: Boolean): String {
	val why = if (fromAnotherDocument) "which was not copied" else "which is not in the document"

	return when (dropped) {
		is DroppedReference.Mask -> "${describeTarget(dropped.pasted)} is no longer clipped by ${describeTarget(dropped.mask)}, $why"
		is DroppedReference.Weights -> "drawable '${dropped.pasted.raw}' lost its weights to '${dropped.deformer.raw}', $why"
	}
}

/**
 * Words an object.
 *
 * @param SelectionTarget target The object.
 * @return String Its kind and id.
 */
private fun describeTarget(target: SelectionTarget): String =
	when (target) {
		is SelectionTarget.Part -> "part '${target.id.raw}'"
		is SelectionTarget.Drawable -> "drawable '${target.id.raw}'"
		is SelectionTarget.Deformer -> "deformer '${target.id.raw}'"
	}