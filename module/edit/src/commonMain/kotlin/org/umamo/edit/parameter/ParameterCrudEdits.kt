package org.umamo.edit.parameter

import org.umamo.edit.EditorSession
import org.umamo.edit.change.ParameterChange
import org.umamo.runtime.eval.defaultValueLookup
import org.umamo.runtime.keyform.CollapsedChannels
import org.umamo.runtime.keyform.colorOr
import org.umamo.runtime.keyform.flagOr
import org.umamo.runtime.keyform.hasFractionalDrawOrder
import org.umamo.runtime.keyform.integralDrawOrderOrNull
import org.umamo.runtime.keyform.scalarOr
import org.umamo.runtime.keyform.withAxisCollapsedKeepingCell
import org.umamo.runtime.keyform.withAxisCollapsedLifting
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.materializedParameterTree
import org.umamo.runtime.model.withDerivedRenderRoot

/*
 * Parameter CRUD edits: create, rename, and delete.  Delete also scrubs the parameter out of the
 * panel tree, links, blend shapes, and every keyform grid (collapsing each axis to the parameter's
 * default slice).
 */

/**
 * Returns a deterministic sequential parameter id ([base], [base]2, [base]3, ...) unused in this model
 * and not in [claimed].
 *
 * // CMO3: CParameterSource id idstr - editor-minted sequential parameter identifiers.
 *
 * @param Set<ParameterId> claimed Additional ids treated as already taken.
 * @param String           base    The prefix for the minted id.
 * @return ParameterId A parameter id present neither in this model nor in [claimed].
 */
fun PuppetModel.freshParameterId(claimed: Set<ParameterId> = emptySet(), base: String = "Param"): ParameterId {
	val taken = parameters.mapTo(HashSet(claimed)) { parameter -> parameter.id }

	if (ParameterId(base) !in taken) {
		return ParameterId(base)
	}

	var suffix = 2

	while (ParameterId("$base$suffix") in taken) {
		suffix++
	}

	return ParameterId("$base$suffix")
}

/**
 * Returns a copy of this model with parameter [newId] added over `-[reach]..[reach]` (default 0), or
 * this instance if [newId] already exists.
 *
 * @param ParameterId   newId The minted id of the new parameter.
 * @param String        name  The initial display name.
 * @param ParameterKind kind  The parameter kind (NORMAL key-form or BLEND_SHAPE); defaults to NORMAL.
 * @param Float         reach How far the range runs to either side of 0.
 * @param Boolean       atEnd Whether the leaf goes to the end of the root list rather than its top.
 * @return PuppetModel The model with the parameter added, or this if the id already exists.
 */
fun PuppetModel.withParameterCreated(
	newId: ParameterId,
	name: String,
	kind: ParameterKind = ParameterKind.NORMAL,
	reach: Float = 1f,
	atEnd: Boolean = false,
): PuppetModel {
	if (parameters.any { parameter -> parameter.id == newId }) {
		return this
	}

	val newParameter = Parameter(newId, name, min = -reach, max = reach, default = 0f, kind = kind)
	val newLeaf = ParameterNode.Param(newId)

	return copy(
		parameters = parameters + newParameter,
		parameterTree = if (atEnd) materializedParameterTree() + newLeaf else listOf(newLeaf) + materializedParameterTree(),
	)
}

/**
 * A copy of this model with parameter [id] renamed to [newName] (trimmed).  The id is format-level and
 * never changes - only the display name.  A blank name is a no-op (returns this same instance), so an empty
 * commit keeps the old label; an unchanged name likewise returns this.
 *
 * @param ParameterId id      The parameter to rename.
 * @param String      newName The new display name (trimmed; blank is ignored).
 * @return PuppetModel The model with the parameter renamed, or this if unchanged or blank.
 */
fun PuppetModel.withParameterRenamed(id: ParameterId, newName: String): PuppetModel {
	val trimmed = newName.trim()

	if (trimmed.isEmpty()) {
		return this
	}

	var changed = false
	val newParameters =
		parameters.map { parameter ->
			if (parameter.id == id && parameter.name != trimmed) {
				changed = true
				parameter.copy(name = trimmed)
			} else {
				parameter
			}
		}

	return if (changed) {
		copy(parameters = newParameters)
	} else {
		this
	}
}

/**
 * A copy of this model with parameter [id] removed everywhere it is referenced, each keyform grid collapsing
 * to its slice at the parameter's default value so the rig keeps its neutral look and loses only that axis's
 * motion.
 *
 * @param ParameterId id The parameter to delete.
 * @return PuppetModel The model with the parameter removed, or this if it was absent.
 */
fun PuppetModel.withParameterDeleted(id: ParameterId): PuppetModel = parameterDeletionOf(id)?.model ?: this

/**
 * This skin with a parameter's axis collapsed out of every influence's offset grid, each grid keeping its slice
 * at [keepValue], as a drawable's geometry grid does.
 *
 * @param ParameterId id        The parameter whose axis goes.
 * @param Float       keepValue The key value whose slice is kept.
 * @return SkinBinding The collapsed skin, or this instance when no influence keys on the parameter.
 */
private fun SkinBinding.withOffsetAxisCollapsed(id: ParameterId, keepValue: Float): SkinBinding {
	var changed = false
	val collapsed =
		influences.map { influence ->
			val grid = influence.offsetGrid?.withAxisCollapsedKeepingCell(id, keepValue)

			if (grid === influence.offsetGrid) {
				influence
			} else {
				changed = true
				SkinInfluence(influence.deformerId, influence.vertices, influence.weights, influence.restPositions, grid)
			}
		}

	return if (changed) SkinBinding(collapsed) else this
}

/**
 * Returns the result of deleting parameter [id] along with the owners whose default-pose look changes.
 *
 * @property PuppetModel model             The model with the parameter removed.
 * @property List        restChangedOwners The owners whose rest pose changes, in model order: drawables,
 *                                         deformers, parts, then glues.
 */
class ParameterDeletion(val model: PuppetModel, val restChangedOwners: List<KeyformOwner>)

/**
 * Deletes parameter [id] and reports every owner whose rest pose changed in a single model walk.
 *
 * @param ParameterId id The parameter to delete.
 * @return ParameterDeletion? The deletion, or null when the model has no such parameter.
 */
fun PuppetModel.parameterDeletionOf(id: ParameterId): ParameterDeletion? {
	val deleted = parameters.firstOrNull { parameter -> parameter.id == id } ?: return null
	val keepValue = deleted.default
	val defaultOf = defaultValueLookup()
	val drawableMoves = BooleanArray(drawables.size)
	val deformerMoves = BooleanArray(deformers.size)
	val partMoves = BooleanArray(parts.size)
	val glueMoves = BooleanArray(glues.size)
	// A missing kept cell in a sparse geometry or offset grid moves nothing because both empty and zero-delta draw at rest.
	val newDrawables =
		drawables.mapIndexed { drawableIndex, drawable ->
			val skin = drawable.skin
			drawableMoves[drawableIndex] =
				collapseMovesRest(drawable.geometryGrid, id, keepValue, missingKeptCellMoves = false) ||
				collapseMovesRest(drawable.channelGrids, id, keepValue) ||
				skin?.influences?.any { influence -> collapseMovesRest(influence.offsetGrid, id, keepValue, missingKeptCellMoves = false) } == true
			val collapsed = drawable.geometryGrid?.withAxisCollapsedKeepingCell(id, keepValue)
			val scrubbed = drawable.channelGrids.withAxisCollapsedLifting(id, keepValue)
			val collapsedSkin = skin?.withOffsetAxisCollapsed(id, keepValue)

			if (collapsed === drawable.geometryGrid && scrubbed.channelGrids === drawable.channelGrids && collapsedSkin === skin) {
				drawable
			} else {
				drawable.copy(
					geometryGrid = collapsed,
					channelGrids = scrubbed.channelGrids,
					skin = collapsedSkin,
					drawOrder = scrubbed.lifted.scalarOr(FormChannel.DRAW_ORDER, drawable.drawOrder),
					opacity = scrubbed.lifted.scalarOr(FormChannel.OPACITY, drawable.opacity),
					multiplyColor = scrubbed.lifted.colorOr(FormChannel.MULTIPLY_COLOR, drawable.multiplyColor),
					screenColor = scrubbed.lifted.colorOr(FormChannel.SCREEN_COLOR, drawable.screenColor),
				)
			}
		}
	// A deformer's shape lives only in its cells, so dropping a sole-axis grid with no kept cell changes rest.
	val newDeformers =
		deformers.mapIndexed { deformerIndex, deformer ->
			val scrubbed = deformer.channelGrids.withAxisCollapsedLifting(id, keepValue)
			deformerMoves[deformerIndex] = collapseMovesRest(deformer.channelGrids, id, keepValue)

			when (deformer) {
				is Deformer.Warp -> {
					deformerMoves[deformerIndex] = deformerMoves[deformerIndex] || collapseMovesRest(deformer.geometryGrid, id, keepValue)
					val collapsed = deformer.geometryGrid?.withAxisCollapsedKeepingCell(id, keepValue)

					if (collapsed === deformer.geometryGrid && scrubbed.channelGrids === deformer.channelGrids) {
						deformer
					} else {
						deformer.copy(
							geometryGrid = collapsed,
							channelGrids = scrubbed.channelGrids,
							opacity = scrubbed.lifted.scalarOr(FormChannel.OPACITY, deformer.opacity),
							multiplyColor = scrubbed.lifted.colorOr(FormChannel.MULTIPLY_COLOR, deformer.multiplyColor),
							screenColor = scrubbed.lifted.colorOr(FormChannel.SCREEN_COLOR, deformer.screenColor),
						)
					}
				}

				is Deformer.Rotation -> {
					deformerMoves[deformerIndex] = deformerMoves[deformerIndex] || collapseMovesRest(deformer.geometryGrid, id, keepValue)
					val collapsed = deformer.geometryGrid?.withAxisCollapsedKeepingCell(id, keepValue)

					if (collapsed === deformer.geometryGrid && scrubbed.channelGrids === deformer.channelGrids) {
						deformer
					} else {
						deformer.copy(
							geometryGrid = collapsed,
							channelGrids = scrubbed.channelGrids,
							opacity = scrubbed.lifted.scalarOr(FormChannel.OPACITY, deformer.opacity),
							multiplyColor = scrubbed.lifted.colorOr(FormChannel.MULTIPLY_COLOR, deformer.multiplyColor),
							screenColor = scrubbed.lifted.colorOr(FormChannel.SCREEN_COLOR, deformer.screenColor),
							flipX = scrubbed.lifted.flagOr(FormChannel.FLIP_X, deformer.flipX),
							flipY = scrubbed.lifted.flagOr(FormChannel.FLIP_Y, deformer.flipY),
						)
					}
				}
			}
		}
	val newParts =
		parts.mapIndexed { partIndex, part ->
			partMoves[partIndex] = collapseMovesRest(part.channelGrids, id, keepValue)
			val scrubbed = part.channelGrids.withAxisCollapsedLifting(id, keepValue)

			if (scrubbed.channelGrids === part.channelGrids) {
				part
			} else {
				part.copy(
					channelGrids = scrubbed.withFractionalDrawOrderKept().channelGrids,
					drawOrder = scrubbed.lifted.integralDrawOrderOrNull() ?: part.drawOrder,
					composite =
						part.composite.copy(
							opacity = scrubbed.lifted.scalarOr(FormChannel.OPACITY, part.composite.opacity),
							multiplyColor = scrubbed.lifted.colorOr(FormChannel.MULTIPLY_COLOR, part.composite.multiplyColor),
							screenColor = scrubbed.lifted.colorOr(FormChannel.SCREEN_COLOR, part.composite.screenColor),
						),
				)
			}
		}
	// Glue tracks key on parameters exactly like the rest, so they need the same scrub - without it a
	// deleted parameter survives as a dangling KeyformAxis.parameterId that nothing can ever resolve.
	val newGlues =
		glues.mapIndexed { glueIndex, glue ->
			glueMoves[glueIndex] = collapseMovesRest(glue.channelGrids, id, keepValue)
			val scrubbed = glue.channelGrids.withAxisCollapsedLifting(id, keepValue)

			if (scrubbed.channelGrids === glue.channelGrids) {
				glue
			} else {
				glue.copy(
					channelGrids = scrubbed.channelGrids,
					intensity = scrubbed.lifted.scalarOr(FormChannel.GLUE_INTENSITY, glue.intensity),
				)
			}
		}
	// The blend shapes last, over each owner as collapsed: a form a limit's cap is baked into moves around the
	// owner's look at the default pose, which is the collapsed grid's.
	val scrubbedDrawables =
		newDrawables.mapIndexed { drawableIndex, drawable ->
			val scrub = drawable.blendShapes.scrubbedOf(deleted, defaultOf) { drawable.meshFormScaler(defaultOf) }

			if (scrub.movesRest) {
				drawableMoves[drawableIndex] = true
			}

			if (scrub.bindings === drawable.blendShapes) drawable else drawable.copy(blendShapes = scrub.bindings)
		}
	val scrubbedDeformers =
		newDeformers.mapIndexed { deformerIndex, deformer ->
			when (deformer) {
				is Deformer.Warp -> {
					val scrub = deformer.blendShapes.scrubbedOf(deleted, defaultOf) { deformer.warpFormScaler(defaultOf) }

					if (scrub.movesRest) {
						deformerMoves[deformerIndex] = true
					}

					if (scrub.bindings === deformer.blendShapes) deformer else deformer.copy(blendShapes = scrub.bindings)
				}

				is Deformer.Rotation -> {
					val scrub = deformer.blendShapes.scrubbedOf(deleted, defaultOf) { deformer.rotationFormScaler(defaultOf) }

					if (scrub.movesRest) {
						deformerMoves[deformerIndex] = true
					}

					if (scrub.bindings === deformer.blendShapes) deformer else deformer.copy(blendShapes = scrub.bindings)
				}
			}
		}
	val scrubbedParts =
		newParts.mapIndexed { partIndex, part ->
			val scrub = part.blendShapes.scrubbedOf(deleted, defaultOf) { part.partFormScaler(defaultOf) }

			if (scrub.movesRest) {
				partMoves[partIndex] = true
			}

			if (scrub.bindings === part.blendShapes) part else part.copy(blendShapes = scrub.bindings)
		}
	val restChangedOwners = ArrayList<KeyformOwner>()

	for ((drawableIndex, drawable) in drawables.withIndex()) {
		if (drawableMoves[drawableIndex]) {
			restChangedOwners.add(KeyformOwner.Drawable(drawable.id))
		}
	}

	for ((deformerIndex, deformer) in deformers.withIndex()) {
		if (deformerMoves[deformerIndex]) {
			restChangedOwners.add(KeyformOwner.Deformer(deformer.id))
		}
	}

	for ((partIndex, part) in parts.withIndex()) {
		if (partMoves[partIndex]) {
			restChangedOwners.add(KeyformOwner.Part(part.id))
		}
	}

	for ((glueIndex, glue) in glues.withIndex()) {
		if (glueMoves[glueIndex]) {
			restChangedOwners.add(KeyformOwner.Glue(glue.meshA, glue.meshB))
		}
	}

	// The render root is re-derived so its per-group copies of the part tracks lose the deleted axis too.
	val model =
		copy(
			parameters = parameters.filterNot { parameter -> parameter.id == id },
			parameterLinks = parameterLinks.filterNot { link -> link.horizontal == id || link.vertical == id },
			parameterTree = removeParameterLeaf(parameterTree, id),
			drawables = scrubbedDrawables,
			deformers = scrubbedDeformers,
			parts = scrubbedParts,
			glues = newGlues,
		).withDerivedRenderRoot()

	return ParameterDeletion(model, restChangedOwners)
}

/**
 * These collapsed channels with a fractional lifted DRAW_ORDER kept as a zero-axis constant track.
 *
 * A part's static draw-order slot is an Int, so a fractional slice value cannot lift without rounding,
 * and rounding could reorder two parts the track kept distinct.  The deleted axis cannot stay either, so
 * the value is kept as a single-cell track with no axes - the same degenerate shape MOC3 import already
 * produces - which the evaluator reads as a constant.
 *
 * @return CollapsedChannels The channels with the fractional draw order retained as a constant track.
 */
private fun CollapsedChannels.withFractionalDrawOrderKept(): CollapsedChannels {
	if (!lifted.hasFractionalDrawOrder()) {
		return this
	}

	val constantTrack = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), lifted[FormChannel.DRAW_ORDER]!!)))

	return CollapsedChannels(
		ChannelGrids(channelGrids.gridsByChannel + (FormChannel.DRAW_ORDER to constantTrack)),
		lifted,
	)
}

/**
 * This node list with every [ParameterNode.Param] leaf for [id] spliced out, recursing into groups.
 *
 * @param List<ParameterNode> nodes The node list to filter.
 * @param ParameterId         id    The parameter whose leaves to remove.
 * @return List<ParameterNode> The list without those leaves.
 */
private fun removeParameterLeaf(nodes: List<ParameterNode>, id: ParameterId): List<ParameterNode> =
	nodes.mapNotNull { node ->
		when (node) {
			is ParameterNode.Param -> if (node.id == id) null else node
			is ParameterNode.Group -> node.copy(children = removeParameterLeaf(node.children, id))
		}
	}

/**
 * Creates a new animatable parameter (a freshly minted id, default -1..1 range) named [name] of [kind]
 * and returns its id, so the caller can immediately open inline rename on it.  One undo step.
 *
 * @param String        name The initial display name.
 * @param ParameterKind kind The parameter kind (NORMAL key-form or BLEND_SHAPE); defaults to NORMAL.
 * @return ParameterId The id of the created parameter.
 */
fun EditorSession.createParameter(name: String, kind: ParameterKind = ParameterKind.NORMAL): ParameterId {
	// An id that holds a control pick or a controller slot is spoken for (claimedParameterIds says why).
	val id = model.value.freshParameterId(claimed = claimedParameterIds)
	mutate(ParameterChange.Create(id)) { model -> model.withParameterCreated(id, name, kind) }

	return id
}

/**
 * Renames parameter [id]'s display name to [newName] (trimmed) as one undo step.  A blank or unchanged
 * name records nothing.
 *
 * @param ParameterId id      The parameter to rename.
 * @param String      newName The new display name.
 */
fun EditorSession.renameParameter(id: ParameterId, newName: String) {
	mutate(ParameterChange.Rename(id, newName.trim())) { model -> model.withParameterRenamed(id, newName) }
}

/**
 * Deletes parameter [id] everywhere ([parameterDeletionOf]) and from the live pose as one undo step; when the
 * delete moves any object's rest pose ([ParameterDeletion.restChangedOwners]), a notice says how many.
 *
 * Goes through [EditorSession.commitStep] rather than [EditorSession.mutate] because the new model, the new
 * pose, and the pruned target land together, so undo restores all three.
 *
 * @param ParameterId id The parameter to delete.
 */
fun EditorSession.deleteParameter(id: ParameterId) {
	val before = model.value
	// One walk produces both the updated model and the owners whose rest pose changed.
	val deletion = before.parameterDeletionOf(id) ?: return
	val newModel = deletion.model
	val restChanged = deletion.restChangedOwners
	// Prune parameterSelection in the same snapshot so redo cannot restore a dangling id.
	val prunedTarget = parameterSelection.value.prunedTo(newModel.parameters.mapTo(HashSet()) { parameter -> parameter.id })
	commitStep(ParameterChange.Delete(id), model = newModel, pose = pose.value - id, parameterSelection = prunedTarget)

	if (restChanged.isNotEmpty()) {
		emitNotice("notice.parameter.deleteChangedRest", arguments = listOf(restChanged.size.toString()))
	}
}