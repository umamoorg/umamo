package org.umamo.edit.clipboard

import org.umamo.edit.parameter.freshParameterGroupId
import org.umamo.edit.structure.firstFreeSuffixed
import org.umamo.runtime.eval.EPS_KEY
import org.umamo.runtime.keyform.ChannelValueInterpolator
import org.umamo.runtime.keyform.FormInterpolator
import org.umamo.runtime.keyform.MeshDeltaInterpolator
import org.umamo.runtime.keyform.OutOfSpanKeyPolicy
import org.umamo.runtime.keyform.RotationPivotInterpolator
import org.umamo.runtime.keyform.WarpLatticeInterpolator
import org.umamo.runtime.keyform.withKeyInserted
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterLink
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.unsuffixed

/*
 * Resolves which parameters cross-document pasted objects bind to.
 */

/**
 * A parameter shared between the source and destination documents during a cross-document paste.
 *
 * @property Parameter   copied        Source parameter definition.
 * @property Parameter   used          Destination parameter bound after paste.
 * @property Boolean     gotEndKeys    Whether endpoint keys were inserted where [used]'s range extends past [copied]'s.
 * @property List<Float> keysPastRange Pasted key values outside [used]'s range.
 */
class MatchedParameter(
	val copied: Parameter,
	val used: Parameter,
	val gotEndKeys: Boolean,
	val keysPastRange: List<Float>,
)

/**
 * Result of rekeying a copied model onto destination parameters.
 *
 * @property PuppetModel                   copied      Rekeyed copy model.
 * @property Map<ParameterId, ParameterId> idByCopied  Source-to-destination parameter id mapping.
 * @property Set<ParameterId>              withEndKeys Destination parameters that received extended endpoint keys.
 * @property Set<ParameterId>              inBoth      Source parameters that also exist in the destination document.
 */
internal class ParameterMatching(
	val copied: PuppetModel,
	val idByCopied: Map<ParameterId, ParameterId>,
	val withEndKeys: Set<ParameterId>,
	val inBoth: Set<ParameterId>,
)

/**
 * Maps each parameter in [copied] to an existing destination parameter or a newly added one.
 *
 * Parameters with matching id and kind are reused unless [from] selects [MatchingParameters.AddAsNew].  When a reused
 * parameter's range extends beyond the source range, axes reaching the source endpoint receive an extended key at the
 * destination endpoint so evaluation does not hide the object.
 *
 * @param PuppetModel     copied Copied objects model.
 * @param AnotherDocument from   Cross-document paste context.
 * @return ParameterMatching Rekeyed model and mapping metadata.
 */
internal fun PuppetModel.parametersMatched(copied: PuppetModel, from: CopiedFrom.AnotherDocument): ParameterMatching {
	val ownById = parameters.associateBy { parameter -> parameter.id }
	val inBothById = copied.parameters.mapNotNull { parameter -> ownById[parameter.id]?.takeIf { own -> own.kind == parameter.kind } }.associateBy { own -> own.id }
	val matchedById =
		when (from.matchingParameters) {
			MatchingParameters.UseDocuments -> inBothById
			MatchingParameters.AddAsNew -> emptyMap()
		}
	val toAdd = copied.parameters.filter { parameter -> parameter.id !in matchedById }
	// Reserve opened-file and claimed ids only for newly suffixed names; a free id can still be kept directly.
	val passedOver = from.opened.parameters.map { parameter -> parameter.id } + from.claimedParameterIds
	val addedIds = idsOfCopies(toAdd.map { parameter -> parameter.id }, parameters.map { parameter -> parameter.id }, ParameterId::raw, ::ParameterId, passedOver)
	val addedNames = keptOrNumbered(toAdd.map { parameter -> parameter.name }, parameters.map { parameter -> parameter.name }) { name, taken -> firstFreeSuffixed(unsuffixed(name), taken) }
	val addedById = toAdd.mapIndexed { index, parameter -> parameter.id to parameter.copy(id = addedIds.getValue(parameter.id), name = addedNames[index]) }.toMap()
	val usedByCopied = copied.parameters.associateWith { parameter -> (matchedById[parameter.id] ?: addedById.getValue(parameter.id)) }
	val rekeying = ParameterRekeying(usedByCopied)

	return ParameterMatching(rekeying.rekeyed(copied), usedByCopied.entries.associate { (parameter, used) -> parameter.id to used.id }, rekeying.withEndKeys, inBothById.keys)
}

/**
 * Rekeys copied objects onto target parameters.
 *
 * @property Map<Parameter, Parameter> usedByCopied Source-to-target parameter mapping.
 */
private class ParameterRekeying(private val usedByCopied: Map<Parameter, Parameter>) {
	/** Destination parameters that received extended endpoint keys during rekeying. */
	val withEndKeys = HashSet<ParameterId>()

	private val moveById = usedByCopied.entries.associateBy { (copied, _) -> copied.id }

	/**
	 * Maps a source parameter id to its target id, or returns [id] if unmapped.
	 *
	 * @param ParameterId id Source parameter id.
	 * @return ParameterId Mapped parameter id.
	 */
	private fun idFor(id: ParameterId): ParameterId = moveById[id]?.value?.id ?: id

	/**
	 * Returns [model] with all parameter references and grids rekeyed.
	 *
	 * @param PuppetModel model Copied objects model.
	 * @return PuppetModel Rekeyed model.
	 */
	fun rekeyed(model: PuppetModel): PuppetModel =
		model.copy(
			parameters = model.parameters.map(usedByCopied::getValue),
			parameterLinks = model.parameterLinks.map { link -> ParameterLink(idFor(link.horizontal), idFor(link.vertical)) },
			parameterTree = nodesFor(model.parameterTree),
			parts = model.parts.map { part -> part.copy(channelGrids = tracksFor(part.channelGrids), blendShapes = blendShapesFor(part.blendShapes)) },
			deformers = model.deformers.map(::deformerFor),
			drawables = model.drawables.map(::drawableFor),
			glues = model.glues.map { glue -> glue.copy(channelGrids = tracksFor(glue.channelGrids)) },
		)

	/**
	 * Remaps parameter ids in tree nodes.
	 *
	 * @param List<ParameterNode> nodes Source nodes.
	 * @return List<ParameterNode> Remapped nodes.
	 */
	private fun nodesFor(nodes: List<ParameterNode>): List<ParameterNode> =
		nodes.map { node ->
			when (node) {
				is ParameterNode.Param -> ParameterNode.Param(idFor(node.id))
				is ParameterNode.Group -> node.copy(children = nodesFor(node.children))
			}
		}

	/**
	 * Rekeys a deformer.
	 *
	 * @param Deformer deformer Source deformer.
	 * @return Deformer Rekeyed deformer.
	 */
	private fun deformerFor(deformer: Deformer): Deformer =
		when (deformer) {
			is Deformer.Warp -> {
				deformer.copy(
					geometryGrid = deformer.geometryGrid?.let { grid -> gridFor(grid, WarpLatticeInterpolator) },
					channelGrids = tracksFor(deformer.channelGrids),
					blendShapes = blendShapesFor(deformer.blendShapes),
				)
			}

			is Deformer.Rotation -> {
				deformer.copy(
					geometryGrid = deformer.geometryGrid?.let { grid -> gridFor(grid, RotationPivotInterpolator) },
					channelGrids = tracksFor(deformer.channelGrids),
					blendShapes = blendShapesFor(deformer.blendShapes),
				)
			}
		}

	/**
	 * Rekeys a drawable, including skin-influence offset grids.
	 *
	 * @param Drawable drawable Source drawable.
	 * @return Drawable Rekeyed drawable.
	 */
	private fun drawableFor(drawable: Drawable): Drawable =
		drawable.copy(
			geometryGrid = drawable.geometryGrid?.let { grid -> gridFor(grid, MeshDeltaInterpolator) },
			channelGrids = tracksFor(drawable.channelGrids),
			blendShapes = blendShapesFor(drawable.blendShapes),
			skin = drawable.skin?.let { skin -> SkinBinding(skin.influences.map { influence -> influence.copy(offsetGrid = influence.offsetGrid?.let { grid -> gridFor(grid, MeshDeltaInterpolator) }) }) },
		)

	/**
	 * Rekeys channel grids.
	 *
	 * @param ChannelGrids tracks Source channel grids.
	 * @return ChannelGrids Rekeyed channel grids.
	 */
	private fun tracksFor(tracks: ChannelGrids): ChannelGrids = ChannelGrids(tracks.gridsByChannel.mapValues { (_, grid) -> gridFor(grid, ChannelValueInterpolator) })

	/**
	 * Remaps blend-shape parameter and limit ids.  Blend shapes clamp past endpoints, so no end keys are added.
	 *
	 * @param List<BlendShapeBinding<TForm>> blendShapes Source blend shapes.
	 * @return List<BlendShapeBinding<TForm>> Remapped blend shapes.
	 */
	private fun <TForm : Any> blendShapesFor(blendShapes: List<BlendShapeBinding<TForm>>): List<BlendShapeBinding<TForm>> =
		blendShapes.map { binding -> binding.copy(parameterId = idFor(binding.parameterId), limits = binding.limits.map { limit -> limit.copy(parameterId = idFor(limit.parameterId)) }) }

	/**
	 * Rekeys a grid and inserts extended endpoint keys where required by target parameter ranges.
	 *
	 * @param KeyformGrid<TForm>      grid         Source grid.
	 * @param FormInterpolator<TForm> interpolator Grid form interpolator.
	 * @return KeyformGrid<TForm> Rekeyed grid.
	 */
	private fun <TForm> gridFor(grid: KeyformGrid<TForm>, interpolator: FormInterpolator<TForm>): KeyformGrid<TForm> {
		var working = KeyformGrid(grid.axes.map { axis -> KeyformAxis(idFor(axis.parameterId), axis.keys) }, grid.cells)

		for (axis in grid.axes) {
			val (copied, used) = moveById[axis.parameterId] ?: continue

			for (end in newEndsOf(axis.keys, copied, used)) {
				val extended = working.withKeyInserted(used.id, end, interpolator, OutOfSpanKeyPolicy.Extend)

				if (extended !== working) {
					withEndKeys.add(used.id)
					working = extended
				}
			}
		}

		return working
	}

	/**
	 * Returns target range endpoints beyond [keys] where [keys] already reached the corresponding [copied] endpoint.
	 *
	 * @param FloatArray keys   Ascending key values on [copied].
	 * @param Parameter  copied Source parameter.
	 * @param Parameter  used   Target parameter.
	 * @return List<Float> Endpoints requiring extended keys.
	 */
	private fun newEndsOf(keys: FloatArray, copied: Parameter, used: Parameter): List<Float> {
		if (keys.isEmpty()) {
			return emptyList()
		}

		return listOfNotNull(
			used.min.takeIf { end -> end < keys.first() && keys.first() <= copied.min + EPS_KEY },
			used.max.takeIf { end -> end > keys.last() && keys.last() >= copied.max - EPS_KEY },
		)
	}
}

/**
 * Pairs each parameter id with its enclosing group name (or null) in panel order.
 *
 * @return List<Pair<ParameterId, String?>> Parameters with group names.
 */
internal fun PuppetModel.parametersWithGroupNames(): List<Pair<ParameterId, String?>> {
	val listed = LinkedHashMap<ParameterId, String?>()

	/**
	 * Recursively records parameters under [nodes].
	 *
	 * @param List<ParameterNode> nodes     Nodes to traverse.
	 * @param String?             groupName Enclosing group name, or null.
	 */
	fun list(nodes: List<ParameterNode>, groupName: String?) {
		for (node in nodes) {
			when (node) {
				is ParameterNode.Param -> listed[node.id] = groupName
				is ParameterNode.Group -> list(node.children, node.name)
			}
		}
	}

	list(parameterTree, null)
	parameters.forEach { parameter -> listed.getOrPut(parameter.id) { null } }

	return listed.toList()
}

/**
 * Inserts [added] parameters into the parameter tree, appending to matching groups by name or creating new groups at the
 * end.
 *
 * @param List<Pair<ParameterId, String?>> added Parameter ids paired with target group names (or null for root).
 * @return PuppetModel Model with updated parameter tree.
 */
internal fun PuppetModel.withParametersListed(added: List<Pair<ParameterId, String?>>): PuppetModel {
	if (parameterTree.isEmpty() && added.all { (_, groupName) -> groupName == null }) {
		return this
	}

	val addedIds = added.mapTo(HashSet()) { (id, _) -> id }
	val leavesByGroupName = added.groupBy({ (_, groupName) -> groupName }, { (id, _) -> ParameterNode.Param(id) })
	val listed = copy(parameterTree = parameterTree.ifEmpty { parameters.filter { parameter -> parameter.id !in addedIds }.map { parameter -> ParameterNode.Param(parameter.id) } })

	return leavesByGroupName.entries.fold(listed) { model, (groupName, leaves) ->
		val group = groupName?.let { name -> firstGroupNamed(model.parameterTree, name) }
		val tree =
			when {
				groupName == null -> model.parameterTree + leaves
				group == null -> model.parameterTree + ParameterNode.Group(model.freshParameterGroupId(), groupName, initiallyOpen = true, children = leaves)
				else -> model.parameterTree.withAddedToGroup(group.id, leaves)
			}

		model.copy(parameterTree = tree)
	}
}

/**
 * Finds the first group named [name] in depth-first panel order.
 *
 * @param List<ParameterNode> nodes Nodes to search.
 * @param String              name  Target group name.
 * @return ParameterNode.Group? Matching group, or null.
 */
private fun firstGroupNamed(nodes: List<ParameterNode>, name: String): ParameterNode.Group? =
	nodes.filterIsInstance<ParameterNode.Group>().firstNotNullOfOrNull { group -> group.takeIf { group.name == name } ?: firstGroupNamed(group.children, name) }

/**
 * Appends [added] nodes to the group matching [groupId].
 *
 * @param ParameterGroupId    groupId Target group id.
 * @param List<ParameterNode> added   Nodes to append.
 * @return List<ParameterNode> Updated nodes.
 */
private fun List<ParameterNode>.withAddedToGroup(groupId: ParameterGroupId, added: List<ParameterNode>): List<ParameterNode> =
	map { node ->
		when (node) {
			is ParameterNode.Param -> node
			is ParameterNode.Group -> node.copy(children = if (node.id == groupId) node.children + added else node.children.withAddedToGroup(groupId, added))
		}
	}