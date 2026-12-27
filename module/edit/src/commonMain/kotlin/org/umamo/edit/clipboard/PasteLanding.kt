package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.asOrgChild
import org.umamo.edit.structure.containerByChild
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.OrgInsertion
import org.umamo.runtime.model.OrgSlot
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel

/**
 * Where pasted parts and drawables go in the parts tree.  Warps and bones are not in it, so all a landing decides for
 * those is which deformer they are listed after, and never their parent.
 */
sealed interface PasteLanding {
	/**
	 * Each right after the object it was copied from.
	 *
	 * @property Map<SelectionTarget, SelectionTarget> lastPaste What an earlier paste made of each copied object, to go
	 *   after instead, where the model still has it.  Empty for none.
	 */
	data class BesideOriginals(val lastPaste: Map<SelectionTarget, SelectionTarget> = emptyMap()) : PasteLanding

	/** Each back where it was copied from. */
	data object WhereCopiedFrom : PasteLanding

	/**
	 * At the end of a part.
	 *
	 * @property PartId partId The part.
	 */
	data class IntoPart(val partId: PartId) : PasteLanding

	/**
	 * Right after a drawable, in whatever holds it.
	 *
	 * @property DrawableId drawableId The drawable.
	 */
	data class AfterDrawable(val drawableId: DrawableId) : PasteLanding
}

/**
 * Where a paste goes when [active] is the active object.
 *
 * What was copied, and what the last paste made of it, never counts as a place to paste into: a part pasted twice would
 * otherwise go inside its own first copy, which the first paste left active.
 *
 * @param ObjectCopy                            objects   The copied objects.
 * @param SelectionTarget?                      active    The active object, or null for none.
 * @param Map<SelectionTarget, SelectionTarget> lastPaste What the last paste of [objects] made of each, or empty when
 *   there was none.
 * @return PasteLanding Where the paste goes.
 */
fun pasteLandingFor(objects: ObjectCopy, active: SelectionTarget?, lastPaste: Map<SelectionTarget, SelectionTarget>): PasteLanding =
	when {
		active != null && active in lastPaste.values -> PasteLanding.BesideOriginals(lastPaste)
		active != null && active in objects.targets -> PasteLanding.BesideOriginals()
		active is SelectionTarget.Part -> PasteLanding.IntoPart(active.id)
		active is SelectionTarget.Drawable -> PasteLanding.AfterDrawable(active.id)
		else -> PasteLanding.WhereCopiedFrom
	}

/**
 * Where [landing] puts the topmost pasted parts and drawables.
 *
 * @param PasteLanding landing Where the paste goes.
 * @param ObjectCopy   objects The copied objects.
 * @param Function     copyOf  The pasted form of a copied part or drawable, or null when it is not pasted.
 * @return List<OrgInsertion> The insertions, in the order the objects were in.
 */
internal fun PuppetModel.insertionsAt(landing: PasteLanding, objects: ObjectCopy, copyOf: (OrgChild) -> OrgChild?): List<OrgInsertion> {
	val containers = containerByChild()
	val lastAfter = HashMap<OrgChild, OrgChild>()

	/**
	 * The place right after a part or drawable.
	 *
	 * @param OrgChild? child The part or drawable, or null for none.
	 * @return Pair<PartId?, OrgSlot>? What holds it and the slot after it, or null when the tree does not list it.
	 */
	fun after(child: OrgChild?): Pair<PartId?, OrgSlot>? = if (child != null && child in containers) containers[child] to OrgSlot.After(child) else null

	/**
	 * The place a part or drawable was copied from: after the nearest one that was before it, itself first, and at the
	 * start when none of those is left.
	 *
	 * @param OrgChild original The copied part or drawable.
	 * @return Pair<PartId?, OrgSlot> The part and the slot in it, or the end of the top level when that part is gone.
	 */
	fun whereCopiedFrom(original: OrgChild): Pair<PartId?, OrgSlot> {
		val place = objects.places[original] ?: return null to OrgSlot.End
		val siblings = if (place.container == null) rootChildren else partById[place.container]?.children ?: return null to OrgSlot.End
		val earlier = place.siblings.take(place.siblings.indexOf(original) + 1).lastOrNull(siblings::contains)

		return place.container to (earlier?.let(OrgSlot::After) ?: siblings.firstOrNull()?.let(OrgSlot::Before) ?: OrgSlot.End)
	}

	return objects.model.rootChildren.mapNotNull { original ->
		val child = copyOf(original) ?: return@mapNotNull null
		val (container, slot) =
			when (landing) {
				is PasteLanding.BesideOriginals -> after(landing.lastPaste[original.target]?.asOrgChild()) ?: after(original) ?: whereCopiedFrom(original)
				is PasteLanding.WhereCopiedFrom -> whereCopiedFrom(original)
				is PasteLanding.IntoPart -> (landing.partId.takeIf(partById::containsKey)) to OrgSlot.End
				is PasteLanding.AfterDrawable -> after(OrgChild.Drawable(landing.drawableId)) ?: (null to OrgSlot.End)
			}

		// Several that go after the same one keep their order, so each goes after the one before it.
		OrgInsertion(container, child, if (slot is OrgSlot.After) OrgSlot.After(lastAfter.put(slot.anchor, child) ?: slot.anchor) else slot)
	}
}

/**
 * This model's deformers with the pasted ones among them.  Each is listed after what an earlier paste made of it, else
 * after its original, else after the nearest deformer that was before that one, and first when none of those is left.
 *
 * @param Map<DeformerId, Deformer> pastedByOriginal The pasted deformers, by what each was copied from.
 * @param PasteLanding              landing          Where the paste goes.
 * @param List<DeformerId>          orderWhenCopied  Every deformer the document had when they were copied, in order.
 * @return List<Deformer> The deformers.
 */
internal fun PuppetModel.deformersWith(pastedByOriginal: Map<DeformerId, Deformer>, landing: PasteLanding, orderWhenCopied: List<DeformerId>): List<Deformer> {
	if (pastedByOriginal.isEmpty()) {
		return deformers
	}

	val lastPaste = (landing as? PasteLanding.BesideOriginals)?.lastPaste.orEmpty()
	val pastedAfter = HashMap<DeformerId?, MutableList<Deformer>>()
	var earlier: DeformerId? = null

	for (original in orderWhenCopied) {
		earlier = original.takeIf(deformerById::containsKey) ?: earlier
		val pasted = pastedByOriginal[original] ?: continue
		val lastPasted = (lastPaste[SelectionTarget.Deformer(original)] as? SelectionTarget.Deformer)?.id?.takeIf(deformerById::containsKey)
		pastedAfter.getOrPut(lastPasted ?: earlier) { ArrayList() }.add(pasted)
	}

	return pastedAfter[null].orEmpty() + deformers.flatMap { deformer -> listOf(deformer) + pastedAfter[deformer.id].orEmpty() }
}

/** This part or drawable as a selection names it. */
private val OrgChild.target: SelectionTarget
	get() =
		when (this) {
			is OrgChild.Part -> SelectionTarget.Part(id)
			is OrgChild.Drawable -> SelectionTarget.Drawable(id)
		}