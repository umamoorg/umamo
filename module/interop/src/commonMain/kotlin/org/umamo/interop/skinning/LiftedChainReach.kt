package org.umamo.interop.skinning

import org.umamo.interop.AtlasTileField
import org.umamo.interop.DeformerField
import org.umamo.interop.DocumentField
import org.umamo.interop.DrawableField
import org.umamo.interop.EntityDiff
import org.umamo.interop.PartField
import org.umamo.interop.PuppetDiff
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.drawablesByPartSubtree
import org.umamo.runtime.model.flattenedMasks

/**
 * What a diff has a CMO3 export write, as the ids a lifted chain is judged against.
 *
 * @property Set<DrawableId> changedDrawables The drawables changed or deleted.
 * @property Set<DrawableId> createdDrawables The drawables created.
 * @property Set<PartId> createdParts The parts created.
 * @property Set<PartId?> rebuiltChildLists The parts whose child lists are rebuilt or removed; null is the root's.
 * @property Set<DrawableId> namedDrawables The drawables named by a glue or a mask list the export writes.
 * @property Set<AtlasTileId> movedTiles The art tiles placed elsewhere on their pages, or repainted.
 * @property Set<DeformerId> refiledDeformers The deformers filed under another part.
 */
private class DiffWrites(
	val changedDrawables: Set<DrawableId>,
	val createdDrawables: Set<DrawableId>,
	val createdParts: Set<PartId>,
	val rebuiltChildLists: Set<PartId?>,
	val namedDrawables: Set<DrawableId>,
	val movedTiles: Set<AtlasTileId>,
	val refiledDeformers: Set<DeformerId>,
)

/**
 * The lifted chains a CMO3 export of [diff] cannot write.
 *
 * The file keeps each chain as its segments, their glue, and its hidden original, while the session holds one
 * drawable.  An export finds a file object by the id of the model item it writes, so a write that names a lifted
 * drawable lands on the hidden original or on the root segment alone, and a write made once per drawable of the
 * model passes the other segments over.  A diff that asks for either reaches the chain, and so does one that moves
 * a deformer the lift put under another part than the file keeps it in.
 *
 * @param PuppetDiff diff What the session changed since the file was imported.
 * @param PuppetModel baseline The file imported with its chains lifted, the model [diff] was taken against.
 * @param PuppetModel edited The session's model.
 * @param List<LiftedChain> chains The chains that import lifted.
 * @return List<LiftedChain> The chains the diff reaches, in the order given.
 */
internal fun liftedChainsReachedBy(diff: PuppetDiff, baseline: PuppetModel, edited: PuppetModel, chains: List<LiftedChain>): List<LiftedChain> {
	if (chains.isEmpty() || diff.isEmpty) {
		return emptyList()
	}

	// Which of its texture inputs a drawable shows is written once per drawable of the model, so every segment
	// would go on showing the other one.
	if (DocumentField.SOURCE_LAYER_DISPLAY in diff.document) {
		return chains
	}

	val writes = writesOf(diff, edited)
	val baselineTileByDrawable = baseline.drawables.associate { drawable -> drawable.id to drawable.atlasTileId }

	return chains.filter { chain ->
		val removedPartId = chain.removedPartId

		// The drawable itself, or a glue or a mask list naming it: the write lands on one file object of several.
		chain.drawableId in writes.changedDrawables ||
			chain.drawableId in writes.namedDrawables ||
			// A rebuilt child list keeps only the entries the model lists, which the segments and a removed part
			// are not.
			chain.childLists.any { childList -> childList in writes.rebuiltChildLists } ||
			// An id the model has free and the file has taken.
			chain.segmentIds.any { segmentId -> segmentId in writes.createdDrawables } ||
			(removedPartId != null && removedPartId in writes.createdParts) ||
			// The segments sample the art where it sat on its page, and only the model's drawables are sent after it.
			baselineTileByDrawable[chain.drawableId]?.let { tileId -> tileId in writes.movedTiles } == true ||
			// A deformer is moved out of the part the model has it under, and the file keeps these under the part
			// the lift took out.
			chain.refiledDeformerIds.any { deformerId -> deformerId in writes.refiledDeformers }
	}
}

/**
 * Gathers what [diff] has an export write.
 *
 * @param PuppetDiff diff The session's changes.
 * @param PuppetModel edited The session's model, for the mask lists a changed or created item is written with.
 * @return DiffWrites The ids written.
 */
private fun writesOf(diff: PuppetDiff, edited: PuppetModel): DiffWrites {
	val changedDrawables = HashSet<DrawableId>()
	val createdDrawables = HashSet<DrawableId>()
	val createdParts = HashSet<PartId>()
	val rebuiltChildLists = HashSet<PartId?>()
	val namedDrawables = HashSet<DrawableId>()
	val editedDrawableById = edited.drawables.associateBy { drawable -> drawable.id }

	for (entry in diff.drawables) {
		when (entry) {
			is EntityDiff.Created -> {
				createdDrawables.add(entry.id)
				editedDrawableById[entry.id]?.let { drawable -> namedDrawables.addAll(drawable.maskedBy) }
			}

			is EntityDiff.Deleted -> {
				changedDrawables.add(entry.id)
			}

			is EntityDiff.Changed -> {
				changedDrawables.add(entry.id)

				if (DrawableField.MASKED_BY in entry.fields) {
					editedDrawableById[entry.id]?.let { drawable -> namedDrawables.addAll(drawable.maskedBy) }
				}
			}
		}
	}

	// A part's masks are written flattened to drawables, so a part mask names every drawable under that part.
	val drawablesByPart by lazy { edited.drawablesByPartSubtree() }

	for (entry in diff.parts) {
		val isMaskListWritten =
			when (entry) {
				is EntityDiff.Created -> {
					createdParts.add(entry.id)
					true
				}

				is EntityDiff.Deleted -> {
					rebuiltChildLists.add(entry.id)
					false
				}

				is EntityDiff.Changed -> {
					if (PartField.CHILDREN in entry.fields) {
						rebuiltChildLists.add(entry.id)
					}

					PartField.COMPOSITE in entry.fields
				}
			}

		if (isMaskListWritten) {
			edited.partById[entry.id]?.let { part -> namedDrawables.addAll(flattenedMasks(part.composite, drawablesByPart)) }
		}
	}

	if (DocumentField.ROOT_CHILDREN in diff.document) {
		rebuiltChildLists.add(null)
	}

	for (glue in diff.glues) {
		namedDrawables.add(glue.meshA)
		namedDrawables.add(glue.meshB)
	}

	val movedTiles =
		diff.atlasTiles.mapNotNullTo(HashSet()) { entry ->
			val isMoved = entry is EntityDiff.Changed && (AtlasTileField.PLACEMENT in entry.fields || AtlasTileField.PIXELS in entry.fields)

			if (isMoved) entry.id else null
		}

	val refiledDeformers =
		diff.deformers.mapNotNullTo(HashSet()) { entry ->
			val isRefiled = entry is EntityDiff.Changed && DeformerField.PART in entry.fields

			if (isRefiled) entry.id else null
		}

	return DiffWrites(changedDrawables, createdDrawables, createdParts, rebuiltChildLists, namedDrawables, movedTiles, refiledDeformers)
}