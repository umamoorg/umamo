package org.umamo.render.eval

import org.umamo.runtime.model.DEFAULT_DRAW_ORDER
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.RenderNode

/**
 * Node of the resolved per-pose render plan, preserving isolated group boundaries.  Plain grouped
 * parts flatten into the surrounding order; only isolated groups become [RenderPlanComposite] nodes.
 */
sealed interface RenderPlanNode

/** A drawable drawn directly into the current render target. */
class RenderPlanDrawable(val id: DrawableId) : RenderPlanNode

/**
 * An isolated part's subtree.  Renders [children] (back-to-front) into a layer, then composites that
 * layer back as one unit using [composite]'s blend modes/masks and the pose's blended channels
 * (PoseDeformInputs.partCompositeStates keyed by [partId]).
 */
class RenderPlanComposite(
	val partId: PartId,
	val composite: PartComposite,
	val children: List<RenderPlanNode>,
) : RenderPlanNode

/**
 * The per-pose render plan over the draw-order group tree: [renderOrder]'s hierarchical sort with
 * isolated group boundaries kept as [RenderPlanComposite] nodes.  Plain groups flatten away -
 * `renderOrder` IS this plan flattened, so the two can never disagree.
 *
 * @param RenderGroup           root           The draw-order group tree root (`PuppetModel.renderRoot`).
 * @param Map<DrawableId,Float> drawOrder      Blended draw order per drawable (missing → the Cubism default).
 * @param Map<PartId,Float>     partDrawOrders Blended per-group part draw order (missing → the static value).
 * @return List<RenderPlanNode> The plan nodes, back-to-front.
 */
fun renderPlan(
	root: RenderGroup,
	drawOrder: Map<DrawableId, Float>,
	partDrawOrders: Map<PartId, Float> = emptyMap(),
): List<RenderPlanNode> {
	/**
	 * The integer draw order a node sorts by at the current pose.
	 *
	 * @param RenderNode node The render node.
	 * @return Int The draw order, truncated after a small bias.
	 */
	fun sortKey(node: RenderNode): Int =
		when (node) {
			is RenderDrawable -> ((drawOrder[node.id] ?: DEFAULT_DRAW_ORDER.toFloat()) + 0.001f).toInt()
			is RenderGroup -> node.partId?.let { partDrawOrders[it] }?.let { (it + 0.001f).toInt() } ?: node.drawOrder
		}

	/**
	 * Emits a group's children in draw order, nesting a composited part's subtree under a node of its own.
	 *
	 * @param RenderGroup               group The group to emit.
	 * @param ArrayList<RenderPlanNode> into  The list that takes the plan nodes.
	 */
	fun emit(group: RenderGroup, into: ArrayList<RenderPlanNode>) {
		for (child in group.children.sortedBy(::sortKey)) {
			when (child) {
				is RenderDrawable -> {
					into.add(RenderPlanDrawable(child.id))
				}

				is RenderGroup -> {
					val composite = child.composite
					val partId = child.partId

					if (composite != null && partId != null) {
						val subtree = ArrayList<RenderPlanNode>()
						emit(child, subtree)
						into.add(RenderPlanComposite(partId, composite, subtree))
					} else {
						emit(child, into)
					}
				}
			}
		}
	}

	val nodes = ArrayList<RenderPlanNode>()
	emit(root, nodes)

	return nodes
}

/**
 * Flattens a render plan to its drawables in back-to-front order (composite boundaries dropped).
 *
 * @param List<RenderPlanNode> nodes The plan nodes.
 * @return List<DrawableId> The drawables, back-to-front.
 */
fun flattenRenderPlan(nodes: List<RenderPlanNode>): List<DrawableId> {
	val result = ArrayList<DrawableId>()

	/**
	 * Adds a plan node's drawables, in order.
	 *
	 * @param RenderPlanNode node The plan node to walk.
	 */
	fun walk(node: RenderPlanNode) {
		when (node) {
			is RenderPlanDrawable -> result.add(node.id)
			is RenderPlanComposite -> node.children.forEach(::walk)
		}
	}
	nodes.forEach(::walk)

	return result
}

/**
 * The back-to-front paint order for one pose, computed hierarchically over the draw-order group tree.
 * Within each [RenderGroup] the children are stably sorted by an int sort key (a [RenderDrawable] by
 * its own quantized draw order, a sub-[RenderGroup] by its part's draw order, which a parameter may
 * drive), then emitted depth-first.  So a drawable's draw order only sorts it among its group siblings,
 * and a "Group by Draw Order" part moves as a unit - a child can't escape the group's slot.
 *
 * A group-less model is one flat group of all drawables, so this reduces exactly to [paintOrder]'s global
 * sort, quantization included.
 *
 * @param RenderGroup           root           The draw-order group tree root (`PuppetModel.renderRoot`).
 * @param Map<DrawableId,Float> drawOrder      Blended draw order per drawable (missing → the Cubism default).
 * @param Map<PartId,Float>     partDrawOrders Blended per-group part draw order (missing → the static value).
 * @return List<DrawableId> The drawables in back-to-front paint order.
 */
fun renderOrder(
	root: RenderGroup,
	drawOrder: Map<DrawableId, Float>,
	partDrawOrders: Map<PartId, Float> = emptyMap(),
): List<DrawableId> = flattenRenderPlan(renderPlan(root, drawOrder, partDrawOrders))

/**
 * Back-to-front paint order for one pose.  Stably sorts [baseOrder] by quantized blended draw order
 * (`(int)(0.001f + drawOrder)`), breaking ties by parts-tree order to match Cubism stacking.
 * Quantizing prevents sub-ULP blend noise (e.g. 499.99997 vs 500.00003) from shuffling tied
 * drawables.
 *
 * @param List<DrawableId>      baseOrder The model's drawables, in parts-tree back-to-front order.
 * @param Map<DrawableId,Float> drawOrder Blended draw order per drawable (missing → the Cubism default).
 * @return List<DrawableId> The drawables in back-to-front paint order.
 */
fun paintOrder(baseOrder: List<DrawableId>, drawOrder: Map<DrawableId, Float>): List<DrawableId> =
	baseOrder.sortedBy { ((drawOrder[it] ?: DEFAULT_DRAW_ORDER.toFloat()) + 0.001f).toInt() }