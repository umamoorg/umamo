package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ClipboardChange
import org.umamo.edit.clipboard.CopiedFrom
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

/**
 * A paste computed against [base] and not yet committed.
 *
 * @property PuppetModel     base    The model the paste was computed against.
 * @property ObjectCopy      copied  The source copy.
 * @property PastedObjects   objects The pasted model delta and metadata.
 * @property ChildrenRehomed rehome  Pasted objects whose lost parent prevented preserving rest placement.
 * @property CopiedFrom      from    Origin document relative to the target.
 */
internal class PreparedPaste(
	val base: PuppetModel,
	val copied: ObjectCopy,
	val objects: PastedObjects,
	val rehome: ChildrenRehomed,
	val from: CopiedFrom,
)

/**
 * Computes a paste of [objects] onto [base] without committing, rehoming orphaned children to keep their rest pose.
 *
 * @param ObjectCopy                            objects   The copied objects.
 * @param Map<SelectionTarget, SelectionTarget> lastPaste Mapping from the previous paste of [objects], or empty.
 * @param SelectionTarget?                      active    Target object determining placement ([pasteLandingFor]), or null.
 * @param CopiedFrom                            from      Origin document relative to the target.
 * @param PuppetModel                           base      Model to paste into.
 * @return PreparedPaste The prepared paste for [commitPaste].
 */
internal fun EditorSession.preparedPaste(
	objects: ObjectCopy,
	lastPaste: Map<SelectionTarget, SelectionTarget>,
	active: SelectionTarget? = selection.value.active,
	from: CopiedFrom = CopiedFrom.ThisDocument,
	base: PuppetModel = model.value,
): PreparedPaste {
	val unconvertedDrawables = LinkedHashSet<DrawableId>()
	val unconvertedDeformers = LinkedHashSet<DeformerId>()
	val pasted =
		base.withObjectsPasted(objects, pasteLandingFor(objects, active, lastPaste, from), from) { before, unwrapped, removedId ->
			val kept = childrenRehomed(before, unwrapped, RehomedChildren.directlyUnder(before, removedId))
			unconvertedDrawables.addAll(kept.unconvertedDrawables)
			unconvertedDeformers.addAll(kept.unconvertedDeformers)
			kept.model
		}

	return PreparedPaste(base, objects, pasted, ChildrenRehomed(pasted.model, unconvertedDrawables.toList(), unconvertedDeformers.toList()), from)
}

/**
 * Commits [prepared] as one undo step and selects the pasted objects.
 *
 * @param PreparedPaste prepared The prepared paste.
 * @param PuppetModel   newModel The model to commit (with packed atlas placements if needed).
 * @return Map<SelectionTarget, SelectionTarget> Mapping from copied objects to pasted objects.
 * @pre The session's model is still [PreparedPaste.base].
 */
internal fun EditorSession.commitPaste(prepared: PreparedPaste, newModel: PuppetModel = prepared.objects.model): Map<SelectionTarget, SelectionTarget> {
	val pasted = prepared.objects
	commitObjectsPasted(pasted, ClipboardChange.Paste(pasted.copies.values.toList()), newModel)

	return pasted.copies
}