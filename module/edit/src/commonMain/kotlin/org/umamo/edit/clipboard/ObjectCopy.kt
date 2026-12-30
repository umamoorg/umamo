package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.isBone
import org.umamo.edit.structure.containerByChild
import org.umamo.runtime.eval.allAxes
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.withDerivedRenderRoot

/** Empty key array for parameters referenced without keys (e.g. blend-shape limits). */
private val NO_KEYS = FloatArray(0)

/**
 * Copied objects with the context needed to paste them into a puppet.
 *
 * [model] is immutable, so sharing contents with the source document isolates the copy from later edits.  Copied objects
 * keep their original ids; references to uncopied objects remain intact for paste-time resolution.
 *
 * @property PuppetModel                model         Copied parts, drawables, deformers (with ancestor parents), glue,
 *                                                    parameters (with groups and links), art tiles, and source entries.
 * @property List<DeformerId>           deformerIds   Copied deformers in [model], excluding ancestor-only context deformers.
 * @property Set<SelectionTarget>       targets       All copied targets, including descendants pulled in by copied parts.
 * @property SelectionTarget            active        Copied target whose paste becomes active.
 * @property Map<OrgChild, PlaceInTree> places        Original parts-tree positions for top-level items in [model].
 * @property List<DeformerId>           deformerOrder Full source deformer order, or only copied deformers when loaded
 *                                                    via [objectCopyFrom].
 */
class ObjectCopy(
	val model: PuppetModel,
	val deformerIds: List<DeformerId>,
	val targets: Set<SelectionTarget>,
	val active: SelectionTarget,
	val places: Map<OrgChild, PlaceInTree>,
	val deformerOrder: List<DeformerId>,
)

/** Whether the copy contains only bones. */
val ObjectCopy.holdsOnlyBones: Boolean get() = targets.all(model::isBone)

/**
 * Original position of a part or drawable in the parts tree.
 *
 * @property PartId?        container Parent part id, or null for the top level.
 * @property List<OrgChild> siblings  Ordered children of [container], including this item.
 */
class PlaceInTree(
	val container: PartId?,
	val siblings: List<OrgChild>,
)

/**
 * Copies [targets] from this model.  Parts include descendant parts and drawables (excluding deformers filed under
 * them).  Deformers copy alone.  Meshless drawables are included only via an enclosing part.
 *
 * @param Collection<SelectionTarget> targets Targets to copy, in numbering order.
 * @param SelectionTarget?            active  Active target, falling back to the last copied target.
 * @return ObjectCopy? The copy, or null if nothing in [targets] is copyable.
 */
fun PuppetModel.objectCopyOf(targets: Collection<SelectionTarget>, active: SelectionTarget? = null): ObjectCopy? {
	val drawableById = drawables.associateBy { drawable -> drawable.id }
	val partIds = LinkedHashSet<PartId>()
	val drawableIds = LinkedHashSet<DrawableId>()
	val deformerIds = LinkedHashSet<DeformerId>()

	/**
	 * Collects a drawable, or a part and its descendants.
	 *
	 * @param OrgChild child Part or drawable to collect.
	 */
	fun take(child: OrgChild) {
		when (child) {
			is OrgChild.Drawable -> {
				if (child.id in drawableById) {
					drawableIds.add(child.id)
				}
			}

			is OrgChild.Part -> {
				val part = partById[child.id] ?: return

				if (partIds.add(child.id)) {
					part.children.forEach(::take)
				}
			}
		}
	}

	for (target in targets) {
		when (target) {
			is SelectionTarget.Part -> {
				take(OrgChild.Part(target.id))
			}

			is SelectionTarget.Drawable -> {
				if (drawableById[target.id]?.mesh != null) {
					take(OrgChild.Drawable(target.id))
				}
			}

			is SelectionTarget.Deformer -> {
				if (target.id in deformerById) {
					deformerIds.add(target.id)
				}
			}
		}
	}

	if (partIds.isEmpty() && drawableIds.isEmpty() && deformerIds.isEmpty()) {
		return null
	}

	val copiedChildren: Set<OrgChild> = partIds.mapTo(LinkedHashSet<OrgChild>()) { id -> OrgChild.Part(id) } + drawableIds.map { id -> OrgChild.Drawable(id) }
	val copiedDrawables = drawableIds.map { id -> drawableById.getValue(id) }
	val copiedParts = partIds.map { id -> partById.getValue(id) }.map { part -> part.copy(children = part.children.filter(copiedChildren::contains)) }
	val heldChildren = copiedParts.flatMapTo(HashSet()) { part -> part.children }
	val parentsAbove =
		(deformerIds + copiedDrawables.mapNotNull { drawable -> drawable.parentDeformerId })
			.flatMapTo(HashSet()) { id -> deformerChain(id).map { deformer -> deformer.id } } - deformerIds
	val tileIds = copiedDrawables.mapNotNullTo(HashSet()) { drawable -> drawable.atlasTileId }
	val tiles = atlas.tiles.filter { tile -> tile.id in tileIds }
	val sourceIds = tiles.mapNotNullTo(HashSet()) { tile -> tile.source?.sourceId }
	val copied =
		copy(
			parts = copiedParts,
			deformers = deformerIds.map { id -> deformerById.getValue(id) } + deformers.filter { deformer -> deformer.id in parentsAbove },
			drawables = copiedDrawables,
			rootChildren = inPanelOrder(copiedChildren - heldChildren),
			rootPartId = null,
			glues = glues.filter { glue -> glue.meshA in drawableIds && glue.meshB in drawableIds },
			// Retain atlas pages so tile placements keep their page dimensions.
			atlas = atlas.copy(tiles = tiles),
			sources = sources.filter { source -> source.id in sourceIds },
		)
	val containers = containerByChild()
	val copiedTargets = targetsOf(partIds, drawableIds, deformerIds)

	return ObjectCopy(
		model = copied.withOnlyUsedParameters().withDerivedRenderRoot(),
		deformerIds = deformerIds.toList(),
		targets = copiedTargets,
		active = active?.takeIf(copiedTargets::contains) ?: targets.last(copiedTargets::contains),
		places =
			copied.rootChildren.filter(containers::containsKey).associateWith { child ->
				val container = containers[child]

				PlaceInTree(container, if (container == null) rootChildren else partById.getValue(container).children)
			},
		deformerOrder = deformers.map { deformer -> deformer.id },
	)
}

/**
 * Reconstructs an [ObjectCopy] from a serialized [ObjectCopy.model] without source-document tree positions.
 *
 * @param PuppetModel      model         Serialized copy model.
 * @param List<DeformerId> deformerIds   Copied deformer ids in [model], excluding ancestor-only deformers.
 * @param List<DeformerId> deformerOrder Copied deformer ids in source document order.
 * @param SelectionTarget  active        Active copied target.
 * @return ObjectCopy? Reconstructed copy, or null if the arguments are inconsistent with [model].
 */
fun objectCopyFrom(model: PuppetModel, deformerIds: List<DeformerId>, deformerOrder: List<DeformerId>, active: SelectionTarget): ObjectCopy? {
	val targets = targetsOf(model.parts.map { part -> part.id }, model.drawables.map { drawable -> drawable.id }, deformerIds)

	if (active !in targets || !deformerIds.all(model.deformerById::containsKey) || deformerOrder.toSet() != deformerIds.toSet()) {
		return null
	}

	return ObjectCopy(model, deformerIds, targets, active, places = emptyMap(), deformerOrder)
}

/**
 * Builds the combined [SelectionTarget] set for copied parts, drawables, and deformers.
 *
 * @param Collection<PartId>     partIds     Part ids.
 * @param Collection<DrawableId> drawableIds Drawable ids.
 * @param Collection<DeformerId> deformerIds Deformer ids.
 * @return Set<SelectionTarget> Combined target set in parts, drawables, deformers order.
 */
private fun targetsOf(partIds: Collection<PartId>, drawableIds: Collection<DrawableId>, deformerIds: Collection<DeformerId>): Set<SelectionTarget> =
	buildSet {
		partIds.mapTo(this) { id -> SelectionTarget.Part(id) }
		drawableIds.mapTo(this) { id -> SelectionTarget.Drawable(id) }
		deformerIds.mapTo(this) { id -> SelectionTarget.Deformer(id) }
	}

/**
 * Returns whether [targets] contains at least one object copyable by [objectCopyOf].
 *
 * @param Collection<SelectionTarget> targets Candidate targets.
 * @return Boolean Whether any target can be copied.
 */
fun PuppetModel.canCopyObjects(targets: Collection<SelectionTarget>): Boolean =
	targets.any { target ->
		when (target) {
			is SelectionTarget.Part -> target.id in partById
			is SelectionTarget.Drawable -> drawables.any { drawable -> drawable.id == target.id && drawable.mesh != null }
			is SelectionTarget.Deformer -> target.id in deformerById
		}
	}

/**
 * Orders [children] to match the Outliner traversal, appending any unlisted items at the end.
 *
 * @param Set<OrgChild> children Items to order.
 * @return List<OrgChild> Ordered items.
 */
private fun PuppetModel.inPanelOrder(children: Set<OrgChild>): List<OrgChild> {
	val listed = LinkedHashSet<OrgChild>()

	/**
	 * Visits [child] and its descendants once.
	 *
	 * @param OrgChild child Current node.
	 */
	fun list(child: OrgChild) {
		if (listed.add(child) && child is OrgChild.Part) {
			partById[child.id]?.children?.forEach(::list)
		}
	}

	rootChildren.forEach(::list)

	return listed.filter(children::contains) + (children - listed)
}

/**
 * Removes parameters unused by any keyform, along with orphaned links and empty panel groups.
 *
 * @return PuppetModel Filtered model.
 */
internal fun PuppetModel.withOnlyUsedParameters(): PuppetModel {
	val used = parameterIdsInUse()

	return copy(
		parameters = parameters.filter { parameter -> parameter.id in used },
		parameterLinks = parameterLinks.filter { link -> link.horizontal in used && link.vertical in used },
		parameterTree = parameterTree.keepingOnly(used),
	)
}

/**
 * Filters parameter tree nodes to [ids], dropping groups that become empty.
 *
 * @param Set<ParameterId> ids Parameter ids to keep.
 * @return List<ParameterNode> Filtered nodes.
 */
private fun List<ParameterNode>.keepingOnly(ids: Set<ParameterId>): List<ParameterNode> =
	mapNotNull { node ->
		when (node) {
			is ParameterNode.Param -> node.takeIf { node.id in ids }
			is ParameterNode.Group -> node.children.keepingOnly(ids).takeIf { children -> children.isNotEmpty() }?.let { children -> node.copy(children = children) }
		}
	}

/**
 * Returns every parameter id referenced in this model ([forEachKeyedParameter]).
 *
 * @return Set<ParameterId> Parameter ids in use.
 */
internal fun PuppetModel.parameterIdsInUse(): Set<ParameterId> = buildSet { forEachKeyedParameter { id, _ -> add(id) } }

/**
 * Visits every parameter-keyed site in this model: geometry grids, channel tracks, blend shapes and their limits, skin
 * influence offset grids, and glue intensity tracks.
 *
 * @param Function visit Receives each parameter id and its keys (empty for blend-shape limits).
 */
internal fun PuppetModel.forEachKeyedParameter(visit: (ParameterId, FloatArray) -> Unit) {
	/**
	 * Visits each axis of [grid].
	 *
	 * @param KeyformGrid<*>? grid Grid to visit, or null.
	 */
	fun visitAxes(grid: KeyformGrid<*>?) {
		grid?.axes?.forEach { axis -> visit(axis.parameterId, axis.keys) }
	}

	/**
	 * Visits all channel-grid axes and blend shapes.
	 *
	 * @param ChannelGrids               channelGrids Channel grids.
	 * @param List<BlendShapeBinding<*>> blendShapes  Blend-shape bindings.
	 */
	fun visitTracks(channelGrids: ChannelGrids, blendShapes: List<BlendShapeBinding<*>>) {
		channelGrids.allAxes().forEach { axis -> visit(axis.parameterId, axis.keys) }

		for ((parameterId, keys, _, _, limits) in blendShapes) {
			visit(parameterId, keys)
			limits.forEach { limit -> visit(limit.parameterId, NO_KEYS) }
		}
	}

	for (part in parts) {
		visitTracks(part.channelGrids, part.blendShapes)
	}

	for (deformer in deformers) {
		when (deformer) {
			is Deformer.Warp -> {
				visitAxes(deformer.geometryGrid)
				visitTracks(deformer.channelGrids, deformer.blendShapes)
			}

			is Deformer.Rotation -> {
				visitAxes(deformer.geometryGrid)
				visitTracks(deformer.channelGrids, deformer.blendShapes)
			}
		}
	}

	for (drawable in drawables) {
		visitAxes(drawable.geometryGrid)
		visitTracks(drawable.channelGrids, drawable.blendShapes)
		drawable.skin?.influences?.forEach { influence -> visitAxes(influence.offsetGrid) }
	}

	for (glue in glues) {
		visitTracks(glue.channelGrids, emptyList())
	}
}