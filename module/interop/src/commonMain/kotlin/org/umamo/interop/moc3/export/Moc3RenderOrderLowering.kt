package org.umamo.interop.moc3.export

import org.umamo.format.moc3.model.RenderOrderChild
import org.umamo.format.moc3.model.RenderOrderGroup
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.RenderNode

/**
 * Lowers the runtime's render tree into MOC3 draw-group records (group 0 is the root, parents
 * precede children).  Every exported art mesh must appear exactly once across the tree; children
 * whose drawable or part is absent from [plan] are skipped.
 *
 * @param PuppetModel   puppet The rig whose render tree is lowered.
 * @param Moc3IndexPlan plan   The file's addressing scheme.
 * @return List<RenderOrderGroup> The draw-group records, root first.
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
internal fun lowerRenderOrder(puppet: PuppetModel, plan: Moc3IndexPlan): List<RenderOrderGroup> {
	val groups = ArrayList<RenderOrderGroup>()

	/**
	 * Allocates a record for [group] and its sub-groups, returning its index.  The slot is reserved
	 * before walking children so nested groups already have their indices.
	 *
	 * @param RenderGroup group The subtree root.
	 * @return Int The allocated record index.
	 */
	fun allocate(group: RenderGroup): Int {
		val recordIndex = groups.size
		// Placeholder, replaced below: the slot must exist before the children can reference it.
		groups.add(RenderOrderGroup(emptyList()))
		val children = ArrayList<RenderOrderChild>(group.children.size)

		for (child: RenderNode in group.children) {
			when (child) {
				is RenderDrawable -> {
					val drawableIndex = plan.drawableIndex(child.id)

					if (drawableIndex >= 0) {
						// MOC3 §5.6 render-order child kind 0: an art-mesh leaf.  groupIndex is unused for a leaf.
						children.add(RenderOrderChild(kind = 0, index = drawableIndex, groupIndex = 0))
					}
				}

				is RenderGroup -> {
					val partIndex = plan.partIndex(child.partId)

					// Check the part before allocating so skipped sketch parts do not leave unreachable
					// groups in the table (their drawables are omitted as well).
					if (partIndex >= 0) {
						val childRecord = allocate(child)
						// Kind 1: a "group by draw order" part, whose members live in the named record.
						children.add(RenderOrderChild(kind = 1, index = partIndex, groupIndex = childRecord))
					}
				}
			}
		}

		groups[recordIndex] = RenderOrderGroup(children)

		return recordIndex
	}

	allocate(puppet.renderRoot)

	return groups
}