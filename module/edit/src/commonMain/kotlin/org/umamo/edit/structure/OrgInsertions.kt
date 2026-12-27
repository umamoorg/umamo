package org.umamo.edit.structure

import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.OrgInsertion
import org.umamo.runtime.model.OrgSlot
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel

/**
 * This model with [insertions] made in its org tree, in order: each child goes directly after or before its anchor
 * among the container's children as they stand at that moment (an earlier insertion included), or at the end when the
 * slot says so or the anchor is not there any more.  The render order is not derived here, since the caller has the
 * children themselves still to add.
 *
 * @param List<OrgInsertion> insertions The children to place, in order.
 * @return PuppetModel The model with the children placed; this one when there is nothing to place.
 */
internal fun PuppetModel.withInsertions(insertions: List<OrgInsertion>): PuppetModel {
	if (insertions.isEmpty()) {
		return this
	}

	var root = rootChildren
	val childrenByPart = LinkedHashMap<PartId, List<OrgChild>>()

	for ((id, _, children) in parts) {
		childrenByPart[id] = children
	}

	for ((container, child, slot) in insertions) {
		if (container == null) {
			root = root.withInserted(child, slot)
		} else {
			childrenByPart[container] = childrenByPart.getValue(container).withInserted(child, slot)
		}
	}

	val placedParts =
		parts.map { part ->
			val children = childrenByPart.getValue(part.id)
			if (children === part.children) part else part.copy(children = children)
		}

	return copy(parts = placedParts, rootChildren = root)
}

/**
 * What holds each part and drawable the parts tree lists.
 *
 * @return Map<OrgChild, PartId?> The part each is in, or null for the top level.  One the tree does not list has no entry.
 */
internal fun PuppetModel.containerByChild(): Map<OrgChild, PartId?> {
	val containers = HashMap<OrgChild, PartId?>()

	// Listed twice, a child is where the tree shows it first.
	parts.asReversed().forEach { part -> part.children.forEach { child -> containers[child] = part.id } }
	rootChildren.forEach { child -> containers[child] = null }

	return containers
}

/**
 * This list with [child] at [slot]: after or before the anchor when the list holds it, else at the end.
 *
 * @param OrgChild child The child to place.
 * @param OrgSlot  slot  Where it goes.
 * @return List<OrgChild> The grown list.
 */
private fun List<OrgChild>.withInserted(child: OrgChild, slot: OrgSlot): List<OrgChild> {
	val index =
		when (slot) {
			is OrgSlot.After -> indexOf(slot.anchor).let { anchorIndex -> if (anchorIndex < 0) size else anchorIndex + 1 }
			is OrgSlot.Before -> indexOf(slot.anchor).let { anchorIndex -> if (anchorIndex < 0) size else anchorIndex }
			OrgSlot.End -> size
		}
	val grown = ArrayList<OrgChild>(size + 1)
	grown.addAll(this)
	grown.add(index, child)

	return grown
}