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
 * Which parameters objects from another document are keyed on once they are pasted.
 */

/**
 * A parameter pasted objects from another document are keyed on that this document already had.
 *
 * @property Parameter   copied        The parameter in the document the objects are from.
 * @property Parameter   used          This document's own, which they are keyed on now.
 * @property Boolean     gotEndKeys    Whether keys were added at the ends of [used]'s range, which goes past [copied]'s.
 * @property List<Float> keysPastRange The values of the pasted keys that are outside [used]'s range, where no pose reaches them.
 */
class MatchedParameter(
	val copied: Parameter,
	val used: Parameter,
	val gotEndKeys: Boolean,
	val keysPastRange: List<Float>,
)

/**
 * Copied objects, keyed on the parameters they are to be pasted on.
 *
 * @property PuppetModel                   copied      The copy with those parameters in place of its own, in what is keyed
 *   on them and in its lists.  The ones the document lacks are as they are to be added to it.
 * @property Map<ParameterId, ParameterId> idByCopied  Each copied parameter's id, with the one that took its place.
 * @property Set<ParameterId>              withEndKeys The parameters that keys were added for at an end of the range.
 * @property Set<ParameterId>              inBoth      The copied parameters the document has too, whether its own took their
 *   place or not.
 */
internal class ParameterMatching(
	val copied: PuppetModel,
	val idByCopied: Map<ParameterId, ParameterId>,
	val withEndKeys: Set<ParameterId>,
	val inBoth: Set<ParameterId>,
)

/**
 * Finds a parameter of this document for each one objects from another document are keyed on.
 *
 * One of the same id and kind is the same parameter, unless [from] asks for the copied one to be added as new.  Any other
 * is to be added, under a new id and name where this document has them.
 *
 * Keys keep their values.  Where this document's range goes past the copied one, an object that was keyed up to that end
 * gets a key at the new end with the same form, since a pose outside its keys would hide it.  One whose keys stopped short
 * was hidden there already, and stays so.
 *
 * @param PuppetModel     copied The copied objects' model.
 * @param AnotherDocument from   What the paste knows of this document.
 * @return ParameterMatching The objects on their new parameters.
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
	// A free id is kept even when the opened file had it: a parameter by that id means what the old one did.
	val passedOver = from.opened.parameters.map { parameter -> parameter.id } + from.claimedParameterIds
	val addedIds = idsOfCopies(toAdd.map { parameter -> parameter.id }, parameters.map { parameter -> parameter.id }, ParameterId::raw, ::ParameterId, passedOver)
	val addedNames = keptOrNumbered(toAdd.map { parameter -> parameter.name }, parameters.map { parameter -> parameter.name }) { name, taken -> firstFreeSuffixed(unsuffixed(name), taken) }
	val addedById = toAdd.mapIndexed { index, parameter -> parameter.id to parameter.copy(id = addedIds.getValue(parameter.id), name = addedNames[index]) }.toMap()
	val usedByCopied = copied.parameters.associateWith { parameter -> (matchedById[parameter.id] ?: addedById.getValue(parameter.id)) }
	val rekeying = ParameterRekeying(usedByCopied)

	return ParameterMatching(rekeying.rekeyed(copied), usedByCopied.entries.associate { (parameter, used) -> parameter.id to used.id }, rekeying.withEndKeys, inBothById.keys)
}

/**
 * Keys copied objects on other parameters.
 *
 * @property Map<Parameter, Parameter> usedByCopied Each copied parameter, with the one that takes its place.
 */
private class ParameterRekeying(private val usedByCopied: Map<Parameter, Parameter>) {
	/** The parameters keys were added for at an end of the range, among what was rekeyed so far. */
	val withEndKeys = HashSet<ParameterId>()

	private val moveById = usedByCopied.entries.associateBy { (copied, _) -> copied.id }

	/**
	 * The id that takes the place of a copied parameter's.
	 *
	 * @param ParameterId id The copied id.
	 * @return ParameterId The new one, or the same for a parameter the copied document did not have either.
	 */
	private fun idFor(id: ParameterId): ParameterId = moveById[id]?.value?.id ?: id

	/**
	 * A copy with everything in it keyed on the new parameters.
	 *
	 * @param PuppetModel model The copied objects' model.
	 * @return PuppetModel The rekeyed model.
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
	 * Nodes of the Parameters panel over the new parameters.
	 *
	 * @param List<ParameterNode> nodes The copied nodes.
	 * @return List<ParameterNode> The new nodes.
	 */
	private fun nodesFor(nodes: List<ParameterNode>): List<ParameterNode> =
		nodes.map { node ->
			when (node) {
				is ParameterNode.Param -> ParameterNode.Param(idFor(node.id))
				is ParameterNode.Group -> node.copy(children = nodesFor(node.children))
			}
		}

	/**
	 * A deformer keyed on the new parameters.
	 *
	 * @param Deformer deformer The copied deformer.
	 * @return Deformer The rekeyed one.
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
	 * A drawable keyed on the new parameters, the offsets of its weights included.
	 *
	 * @param Drawable drawable The copied drawable.
	 * @return Drawable The rekeyed one.
	 */
	private fun drawableFor(drawable: Drawable): Drawable =
		drawable.copy(
			geometryGrid = drawable.geometryGrid?.let { grid -> gridFor(grid, MeshDeltaInterpolator) },
			channelGrids = tracksFor(drawable.channelGrids),
			blendShapes = blendShapesFor(drawable.blendShapes),
			skin = drawable.skin?.let { skin -> SkinBinding(skin.influences.map { influence -> influence.copy(offsetGrid = influence.offsetGrid?.let { grid -> gridFor(grid, MeshDeltaInterpolator) }) }) },
		)

	/**
	 * Channel tracks keyed on the new parameters.
	 *
	 * @param ChannelGrids tracks The copied tracks.
	 * @return ChannelGrids The rekeyed ones.
	 */
	private fun tracksFor(tracks: ChannelGrids): ChannelGrids = ChannelGrids(tracks.gridsByChannel.mapValues { (_, grid) -> gridFor(grid, ChannelValueInterpolator) })

	/**
	 * Blend shapes on the new parameters.  They get no end keys: past its last key a blend shape holds that key's form.
	 *
	 * @param List<BlendShapeBinding<TForm>> blendShapes The copied blend shapes.
	 * @return List<BlendShapeBinding<TForm>> The same ones, driven and limited by the new parameters.
	 */
	private fun <TForm : Any> blendShapesFor(blendShapes: List<BlendShapeBinding<TForm>>): List<BlendShapeBinding<TForm>> =
		blendShapes.map { binding -> binding.copy(parameterId = idFor(binding.parameterId), limits = binding.limits.map { limit -> limit.copy(parameterId = idFor(limit.parameterId)) }) }

	/**
	 * A keyform grid on the new parameters, with the end keys their ranges need.
	 *
	 * @param KeyformGrid<TForm>      grid         The copied grid.
	 * @param FormInterpolator<TForm> interpolator The grid's kind of form.
	 * @return KeyformGrid<TForm> The rekeyed grid.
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
	 * The ends of a parameter's range that keys copied from another one need a key at: each that is past them, where they
	 * reached that end of the copied range.
	 *
	 * @param FloatArray keys   The keys on the copied parameter, ascending.
	 * @param Parameter  copied The copied parameter.
	 * @param Parameter  used   The parameter they go on.
	 * @return List<Float> The minimum, the maximum, both, or neither.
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
 * Every parameter with the name of the panel group it is right inside, in the order the panel lists them.
 *
 * @return List<Pair<ParameterId, String?>> The parameters, null for the name of one in no group.
 */
internal fun PuppetModel.parametersWithGroupNames(): List<Pair<ParameterId, String?>> {
	val listed = LinkedHashMap<ParameterId, String?>()

	/**
	 * Lists the parameters among some nodes, those in the groups under them included.
	 *
	 * @param List<ParameterNode> nodes     The nodes.
	 * @param String?             groupName The name of the group they are in, or null for none.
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
 * This model with parameters it has, and its panel does not list yet, listed: at the end of the first group by the name
 * each is to be in, of a new group at the end where there is none, or of the panel for one that is to be in no group.  A
 * panel with no groups goes without the list it does not need, unless one of these brings a group.
 *
 * @param List<Pair<ParameterId, String?>> added Each parameter with its group's name, or null for none.
 * @return PuppetModel The model with the parameters listed.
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
 * Finds a parameter group by its name, nested ones included.
 *
 * @param List<ParameterNode> nodes The nodes to search.
 * @param String              name  The name.
 * @return ParameterNode.Group? The first one in panel order, or null when none has it.
 */
private fun firstGroupNamed(nodes: List<ParameterNode>, name: String): ParameterNode.Group? =
	nodes.filterIsInstance<ParameterNode.Group>().firstNotNullOfOrNull { group -> group.takeIf { group.name == name } ?: firstGroupNamed(group.children, name) }

/**
 * These nodes with more at the end of one group, wherever it is among them.
 *
 * @param ParameterGroupId    groupId The group.
 * @param List<ParameterNode> added   The nodes to add.
 * @return List<ParameterNode> The nodes with them.
 */
private fun List<ParameterNode>.withAddedToGroup(groupId: ParameterGroupId, added: List<ParameterNode>): List<ParameterNode> =
	map { node ->
		when (node) {
			is ParameterNode.Param -> node
			is ParameterNode.Group -> node.copy(children = if (node.id == groupId) node.children + added else node.children.withAddedToGroup(groupId, added))
		}
	}