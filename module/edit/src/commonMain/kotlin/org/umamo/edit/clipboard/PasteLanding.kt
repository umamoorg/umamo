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
 * Destination in the parts tree for pasted parts and drawables.  For deformers, determines only list order (not parent).
 */
sealed interface PasteLanding {
	/**
	 * Immediately after each original item.
	 *
	 * @property Map<SelectionTarget, SelectionTarget> lastPaste Items created by an earlier paste to insert after
	 *                                                           instead, if still present.
	 */
	data class BesideOriginals(val lastPaste: Map<SelectionTarget, SelectionTarget> = emptyMap()) : PasteLanding

	/** Back at each item's original tree position. */
	data object WhereCopiedFrom : PasteLanding

	/**
	 * At the end of [partId].
	 *
	 * @property PartId partId Target part.
	 */
	data class IntoPart(val partId: PartId) : PasteLanding

	/**
	 * Immediately after [drawableId] inside its container.
	 *
	 * @property DrawableId drawableId Anchor drawable.
	 */
	data class AfterDrawable(val drawableId: DrawableId) : PasteLanding
}

/**
 * Chooses a [PasteLanding] for the current [active] object.  Copied originals and items from [lastPaste] are never
 * treated as paste containers, preventing repeated pastes from nesting inside the previous copy.
 *
 * @param ObjectCopy                            objects   Copied objects.
 * @param SelectionTarget?                      active    Active target, or null.
 * @param Map<SelectionTarget, SelectionTarget> lastPaste Previous paste mapping for [objects], or empty.
 * @param CopiedFrom                            from      Origin document context.
 * @return PasteLanding Chosen landing.
 */
fun pasteLandingFor(
	objects: ObjectCopy,
	active: SelectionTarget?,
	lastPaste: Map<SelectionTarget, SelectionTarget>,
	from: CopiedFrom = CopiedFrom.ThisDocument,
): PasteLanding =
	when {
		active != null && active in lastPaste.values -> PasteLanding.BesideOriginals(lastPaste)
		from is CopiedFrom.ThisDocument && active != null && active in objects.targets -> PasteLanding.BesideOriginals()
		active is SelectionTarget.Part -> PasteLanding.IntoPart(active.id)
		active is SelectionTarget.Drawable -> PasteLanding.AfterDrawable(active.id)
		else -> PasteLanding.WhereCopiedFrom
	}

/**
 * Computes parts-tree insertions for the top-level items in [objects].  Cross-document items without a target slot
 * append to the top level.
 *
 * @param PasteLanding landing Chosen landing.
 * @param ObjectCopy   objects Copied objects.
 * @param CopiedFrom   from    Origin document context.
 * @param Function     copyOf  Maps a copied node to its pasted node, or null if omitted.
 * @return List<OrgInsertion> Insertions in source order.
 */
internal fun PuppetModel.insertionsAt(landing: PasteLanding, objects: ObjectCopy, from: CopiedFrom, copyOf: (OrgChild) -> OrgChild?): List<OrgInsertion> {
	val containers = containerByChild()
	val originalsAreHere = from is CopiedFrom.ThisDocument
	val lastAfter = HashMap<OrgChild, OrgChild>()

	/**
	 * Returns the container and slot immediately after [child], or null if unlisted.
	 *
	 * @param OrgChild? child Anchor node, or null.
	 * @return Pair<PartId?, OrgSlot>? Container and slot, or null.
	 */
	fun after(child: OrgChild?): Pair<PartId?, OrgSlot>? = if (child != null && child in containers) containers[child] to OrgSlot.After(child) else null

	/**
	 * Resolves [original]'s saved tree position, falling back to the nearest surviving earlier sibling or container
	 * start.
	 *
	 * @param OrgChild original Copied node.
	 * @return Pair<PartId?, OrgSlot> Container and slot, or top-level end if the container is missing.
	 */
	fun whereCopiedFrom(original: OrgChild): Pair<PartId?, OrgSlot> {
		val place = objects.places[original]?.takeIf { originalsAreHere } ?: return null to OrgSlot.End
		val siblings = if (place.container == null) rootChildren else partById[place.container]?.children ?: return null to OrgSlot.End
		val earlier = place.siblings.take(place.siblings.indexOf(original) + 1).lastOrNull(siblings::contains)

		return place.container to (earlier?.let(OrgSlot::After) ?: siblings.firstOrNull()?.let(OrgSlot::Before) ?: OrgSlot.End)
	}

	return objects.model.rootChildren.mapNotNull { original ->
		val child = copyOf(original) ?: return@mapNotNull null
		val (container, slot) =
			when (landing) {
				is PasteLanding.BesideOriginals -> after(landing.lastPaste[original.target]?.asOrgChild()) ?: after(original.takeIf { originalsAreHere }) ?: whereCopiedFrom(original)
				is PasteLanding.WhereCopiedFrom -> whereCopiedFrom(original)
				is PasteLanding.IntoPart -> (landing.partId.takeIf(partById::containsKey)) to OrgSlot.End
				is PasteLanding.AfterDrawable -> after(OrgChild.Drawable(landing.drawableId)) ?: (null to OrgSlot.End)
			}

		// Chain insertions sharing an anchor so pasted siblings keep their original order.
		OrgInsertion(container, child, if (slot is OrgSlot.After) OrgSlot.After(lastAfter.put(slot.anchor, child) ?: slot.anchor) else slot)
	}
}

/**
 * Merges pasted deformers into this model's deformer list, placing same-document copies after their previous copy or
 * original (or nearest preceding deformer) and cross-document copies at the end.
 *
 * @param Map<DeformerId, Deformer> pastedByOriginal Pasted deformers keyed by source id.
 * @param PasteLanding              landing          Chosen landing.
 * @param List<DeformerId>          orderWhenCopied  Source document deformer order.
 * @param CopiedFrom                from             Origin document context.
 * @return List<Deformer> Merged deformer list.
 */
internal fun PuppetModel.deformersWith(
	pastedByOriginal: Map<DeformerId, Deformer>,
	landing: PasteLanding,
	orderWhenCopied: List<DeformerId>,
	from: CopiedFrom,
): List<Deformer> {
	if (pastedByOriginal.isEmpty()) {
		return deformers
	}

	val lastPaste = (landing as? PasteLanding.BesideOriginals)?.lastPaste.orEmpty()
	val originalsAreHere = from is CopiedFrom.ThisDocument
	val pastedAfter = HashMap<DeformerId?, MutableList<Deformer>>()
	var earlier: DeformerId? = null

	for (original in orderWhenCopied) {
		earlier = original.takeIf { id -> originalsAreHere && id in deformerById } ?: earlier
		val pasted = pastedByOriginal[original] ?: continue
		val lastPasted = (lastPaste[SelectionTarget.Deformer(original)] as? SelectionTarget.Deformer)?.id?.takeIf(deformerById::containsKey)
		pastedAfter.getOrPut(lastPasted ?: earlier) { ArrayList() }.add(pasted)
	}

	val besideNone = pastedAfter[null].orEmpty()
	val besideAnother = deformers.flatMap { deformer -> listOf(deformer) + pastedAfter[deformer.id].orEmpty() }

	return if (originalsAreHere) besideNone + besideAnother else besideAnother + besideNone
}

/** This node as a [SelectionTarget]. */
private val OrgChild.target: SelectionTarget
	get() =
		when (this) {
			is OrgChild.Part -> SelectionTarget.Part(id)
			is OrgChild.Drawable -> SelectionTarget.Drawable(id)
		}