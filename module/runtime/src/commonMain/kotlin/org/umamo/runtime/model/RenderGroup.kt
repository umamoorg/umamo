package org.umamo.runtime.model

/**
 * A node in the render-order tree (Cubism's draw-order group hierarchy).  Drawables sort only among
 * siblings within their group, and a grouped part sorts as a single unit using its own draw order.
 */
sealed interface RenderNode

/** A drawable leaf; its sort key is its own pose-blended draw order, quantised to an int. */
data class RenderDrawable(val id: DrawableId) : RenderNode

/**
 * A draw-order group: the implicit root, or a part whose [PartGroupMode] is Grouped or Isolated.
 * Its [children] sort among themselves; the group as a whole takes [drawOrder] as its sort key in
 * its parent.
 *
 * @param PartId?          partId       The owning part, or null for the implicit root.
 * @param Int              drawOrder    The part's default-pose draw order (static fallback sort key).
 * @param List<RenderNode> children     The group's members, in parts-panel (authoring) order.
 * @param ChannelGrids     channelGrids The owning part's per-channel keyform tracks.  DRAW_ORDER
 *                                      blends into the sort key; OPACITY and colors feed an
 *                                      isolated part's composite.  Unkeyed channels fall back to
 *                                      [drawOrder] or [composite].
 * @param PartComposite?   composite    The owning part's compositing settings, or null when not
 *                                      isolated.
 */
data class RenderGroup(
	val partId: PartId?,
	val drawOrder: Int,
	val children: List<RenderNode>,
	val channelGrids: ChannelGrids = ChannelGrids.Empty,
	val composite: PartComposite? = null,
) : RenderNode