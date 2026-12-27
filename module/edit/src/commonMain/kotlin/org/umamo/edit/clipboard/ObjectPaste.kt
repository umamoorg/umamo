package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.AtlasTileRemap
import org.umamo.edit.atlas.TileRemapOutcome
import org.umamo.edit.atlas.remappedOver
import org.umamo.edit.atlas.tileRemap
import org.umamo.edit.structure.firstFreeSuffixed
import org.umamo.edit.structure.firstFreeSuffixedId
import org.umamo.edit.structure.withDeformerDeleted
import org.umamo.edit.structure.withInsertions
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.OrgInsertion
import org.umamo.runtime.model.OrgSlot
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.unsuffixed
import org.umamo.runtime.model.unsuffixedId
import org.umamo.runtime.model.withDerivedRenderRoot

/**
 * A link a copy had and its pasted object does not, because what it named was neither copied nor in the model.
 */
sealed interface DroppedReference {
	/**
	 * A clipping mask.
	 *
	 * @property SelectionTarget pasted The pasted drawable or part it clipped.
	 * @property SelectionTarget mask   The drawable or part that clipped it.
	 */
	data class Mask(val pasted: SelectionTarget, val mask: SelectionTarget) : DroppedReference

	/**
	 * The weights to one deformer.  What they took goes back to the drawable's parent.
	 *
	 * @property DrawableId pasted   The pasted drawable.
	 * @property DeformerId deformer The deformer it was weighted to.
	 */
	data class Weights(val pasted: DrawableId, val deformer: DeformerId) : DroppedReference
}

/**
 * A model with copied objects pasted into it, and what the paste did.
 *
 * @property PuppetModel                 model             The model with the pasted objects.
 * @property Map<DrawableId, DrawableId> drawableCopies    Each copied drawable's pasted one, in the order copied.
 * @property Map<DeformerId, DeformerId> deformerCopies    Each copied deformer's pasted one, in the order copied.
 * @property Map<PartId, PartId>         partCopies        Each copied part's pasted one, in the order copied.
 * @property List<ParameterId>           addedParameters   The parameters the model did not have.
 * @property List<AtlasTileId>           addedTiles        The art tiles the model did not have, which are on no page yet.
 * @property List<DroppedReference>      droppedReferences The links that could not be kept.
 */
class PastedObjects(
	val model: PuppetModel,
	val drawableCopies: Map<DrawableId, DrawableId>,
	val deformerCopies: Map<DeformerId, DeformerId>,
	val partCopies: Map<PartId, PartId>,
	val addedParameters: List<ParameterId>,
	val addedTiles: List<AtlasTileId>,
	val droppedReferences: List<DroppedReference>,
)

/**
 * Pastes [objects] into this model, each beside the object it was copied from, or at the end when that one is gone.
 *
 * An id or name nothing in the model has is kept, and any other takes the next free number.  A reference goes to the
 * copy of what it names when that was copied too, and otherwise to the object the model has by that id.  A parameter,
 * art tile, or artwork entry the model lacks is added back, and a mask or a weight with nothing left to name is
 * dropped.  An object whose parent is gone goes under the nearest ancestor that is left.
 *
 * The same id has to mean the same object, so this is for the document the copy was taken from.
 *
 * Keeping art in place under another parent needs the evaluator, which :edit cannot see, so the caller hands [rehome].
 * It is called once for each parent that is gone, the deepest first.
 *
 * @param ObjectCopy objects The copied objects.
 * @param Function   rehome  Given the model with the objects under the parent that is gone, the model with that parent
 *   taken out and its children's numbers untouched, and the parent's id: the second model with those children kept in
 *   place.
 * @return PastedObjects The model with the objects, and what the paste did.
 */
fun PuppetModel.withObjectsPasted(
	objects: ObjectCopy,
	rehome: (before: PuppetModel, unwrapped: PuppetModel, removedId: DeformerId) -> PuppetModel,
): PastedObjects {
	val copied = objects.model
	val copiedDeformers = objects.deformerIds.map { id -> copied.deformerById.getValue(id) }
	val missingParents = missingParentsOf(objects)
	val drawableCopies = idsOfCopies(copied.drawables.map { drawable -> drawable.id }, drawables.map { drawable -> drawable.id }, DrawableId::raw, ::DrawableId)
	val deformerCopies = idsOfCopies(objects.deformerIds, deformers.map { deformer -> deformer.id }, DeformerId::raw, ::DeformerId)
	val partCopies = idsOfCopies(copied.parts.map { part -> part.id }, parts.map { part -> part.id }, PartId::raw, ::PartId)
	// The parents that are gone stand in the model only until everything under them is placed, so they take their ids
	// last and never push a copy to another number.
	val standIns = idsOfCopies(missingParents.map { deformer -> deformer.id }, deformers.map { deformer -> deformer.id } + deformerCopies.values, DeformerId::raw, ::DeformerId)
	val links = PastedLinks(this, drawableCopies, deformerCopies, partCopies, standIns)

	val withArt = withArtOf(copied)
	val drawableNames = namesOfCopies(copied.drawables.map { drawable -> drawable.name }, drawables.map { drawable -> drawable.name })
	val pastedDrawables =
		copied.drawables
			.mapIndexed { index, drawable -> links.pastedDrawable(drawable, drawableNames[index], withArt.atlas) }
			.withCoordinatesOf(copied.atlas, withArt.atlas)
	val deformerNames = namesOfCopies(copiedDeformers.map { deformer -> deformer.name }, deformers.map { deformer -> deformer.name })
	val pastedDeformers = copiedDeformers.mapIndexed { index, deformer -> links.pastedDeformer(deformer, deformerCopies.getValue(deformer.id), deformerNames[index]) }
	val pastedStandIns = missingParents.map { deformer -> links.pastedDeformer(deformer, standIns.getValue(deformer.id), deformer.name) }
	val partNames = namesOfCopies(copied.parts.map { part -> part.name }, parts.map { part -> part.name })
	val pastedParts = copied.parts.mapIndexed { index, part -> links.pastedPart(part, partNames[index]) }
	val placed = withInsertions(insertionsBesideOriginals(copied.rootChildren, links))

	val listedParameterIds = parameters.mapTo(HashSet()) { parameter -> parameter.id }
	val missingParameters = copied.parameters.filter { parameter -> parameter.id !in listedParameterIds }
	val pasted =
		copy(
			parameters = parameters + missingParameters,
			parts = placed.parts + pastedParts,
			deformers = deformersBesideOriginals(objects.deformerIds.zip(pastedDeformers).toMap()) + pastedStandIns,
			drawables = drawables + pastedDrawables,
			rootChildren = placed.rootChildren,
			glues = glues + pastedGlues(copied.glues, drawableCopies),
			atlas = withArt.atlas,
			sources = withArt.sources,
		)
			.withStandInsRemoved(standIns.values, rehome)
			.withUnusedTakenOut(missingParameters.mapTo(HashSet()) { parameter -> parameter.id })
	val keptParameterIds = pasted.parameters.mapTo(HashSet()) { parameter -> parameter.id }

	return PastedObjects(
		// Deformers alone leave the parts tree and what is drawn as they were.
		model = if (pastedDrawables.isEmpty() && pastedParts.isEmpty()) pasted else pasted.withDerivedRenderRoot(),
		drawableCopies = drawableCopies,
		deformerCopies = deformerCopies,
		partCopies = partCopies,
		addedParameters = missingParameters.map { parameter -> parameter.id }.filter(keptParameterIds::contains),
		addedTiles = withArt.atlas.tiles.drop(atlas.tiles.size).map { tile -> tile.id },
		droppedReferences = links.dropped,
	)
}

/**
 * Turns copied objects into the ones to paste, each reference repointed: to the copy of what it names, else to the
 * object the document has by that id.  What it can do neither with is dropped, and noted in [dropped].
 *
 * @property PuppetModel                 document       The model being pasted into.
 * @property Map<DrawableId, DrawableId> drawableCopies Each copied drawable's new id.
 * @property Map<DeformerId, DeformerId> deformerCopies Each copied deformer's new id.
 * @property Map<PartId, PartId>         partCopies     Each copied part's new id.
 * @property Map<DeformerId, DeformerId> standIns       The new id of each parent the document no longer has.
 */
private class PastedLinks(
	private val document: PuppetModel,
	private val drawableCopies: Map<DrawableId, DrawableId>,
	private val deformerCopies: Map<DeformerId, DeformerId>,
	private val partCopies: Map<PartId, PartId>,
	private val standIns: Map<DeformerId, DeformerId>,
) {
	/** The links that could not be kept, in the order they were met. */
	val dropped = ArrayList<DroppedReference>()

	private val documentDrawableIds = document.drawables.mapTo(HashSet()) { drawable -> drawable.id }

	/**
	 * A copied drawable as it is pasted, with arrays of its own.
	 *
	 * @param Drawable    drawable The copied drawable.
	 * @param String      name     The name it takes.
	 * @param PuppetAtlas atlas    The atlas it is pasted over.
	 * @return Drawable The drawable to paste.
	 */
	fun pastedDrawable(drawable: Drawable, name: String, atlas: PuppetAtlas): Drawable {
		val pastedId = drawableCopies.getValue(drawable.id)

		return drawable.copy(
			id = pastedId,
			name = name,
			parentDeformerId = parentOf(drawable.parentDeformerId),
			maskedBy = masksOf(SelectionTarget.Drawable(pastedId), drawable.maskedBy),
			mesh = drawable.mesh?.let(::copiedMesh),
			geometryGrid = drawable.geometryGrid?.withCellsRewrapped(),
			// The atlas mapping is keyed by the source format's ids, so under a new id the drawable finds its texture
			// through the one it was copied from, or the original when that one was a copy itself.
			textureSourceId = if (pastedId == drawable.id) drawable.textureSourceId else drawable.textureSourceId ?: drawable.id,
			atlasTileId = drawable.atlasTileId?.takeIf { tileId -> tileId in atlas.tileById },
			skin = drawable.skin?.let { skin -> pastedSkin(pastedId, skin) },
		)
	}

	/**
	 * A copied deformer, or a parent standing in for one that is gone, as it is pasted.
	 *
	 * @param Deformer   deformer The copied deformer.
	 * @param DeformerId pastedId The id it takes.
	 * @param String     name     The name it takes.
	 * @return Deformer The deformer to paste.
	 */
	fun pastedDeformer(deformer: Deformer, pastedId: DeformerId, name: String): Deformer {
		val parent = parentOf(deformer.parent)
		val partId = deformer.partId?.let { id -> partCopies[id] ?: id.takeIf(document.partById::containsKey) }

		return when (deformer) {
			is Deformer.Warp -> deformer.copy(id = pastedId, name = name, parent = parent, partId = partId, geometryGrid = deformer.geometryGrid?.withCellsRewrapped())
			is Deformer.Rotation -> deformer.copy(id = pastedId, name = name, parent = parent, partId = partId, geometryGrid = deformer.geometryGrid?.withCellsRewrapped())
		}
	}

	/**
	 * A copied part as it is pasted, holding the copies of what it held.
	 *
	 * @param Part   part The copied part.
	 * @param String name The name it takes.
	 * @return Part The part to paste.
	 */
	fun pastedPart(part: Part, name: String): Part {
		val pastedId = partCopies.getValue(part.id)
		val pasted = SelectionTarget.Part(pastedId)

		return part.copy(
			id = pastedId,
			name = name,
			children = part.children.mapNotNull(::copyOf),
			composite = part.composite.copy(maskedBy = masksOf(pasted, part.composite.maskedBy), maskedByParts = partMasksOf(pasted, part.composite.maskedByParts)),
		)
	}

	/**
	 * The copy of a child of the parts tree.
	 *
	 * @param OrgChild child The copied part or drawable.
	 * @return OrgChild? Its copy, or null when it was not copied.
	 */
	fun copyOf(child: OrgChild): OrgChild? =
		when (child) {
			is OrgChild.Drawable -> drawableCopies[child.id]?.let { id -> OrgChild.Drawable(id) }
			is OrgChild.Part -> partCopies[child.id]?.let { id -> OrgChild.Part(id) }
		}

	/**
	 * Where a copy's parent deformer went.
	 *
	 * @param DeformerId? parentId The parent it was copied under, or null for none.
	 * @return DeformerId? The parent it is pasted under, or null for none.
	 */
	private fun parentOf(parentId: DeformerId?): DeformerId? = parentId?.let { id -> deformerCopies[id] ?: id.takeIf(document.deformerById::containsKey) ?: standIns[id] }

	/**
	 * The drawables that clip a pasted object.
	 *
	 * @param SelectionTarget  pasted The pasted object.
	 * @param List<DrawableId> masks  The drawables that clipped the copied one.
	 * @return List<DrawableId> The masks that could be kept.
	 */
	private fun masksOf(pasted: SelectionTarget, masks: List<DrawableId>): List<DrawableId> =
		masks.mapNotNull { id ->
			drawableCopies[id] ?: id.takeIf(documentDrawableIds::contains) ?: run {
				dropped.add(DroppedReference.Mask(pasted, SelectionTarget.Drawable(id)))
				null
			}
		}

	/**
	 * The parts that clip a pasted part.
	 *
	 * @param SelectionTarget pasted The pasted part.
	 * @param List<PartId>    masks  The parts that clipped the copied one.
	 * @return List<PartId> The masks that could be kept.
	 */
	private fun partMasksOf(pasted: SelectionTarget, masks: List<PartId>): List<PartId> =
		masks.mapNotNull { id ->
			partCopies[id] ?: id.takeIf(document.partById::containsKey) ?: run {
				dropped.add(DroppedReference.Mask(pasted, SelectionTarget.Part(id)))
				null
			}
		}

	/**
	 * A copied drawable's weights as they are pasted.  A deformer that is gone takes its weights with it, even where one
	 * of its ancestors is left, as when it is deleted.
	 *
	 * @param DrawableId  pastedId The pasted drawable.
	 * @param SkinBinding skin     The copied weights.
	 * @return SkinBinding? The weights that could be kept, or null for none.
	 */
	private fun pastedSkin(pastedId: DrawableId, skin: SkinBinding): SkinBinding? {
		val kept =
			skin.influences.mapNotNull { influence ->
				val deformerId = deformerCopies[influence.deformerId] ?: influence.deformerId.takeIf(document.deformerById::containsKey)

				if (deformerId == null) {
					dropped.add(DroppedReference.Weights(pastedId, influence.deformerId))
				}

				deformerId?.let { id -> influence.copy(deformerId = id) }
			}

		return if (kept.isEmpty()) null else copiedSkin(SkinBinding(kept))
	}
}

/**
 * The parents above the copied objects that this model no longer has, up to the nearest one it has or that was copied.
 *
 * @param ObjectCopy objects The copied objects.
 * @return List<Deformer> The missing parents, each once.
 */
private fun PuppetModel.missingParentsOf(objects: ObjectCopy): List<Deformer> {
	val copied = objects.model
	val copiedIds = objects.deformerIds.toSet()
	val parentIds = copied.drawables.mapNotNull { drawable -> drawable.parentDeformerId } + objects.deformerIds.mapNotNull { id -> copied.deformerById.getValue(id).parent }

	return parentIds
		.flatMap { parentId -> copied.deformerChain(parentId).takeWhile { deformer -> deformer.id !in copiedIds && deformer.id !in deformerById } }
		.distinctBy { deformer -> deformer.id }
}

/**
 * This model without the parents that stood in for ones that are gone, what they carried going to the parent above
 * each.  The deepest goes first, so whatever is kept in place is something that stays.
 *
 * @param Collection<DeformerId> standIns The parents to take out.
 * @param Function               rehome   Keeps the children of each in place ([withObjectsPasted]).
 * @return PuppetModel The model without them.
 */
private fun PuppetModel.withStandInsRemoved(
	standIns: Collection<DeformerId>,
	rehome: (before: PuppetModel, unwrapped: PuppetModel, removedId: DeformerId) -> PuppetModel,
): PuppetModel =
	standIns.sortedByDescending { id -> deformerChain(id).size }.fold(this) { before, id -> rehome(before, before.withDeformerDeleted(id, emptyMap()), id) }

/**
 * This model with the parameters a paste added settled: one nothing is keyed on is taken out again, since only a parent
 * that is gone used it, and each of the others joins the end of the panel's tree, when the panel has one.
 *
 * @param Set<ParameterId> addedIds The parameters the paste added.
 * @return PuppetModel The model with only the parameters it needs added.
 */
private fun PuppetModel.withUnusedTakenOut(addedIds: Set<ParameterId>): PuppetModel {
	if (addedIds.isEmpty()) {
		return this
	}

	val used = parameterIdsInUse()
	val kept = parameters.filter { parameter -> parameter.id !in addedIds || parameter.id in used }
	val leaves = kept.filter { parameter -> parameter.id in addedIds }.map { parameter -> ParameterNode.Param(parameter.id) }

	return copy(parameters = kept, parameterTree = if (parameterTree.isEmpty()) parameterTree else parameterTree + leaves)
}

/**
 * This model with the art tiles of [copied] it does not have, and the artwork entries those came from.  Each tile is on
 * no page, since another may have taken its place on the one it was on.
 *
 * @param PuppetModel copied The copied objects' model.
 * @return PuppetModel The model with the art at the end of its lists.
 */
private fun PuppetModel.withArtOf(copied: PuppetModel): PuppetModel {
	val missingTiles = copied.atlas.tiles.filter { tile -> tile.id !in atlas.tileById }

	if (missingTiles.isEmpty()) {
		return this
	}

	val listedIds = sources.mapTo(HashSet()) { source -> source.id }
	val namedIds = missingTiles.mapNotNullTo(HashSet()) { tile -> tile.source?.sourceId }
	val allSources = sources + copied.sources.filter { source -> source.id in namedIds && source.id !in listedIds }
	val tiles = missingTiles.map { tile -> tile.copy(placement = null, pinned = false, source = tile.source?.takeIf { layer -> allSources.any { source -> source.id == layer.sourceId } }) }

	return copy(atlas = atlas.copy(tiles = atlas.tiles + tiles), sources = allSources)
}

/**
 * Where the topmost pasted parts and drawables go: each directly after its original, or at the end of the top level when
 * the tree no longer has it.
 *
 * @param List<OrgChild> topmost The topmost copied children.
 * @param PastedLinks    links   Gives each one's copy.
 * @return List<OrgInsertion> The insertions, in order.
 */
private fun PuppetModel.insertionsBesideOriginals(topmost: List<OrgChild>, links: PastedLinks): List<OrgInsertion> {
	val containerByChild = HashMap<OrgChild, PartId?>()
	parts.asReversed().forEach { part -> part.children.forEach { child -> containerByChild[child] = part.id } }
	rootChildren.forEach { child -> containerByChild[child] = null }

	return topmost.mapNotNull { original ->
		val slot = if (original in containerByChild) OrgSlot.After(original) else OrgSlot.End
		links.copyOf(original)?.let { child -> OrgInsertion(containerByChild[original], child, slot) }
	}
}

/**
 * This model's deformers with each pasted one directly after its original, and at the end when that one is gone.
 *
 * @param Map<DeformerId, Deformer> pastedByOriginal The pasted deformers, by what each was copied from.
 * @return List<Deformer> The deformers.
 */
private fun PuppetModel.deformersBesideOriginals(pastedByOriginal: Map<DeformerId, Deformer>): List<Deformer> =
	deformers.flatMap { deformer -> listOfNotNull(deformer, pastedByOriginal[deformer.id]) } + (pastedByOriginal - deformerById.keys).values

/**
 * Copied glues as they are pasted, each between the copies of its two meshes.  An id is only the name a glue was
 * authored with, so one the model already has is left off instead of numbered.
 *
 * @param List<Glue>                  copied         The copied glues.
 * @param Map<DrawableId, DrawableId> drawableCopies Each copied drawable's new id.
 * @return List<Glue> The glues to paste.
 */
private fun PuppetModel.pastedGlues(copied: List<Glue>, drawableCopies: Map<DrawableId, DrawableId>): List<Glue> {
	val taken = glues.mapNotNullTo(HashSet()) { glue -> glue.id }

	return copied.mapNotNull { glue ->
		val meshA = drawableCopies[glue.meshA] ?: return@mapNotNull null
		val meshB = drawableCopies[glue.meshB] ?: return@mapNotNull null

		glue.copy(meshA = meshA, meshB = meshB, id = glue.id?.takeIf(taken::add))
	}
}

/**
 * These drawables with their texture coordinates, which address [from], carried over to [to].  Coordinates are stored
 * against a tile's place on its page, so a repack between the copy and the paste moves them.
 *
 * @param PuppetAtlas from The atlas the coordinates address.
 * @param PuppetAtlas to   The atlas they are to address.
 * @return List<Drawable> The drawables, each sampling the art it did.
 */
private fun List<Drawable>.withCoordinatesOf(from: PuppetAtlas, to: PuppetAtlas): List<Drawable> {
	val remapByTile = HashMap<AtlasTileId, AtlasTileRemap>()

	for (tileId in mapNotNullTo(LinkedHashSet()) { drawable -> drawable.atlasTileId }) {
		when (val outcome = tileRemap(from, to, tileId)) {
			TileRemapOutcome.Unchanged, TileRemapOutcome.Inexpressible -> {}

			is TileRemapOutcome.Remap -> {
				remapByTile[tileId] = outcome.remap
			}
		}
	}

	return remappedOver(remapByTile)
}

/**
 * The id each copied object takes: its own when nothing has it, else the next number on its base.  A copy of d_001 is
 * d_002, since numbering the whole id would only ever grow it.
 *
 * @param List<TId> copied The copied objects' ids.
 * @param List<TId> held   The ids that are taken.
 * @param Function  raw    An id's text.
 * @param Function  wrap   The id of a text.
 * @return Map<TId, TId> Each copied id's new one, in the order given.
 */
private fun <TId> idsOfCopies(copied: List<TId>, held: List<TId>, raw: (TId) -> String, wrap: (String) -> TId): Map<TId, TId> =
	copied.zip(keptOrNumbered(copied.map(raw), held.map(raw)) { id, taken -> firstFreeSuffixedId(unsuffixedId(id), taken) }.map(wrap)).toMap()

/**
 * The display name each copied object takes, by [idsOfCopies]'s rule.
 *
 * @param List<String> copied The copied objects' names.
 * @param List<String> held   The names that are taken.
 * @return List<String> Each one's name, in the order given.
 */
private fun namesOfCopies(copied: List<String>, held: List<String>): List<String> = keptOrNumbered(copied, held) { name, taken -> firstFreeSuffixed(unsuffixed(name), taken) }

/**
 * Each of [wanted] that [held] does not have, as it is, and a numbered form of every other.
 *
 * @param List<String> wanted   The ids or names wanted.
 * @param List<String> held     The ones that are taken.
 * @param Function     numbered The first numbered form of one that is not taken.
 * @return List<String> One for each wanted, in the order given.
 */
private fun keptOrNumbered(wanted: List<String>, held: List<String>, numbered: (String, (String) -> Boolean) -> String): List<String> {
	val heldSet = held.toHashSet()
	// Whatever is kept is taken before anything is numbered, so no number lands on one that a later object keeps.
	val taken = (held + wanted).toHashSet()

	return wanted.map { candidate -> if (candidate in heldSet) numbered(candidate, taken::contains).also(taken::add) else candidate }
}

/**
 * This grid in cells of its own, each holding the form its source's cell holds, so a later write to one cell of a
 * copy never reaches the grid it was copied from.
 *
 * @return KeyformGrid<TForm> The re-wrapped grid.
 */
internal fun <TForm> KeyformGrid<TForm>.withCellsRewrapped(): KeyformGrid<TForm> = KeyformGrid(axes, cells.map { cell -> KeyformCell(cell.coordinate, cell.form) })

/**
 * A copy of [mesh] with its own position arrays, so moving the copy never moves the original; a mesh whose canvas and
 * keyform-space positions are one shared array stays shared in the copy.
 *
 * @param DrawableMesh mesh The mesh to copy.
 * @return DrawableMesh The copy.
 */
internal fun copiedMesh(mesh: DrawableMesh): DrawableMesh {
	val positions = mesh.positions.copyOf()
	val localPositions = if (mesh.localPositions === mesh.positions) positions else mesh.localPositions.copyOf()

	return DrawableMesh(positions, localPositions, mesh.uvs, mesh.indices)
}

/**
 * A copy of [skin] with its own rest position arrays and offset cells, as [copiedMesh] gives a copy its own positions,
 * so moving the copy never moves the original.  Members and weights stay shared, as a mesh's uvs and indices do.
 *
 * @param SkinBinding skin The skin to copy.
 * @return SkinBinding The copy.
 */
internal fun copiedSkin(skin: SkinBinding): SkinBinding =
	SkinBinding(skin.influences.map { influence -> influence.copy(restPositions = influence.restPositions.copyOf(), offsetGrid = influence.offsetGrid?.withCellsRewrapped()) })