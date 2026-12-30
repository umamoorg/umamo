package org.umamo.interop.moc3.import

import org.umamo.format.moc3.moc.ParameterType
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.ParameterLink
import org.umamo.runtime.model.ParameterNode

/**
 * Imports parameter axes in file order.
 *
 * File order is preserved because keyform axes and blend records address parameters by index.
 *
 * @param Moc3ImportContext context The import's derived state.
 * @return List<Parameter> The runtime parameters in file order.
 */
internal fun importParameters(context: Moc3ImportContext): List<Parameter> =
	context.mocDocument.parameters.mapIndexed { parameterIndex, source ->
		Parameter(
			// Use the deduplicated id table so duplicate file ids remain distinct.
			id = context.parameterIds[parameterIndex],
			// cdi3: DisplayParameter.name is the display label; fall back to the id (ParamAngleX).
			name = context.parameterNameById[source.id] ?: source.id,
			min = source.minimumValue,
			max = source.maximumValue,
			default = source.defaultValue,
			// MOC3 v4+ section 114 Parameter types (null on moc < 4 = all normal).
			kind = if (source.type == ParameterType.BLEND_SHAPE) ParameterKind.BLEND_SHAPE else ParameterKind.NORMAL,
			// MOC3 §5.5 s54: wrap rather than clamp at the limits.
			repeat = source.repeats,
		)
	}

/**
 * Imports linked (combined) parameter pairs from cdi3.
 *
 * @param Moc3ImportContext context The import's derived state.
 * @return List<ParameterLink> The pairs, empty without cdi3.
 */
internal fun importParameterLinks(context: Moc3ImportContext): List<ParameterLink> {
	val knownParameterIds = context.parameterIds.toSet()

	// cdi3: CombinedParameters is an array of [horizontal, vertical] id pairs.
	// Skip malformed entries or unknown parameter ids.
	return context.displayInfo?.combinedParameters.orEmpty().mapNotNull { pair ->
		val horizontalId = pair.getOrNull(0)?.let(::ParameterId) ?: return@mapNotNull null
		val verticalId = pair.getOrNull(1)?.let(::ParameterId) ?: return@mapNotNull null

		if (pair.size == 2 && horizontalId in knownParameterIds && verticalId in knownParameterIds) {
			ParameterLink(horizontalId, verticalId)
		} else {
			null
		}
	}
}

/**
 * Builds the parameter-panel group tree from cdi3 display info.
 *
 * cdi3 stores flat parameter and group lists referencing parent `groupId`, so each group places
 * its parameters before its sub-groups in cdi3 order.
 *
 * @param Moc3ImportContext context The import's derived state.
 * @return List<ParameterNode> The root children (empty when cdi3 is absent).
 */
internal fun importParameterTree(context: Moc3ImportContext): List<ParameterNode> {
	val displayInfo = context.displayInfo ?: return emptyList()
	val parameterIds = context.parameterIds
	val knownParameterIds = parameterIds.toSet()
	val groupsByParent = displayInfo.parameterGroups.groupBy { group -> group.groupId }
	val groupIds = displayInfo.parameterGroups.mapTo(HashSet()) { group -> group.id }
	val parametersByGroup =
		displayInfo.parameters
			.filter { parameter -> ParameterId(parameter.id) in knownParameterIds }
			.groupBy { parameter -> if (parameter.groupId in groupIds) parameter.groupId else "" }
	val visited = HashSet<String>()

	/**
	 * Builds a group's children: its parameters, then its sub-groups, each group once.
	 *
	 * @param String ownerGroupId The owning group's id, empty for the root.
	 * @return List<ParameterNode> The child nodes.
	 */
	fun childrenOf(ownerGroupId: String): List<ParameterNode> =
		buildList {
			for (parameter in parametersByGroup[ownerGroupId].orEmpty()) {
				add(ParameterNode.Param(ParameterId(parameter.id)))
			}

			for (group in groupsByParent[ownerGroupId].orEmpty()) {
				if (!visited.add(group.id)) {
					continue
				}

				add(
					ParameterNode.Group(
						id = ParameterGroupId(group.id),
						name = group.name,
						// cdi3 records no fold state; open reads better than a wall of collapsed rows.
						initiallyOpen = true,
						children = childrenOf(group.id),
					),
				)
			}
		}

	val tree = childrenOf("")

	// Append any moc parameter absent from cdi3 so the tree covers every axis.
	val placedParameterIds =
		buildSet {
			/**
			 * Adds the id of every parameter leaf in a node list, nested ones included.
			 *
			 * @param List<ParameterNode> nodes The node list to walk.
			 */
			fun walk(nodes: List<ParameterNode>) {
				for (node in nodes) {
					when (node) {
						is ParameterNode.Param -> add(node.id)
						is ParameterNode.Group -> walk(node.children)
					}
				}
			}
			walk(tree)
		}
	val unplaced = parameterIds.filter { parameterId -> parameterId !in placedParameterIds }

	return tree + unplaced.map { parameterId -> ParameterNode.Param(parameterId) }
}