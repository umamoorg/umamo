package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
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
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.withDerivedRenderRoot

/**
 * Copied objects, with everything a paste needs to put them into a puppet.
 *
 * [model] shares its contents with the document they were copied from, which is safe because a model never changes, so
 * no later edit reaches a copy.  Its objects keep the ids they had there.  A reference to something that was not
 * copied is left as it was, for the paste to resolve.
 *
 * @property PuppetModel                model         The copied parts and drawables, the copied deformers and the parents
 *   above them, and the glue, parameters, art tiles, and artwork entries those use.
 * @property List<DeformerId>           deformerIds   The deformers of [model] that were copied.  The others are there only
 *   to say where the art was, should its parent be gone by the time of the paste.
 * @property Set<SelectionTarget>       targets       Everything that was copied, what a copied part brought included.
 * @property SelectionTarget            active        The one of [targets] whose pasted object is to be the active one.
 * @property Map<OrgChild, PlaceInTree> places        Where each part and drawable at [model]'s top level was in the
 *   document.  One the parts tree did not list has no entry.
 * @property List<DeformerId>           deformerOrder Every deformer the document had, copied or not, in its order.
 */
class ObjectCopy(
	val model: PuppetModel,
	val deformerIds: List<DeformerId>,
	val targets: Set<SelectionTarget>,
	val active: SelectionTarget,
	val places: Map<OrgChild, PlaceInTree>,
	val deformerOrder: List<DeformerId>,
)

/**
 * Where a part or drawable was in the parts tree.
 *
 * @property PartId?        container The part that held it, or null for the top level.
 * @property List<OrgChild> siblings  Everything [container] held, itself included, in order.
 */
class PlaceInTree(
	val container: PartId?,
	val siblings: List<OrgChild>,
)

/**
 * Copies the objects [targets] names.  A part brings its sub-parts and drawables, and not the deformers filed in it.
 * A deformer brings nothing with it.  A drawable with no mesh is copied only with a part it is in.
 *
 * @param Collection<SelectionTarget> targets The objects, in the order their copies are to be numbered.
 * @param SelectionTarget?            active  The active one of them.  The last one copied stands in for one that is not
 *   among them.
 * @return ObjectCopy? The copy, or null when [targets] names nothing that can be copied.
 */
fun PuppetModel.objectCopyOf(targets: Collection<SelectionTarget>, active: SelectionTarget? = null): ObjectCopy? {
	val drawableById = drawables.associateBy { drawable -> drawable.id }
	val partIds = LinkedHashSet<PartId>()
	val drawableIds = LinkedHashSet<DrawableId>()
	val deformerIds = LinkedHashSet<DeformerId>()

	/**
	 * Takes a part and everything under it, or a drawable.
	 *
	 * @param OrgChild child The part or drawable.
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
			parameterLinks = emptyList(),
			parameterTree = emptyList(),
			// The pages stay although most of what was packed on them is not here: a placement means nothing without the
			// size of its page.
			atlas = atlas.copy(tiles = tiles),
			sources = sources.filter { source -> source.id in sourceIds },
		)
	val usedParameters = copied.parameterIdsInUse()
	val containers = containerByChild()
	val copiedTargets =
		buildSet {
			partIds.mapTo(this) { id -> SelectionTarget.Part(id) }
			drawableIds.mapTo(this) { id -> SelectionTarget.Drawable(id) }
			deformerIds.mapTo(this) { id -> SelectionTarget.Deformer(id) }
		}

	return ObjectCopy(
		model = copied.copy(parameters = parameters.filter { parameter -> parameter.id in usedParameters }).withDerivedRenderRoot(),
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
 * Whether [targets] names anything a copy takes ([objectCopyOf]).
 *
 * @param Collection<SelectionTarget> targets The objects.
 * @return Boolean True when it does.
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
 * Parts and drawables in the order the Outliner lists them, those it does not list at the end.
 *
 * @param Set<OrgChild> children The parts and drawables.
 * @return List<OrgChild> The same ones, ordered.
 */
private fun PuppetModel.inPanelOrder(children: Set<OrgChild>): List<OrgChild> {
	val listed = LinkedHashSet<OrgChild>()

	/**
	 * Lists a child and everything under it, once.
	 *
	 * @param OrgChild child The child.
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
 * Every parameter something in this model is keyed on: the geometry keys, channel tracks, and blend shapes with their
 * limits of each object, the keyed offsets of a skin, and the intensity track of a glue.
 *
 * @return Set<ParameterId> The parameters in use.
 */
internal fun PuppetModel.parameterIdsInUse(): Set<ParameterId> {
	val used = HashSet<ParameterId>()

	/**
	 * Adds the parameters a keyform grid is keyed on.
	 *
	 * @param KeyformGrid<*>? grid The grid, or null for none.
	 */
	fun addAxes(grid: KeyformGrid<*>?) {
		grid?.axes?.forEach { axis -> used.add(axis.parameterId) }
	}

	/**
	 * Adds the parameters an object's channel tracks and blend shapes are keyed on.
	 *
	 * @param ChannelGrids               channelGrids The tracks.
	 * @param List<BlendShapeBinding<*>> blendShapes  The blend shapes.
	 */
	fun addTracks(channelGrids: ChannelGrids, blendShapes: List<BlendShapeBinding<*>>) {
		channelGrids.allAxes().forEach { axis -> used.add(axis.parameterId) }

		for (binding in blendShapes) {
			used.add(binding.parameterId)
			binding.limits.forEach { limit -> used.add(limit.parameterId) }
		}
	}

	for (part in parts) {
		addTracks(part.channelGrids, part.blendShapes)
	}

	for (deformer in deformers) {
		when (deformer) {
			is Deformer.Warp -> {
				addAxes(deformer.geometryGrid)
				addTracks(deformer.channelGrids, deformer.blendShapes)
			}

			is Deformer.Rotation -> {
				addAxes(deformer.geometryGrid)
				addTracks(deformer.channelGrids, deformer.blendShapes)
			}
		}
	}

	for (drawable in drawables) {
		addAxes(drawable.geometryGrid)
		addTracks(drawable.channelGrids, drawable.blendShapes)
		drawable.skin?.influences?.forEach { influence -> addAxes(influence.offsetGrid) }
	}

	for (glue in glues) {
		addTracks(glue.channelGrids, emptyList())
	}

	return used
}