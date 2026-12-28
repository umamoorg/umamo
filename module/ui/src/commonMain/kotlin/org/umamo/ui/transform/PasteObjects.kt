package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ClipboardChange
import org.umamo.edit.clipboard.CopiedFrom
import org.umamo.edit.clipboard.DroppedReference
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.PastedObjects
import org.umamo.edit.clipboard.commitObjectsPasted
import org.umamo.edit.clipboard.pasteLandingFor
import org.umamo.edit.clipboard.withObjectsPasted
import org.umamo.render.ChildrenRehomed
import org.umamo.render.RehomedChildren
import org.umamo.render.childrenRehomed
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog

/**
 * A paste worked out over a document and not yet recorded in it.
 *
 * @property PuppetModel     base    The model it was worked out over.  It can only be recorded over the same one.
 * @property PastedObjects   objects What the paste made.
 * @property ChildrenRehomed rehome  Which pasted objects lost their parent and could not be kept where they were.
 * @property CopiedFrom      from    The document the objects are from.
 */
internal class PreparedPaste(
	val base: PuppetModel,
	val objects: PastedObjects,
	val rehome: ChildrenRehomed,
	val from: CopiedFrom,
)

/**
 * Pastes [objects] over this session's model where [active] says ([pasteLandingFor]), changing nothing yet.  An object whose
 * parent is gone goes to the nearest one left and stays where it was drawn, keyed motion included.
 *
 * @param ObjectCopy                            objects   The copied objects.
 * @param Map<SelectionTarget, SelectionTarget> lastPaste What the last paste of them made of each, or empty.
 * @param SelectionTarget?                      active    The object that says where the paste goes, or null for none.
 * @param CopiedFrom                            from      The document they were copied from.
 * @return PreparedPaste The paste, for [commitPaste].
 */
internal fun EditorSession.preparedPaste(
	objects: ObjectCopy,
	lastPaste: Map<SelectionTarget, SelectionTarget>,
	active: SelectionTarget? = selection.value.active,
	from: CopiedFrom = CopiedFrom.ThisDocument,
): PreparedPaste {
	val base = model.value
	val unconvertedDrawables = LinkedHashSet<DrawableId>()
	val unconvertedDeformers = LinkedHashSet<DeformerId>()
	val pasted =
		base.withObjectsPasted(objects, pasteLandingFor(objects, active, lastPaste, from), from) { before, unwrapped, removedId ->
			val kept = childrenRehomed(before, unwrapped, RehomedChildren.directlyUnder(before, removedId))
			unconvertedDrawables.addAll(kept.unconvertedDrawables)
			unconvertedDeformers.addAll(kept.unconvertedDeformers)
			kept.model
		}

	return PreparedPaste(base, pasted, ChildrenRehomed(pasted.model, unconvertedDrawables.toList(), unconvertedDeformers.toList()), from)
}

/**
 * Records [prepared] as one undo step and selects what it made.  A notice counts the objects, and says when a link to
 * something deleted could not be kept or an object could not stay where it was; the log names each.
 *
 * @param PreparedPaste prepared The paste.
 * @param PuppetModel   newModel The model to record: the paste's own, or that one with its art packed.
 * @return Map<SelectionTarget, SelectionTarget> What the paste made of each copied object.
 * @pre The session's model is still [PreparedPaste.base].
 */
internal fun EditorSession.commitPaste(prepared: PreparedPaste, newModel: PuppetModel = prepared.objects.model): Map<SelectionTarget, SelectionTarget> {
	val pasted = prepared.objects
	commitObjectsPasted(pasted, ClipboardChange.Paste(pasted.copies.values.toList()), newModel)
	pasted.droppedReferences.forEach { dropped -> UmamoLog.warn("paste: ${describeDroppedReference(dropped)}") }

	val count = pasted.copies.size.toString()

	if (pasted.droppedReferences.isEmpty()) {
		emitNotice("notice.clipboard.pasted", arguments = listOf(count))
	} else {
		emitNotice("notice.clipboard.pastedWithoutLinks", arguments = listOf(count, pasted.droppedReferences.size.toString()))
	}

	// Last, since a new notice takes the place of the one before: art that moved matters more than the count.
	reportRehome(newModel, prepared.rehome, "pasted")

	return pasted.copies
}

/**
 * Words a link a paste could not keep, for the log.
 *
 * @param DroppedReference dropped The link.
 * @return String What it was, by id.
 */
private fun describeDroppedReference(dropped: DroppedReference): String =
	when (dropped) {
		is DroppedReference.Mask -> "${describeTarget(dropped.pasted)} is no longer clipped by ${describeTarget(dropped.mask)}, which is not in the document"
		is DroppedReference.Weights -> "drawable '${dropped.pasted.raw}' lost its weights to '${dropped.deformer.raw}', which is not in the document"
	}

/**
 * Words an object for the log.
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