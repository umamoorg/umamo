package org.umamo.edit.structure

import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.OrgInsertion
import org.umamo.runtime.model.OrgSlot
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel

/**
 * Applies [insertions] to the org tree in order, appending at the end when an anchor is absent.
 * Does not re-derive renderRoot because callers still append the inserted entities themselves.
 *
 * @param List<OrgInsertion> insertions Children to insert, in order.
 * @return PuppetModel The updated model, or [this] when [insertions] is empty.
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
 * Maps each listed org-tree child to its containing part id, or null for the root level.
 *
 * @return Map<OrgChild, PartId?> Container map for listed children.
 */
internal fun PuppetModel.containerByChild(): Map<OrgChild, PartId?> {
	val containers = HashMap<OrgChild, PartId?>()

	// When listed twice, keep the first container in tree order.
	parts.asReversed().forEach { part -> part.children.forEach { child -> containers[child] = part.id } }
	rootChildren.forEach { child -> containers[child] = null }

	return containers
}

/**
 * Returns a copy with [child] inserted at [slot], or appended when the anchor is missing.
 *
 * @param OrgChild child The child to insert.
 * @param OrgSlot  slot  Target slot.
 * @return List<OrgChild> The new list.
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