package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.AtlasTileRemap
import org.umamo.edit.atlas.TileRemapOutcome
import org.umamo.edit.atlas.remappedOver
import org.umamo.edit.atlas.tileRemap
import org.umamo.edit.parameter.withParameterLink
import org.umamo.edit.structure.firstFreeSuffixed
import org.umamo.edit.structure.firstFreeSuffixedId
import org.umamo.edit.structure.withDeformerDeleted
import org.umamo.edit.structure.withInsertions
import org.umamo.runtime.eval.EPS_KEY
import org.umamo.runtime.model.ArtFrame
import org.umamo.runtime.model.AtlasTile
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
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.artLayerOf
import org.umamo.runtime.model.artUvCarryAffine
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.lineageRoot
import org.umamo.runtime.model.unsuffixed
import org.umamo.runtime.model.unsuffixedId
import org.umamo.runtime.model.withDerivedRenderRoot

/** What an id copied in another document can name here. */
private val NOTHING_TO_LINK_TO = PuppetModel(parameters = emptyList(), parts = emptyList(), deformers = emptyList(), drawables = emptyList(), rootChildren = emptyList(), rootPartId = null)

/**
 * A link a copy had and its pasted object does not, because what it named was neither copied nor in the model, or was in
 * another document.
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
 * @property PuppetModel                           model             The model with the pasted objects.
 * @property Map<DrawableId, DrawableId>           drawableCopies    Each copied drawable's pasted one, in the order copied.
 * @property Map<DeformerId, DeformerId>           deformerCopies    Each copied deformer's pasted one, in the order copied.
 * @property Map<PartId, PartId>                   partCopies        Each copied part's pasted one, in the order copied.
 * @property Map<ParameterId, ParameterId>         addedParameters   The parameters the paste added, each by the copied one it is.
 * @property List<MatchedParameter>                matchedParameters The parameters of this document that objects from another
 *   one are keyed on now.  Empty for a paste into the document the copy is from.
 * @property List<AtlasTileId>                     tilesToPack       The art tiles of [model] that are on no page, where the
 *   copied art was on one.  Pasted drawables sample them, so they have to be packed before the paste is done.
 * @property List<DroppedReference>                droppedReferences The links that could not be kept.
 * @property Map<SelectionTarget, SelectionTarget> copies            The three maps of copies as one: the parts, the drawables, then the deformers.
 * @property SelectionTarget                       active            The one of [copies] that is to be the active object.
 */
class PastedObjects(
	val model: PuppetModel,
	val drawableCopies: Map<DrawableId, DrawableId>,
	val deformerCopies: Map<DeformerId, DeformerId>,
	val partCopies: Map<PartId, PartId>,
	val addedParameters: Map<ParameterId, ParameterId>,
	val matchedParameters: List<MatchedParameter>,
	val tilesToPack: List<AtlasTileId>,
	val droppedReferences: List<DroppedReference>,
	val copies: Map<SelectionTarget, SelectionTarget>,
	val active: SelectionTarget,
)

/**
 * Pastes [objects] into this model where [landing] says.
 *
 * In the document they were copied from, an id or name nothing in the model has is kept, and any other takes the next free
 * number, except that an object back under its own id keeps its name whatever else is named that.  A reference goes to the
 * copy of what it names when that was copied too, and otherwise to the object the model has by that id.  A parameter, art
 * tile, or artwork entry the model lacks is added back, and a mask or a weight with nothing left to name is dropped.  An
 * object whose parent is gone goes under the nearest ancestor that is left, and one whose art was reloaded shows the art the
 * model has now.
 *
 * From another document, the same id is another object, so what was not copied counts as gone, and a name that is taken is
 * numbered even where the id was free.  Parameters are the exception: they are matched by id ([parametersMatched]).
 *
 * Keeping art in place under another parent needs the evaluator, which :edit cannot see, so the caller hands [rehome].
 * It is called once for each parent that is gone, the deepest first.
 *
 * @param ObjectCopy   objects The copied objects.
 * @param PasteLanding landing Where they go in the parts tree, and beside which deformers.
 * @param CopiedFrom   from    The document they were copied from.
 * @param Function     rehome  Given the model with the objects under the parent that is gone, the model with that parent
 *   taken out and its children's numbers untouched, and the parent's id: the second model with those children kept in
 *   place.
 * @return PastedObjects The model with the objects, and what the paste did.
 */
fun PuppetModel.withObjectsPasted(
	objects: ObjectCopy,
	landing: PasteLanding,
	from: CopiedFrom = CopiedFrom.ThisDocument,
	rehome: (before: PuppetModel, unwrapped: PuppetModel, removedId: DeformerId) -> PuppetModel,
): PastedObjects {
	val matching = (from as? CopiedFrom.AnotherDocument)?.let { another -> parametersMatched(objects.model, another) }
	val copied = matching?.copied ?: objects.model
	val linkable = if (from is CopiedFrom.ThisDocument) this else NOTHING_TO_LINK_TO
	val taken = idsTakenFor(from)
	val copiedDeformers = objects.deformerIds.map { id -> copied.deformerById.getValue(id) }
	val missingParents = linkable.missingParentsOf(copied, objects.deformerIds)
	val drawableCopies = idsOfCopies(copied.drawables.map { drawable -> drawable.id }, taken.drawables, DrawableId::raw, ::DrawableId)
	val deformerCopies = idsOfCopies(objects.deformerIds, taken.deformers, DeformerId::raw, ::DeformerId)
	val partCopies = idsOfCopies(copied.parts.map { part -> part.id }, taken.parts, PartId::raw, ::PartId)
	// The parents that are gone stand in the model only until everything under them is placed, so they take their ids
	// last and never push a copy to another number.
	val standIns = idsOfCopies(missingParents.map { deformer -> deformer.id }, taken.deformers + deformerCopies.values, DeformerId::raw, ::DeformerId)
	val art = artFor(copied)
	val links = PastedLinks(linkable, from, drawableCopies, deformerCopies, partCopies, standIns, art.tileCopies)

	val drawableNames = namesOfCopies(copied.drawables, drawables, drawableCopies, from, Drawable::id, Drawable::name)
	val pastedDrawables =
		copied.drawables
			.withCoordinatesOver(copied, art)
			.mapIndexed { index, drawable -> links.pastedDrawable(drawable, drawableNames[index]) }
	val deformerNames = namesOfCopies(copiedDeformers, deformers, deformerCopies, from, Deformer::id, Deformer::name)
	val pastedDeformers = copiedDeformers.mapIndexed { index, deformer -> links.pastedDeformer(deformer, deformerCopies.getValue(deformer.id), deformerNames[index]) }
	val pastedStandIns = missingParents.map { deformer -> links.pastedDeformer(deformer, standIns.getValue(deformer.id), deformer.name) }
	val partNames = namesOfCopies(copied.parts, parts, partCopies, from, Part::id, Part::name)
	val pastedParts = copied.parts.mapIndexed { index, part -> links.pastedPart(part, partNames[index]) }
	val placed = withInsertions(insertionsAt(landing, objects, from, links::copyOf))

	val listedParameterIds = parameters.mapTo(HashSet()) { parameter -> parameter.id }
	val missingParameters = copied.parameters.filter { parameter -> parameter.id !in listedParameterIds }
	val pasted =
		copy(
			parameters = parameters + missingParameters,
			parts = placed.parts + pastedParts,
			deformers = deformersWith(objects.deformerIds.zip(pastedDeformers).toMap(), landing, objects.deformerOrder, from) + pastedStandIns,
			drawables = drawables + pastedDrawables,
			rootChildren = placed.rootChildren,
			glues = glues + pastedGlues(copied.glues, drawableCopies, taken.glues),
			atlas = art.document.atlas,
			sources = art.document.sources,
		)
			.withStandInsRemoved(standIns.values, rehome)
			.withParametersSettled(missingParameters.mapTo(HashSet()) { parameter -> parameter.id }, matching)
	val keptParameterIds = pasted.parameters.mapTo(HashSet()) { parameter -> parameter.id }
	val copies =
		buildMap<SelectionTarget, SelectionTarget> {
			partCopies.forEach { (original, copy) -> put(SelectionTarget.Part(original), SelectionTarget.Part(copy)) }
			drawableCopies.forEach { (original, copy) -> put(SelectionTarget.Drawable(original), SelectionTarget.Drawable(copy)) }
			deformerCopies.forEach { (original, copy) -> put(SelectionTarget.Deformer(original), SelectionTarget.Deformer(copy)) }
		}

	return PastedObjects(
		// Deformers alone leave the parts tree and what is drawn as they were.
		model = if (pastedDrawables.isEmpty() && pastedParts.isEmpty()) pasted else pasted.withDerivedRenderRoot(),
		drawableCopies = drawableCopies,
		deformerCopies = deformerCopies,
		partCopies = partCopies,
		addedParameters =
			objects.model.parameters
				.map { parameter -> parameter.id to (matching?.idByCopied?.getValue(parameter.id) ?: parameter.id) }
				.filter { (_, id) -> id !in listedParameterIds && id in keptParameterIds }
				.toMap(),
		matchedParameters = matching?.let { found -> matchedParametersIn(pasted, objects.model.parameters, found, copies.values.toSet()) }.orEmpty(),
		tilesToPack = copied.atlas.tiles.filter { tile -> tile.placement != null }.map(art::tileFor).filter { tile -> tile.placement == null }.map { tile -> tile.id },
		droppedReferences = links.dropped,
		copies = copies,
		active = copies.getValue(objects.active),
	)
}

/**
 * The ids pasted objects must not take.
 *
 * @property List<DrawableId> drawables The drawables' ids.
 * @property List<DeformerId> deformers The deformers' ids.
 * @property List<PartId>     parts     The parts' ids.
 * @property List<String>     glues     The names glues were authored with.
 */
private class TakenIds(
	val drawables: List<DrawableId>,
	val deformers: List<DeformerId>,
	val parts: List<PartId>,
	val glues: List<String>,
)

/**
 * The ids objects pasted into this model must not take: the ones it has.  For objects from another document that is also
 * every one the file had when it was opened, and every one a drawable's texture is found by, since either would tie the
 * pasted object to something of this document's.
 *
 * @param CopiedFrom from The document the objects are from.
 * @return TakenIds The ids.
 */
private fun PuppetModel.idsTakenFor(from: CopiedFrom): TakenIds =
	when (from) {
		is CopiedFrom.ThisDocument -> {
			TakenIds(drawables.map { drawable -> drawable.id }, deformers.map { deformer -> deformer.id }, parts.map { part -> part.id }, glues.mapNotNull { glue -> glue.id })
		}

		is CopiedFrom.AnotherDocument -> {
			val held = listOf(this, from.opened)

			TakenIds(
				drawables = held.flatMap { model -> model.drawables.flatMap { drawable -> listOfNotNull(drawable.id, drawable.textureSourceId) } },
				deformers = held.flatMap { model -> model.deformers.map { deformer -> deformer.id } },
				parts = held.flatMap { model -> model.parts.map { part -> part.id } },
				glues = held.flatMap { model -> model.glues.mapNotNull { glue -> glue.id } },
			)
		}
	}

/**
 * This document's own parameters that the pasted objects are keyed on.
 *
 * @param PuppetModel          model    The model with the objects in it.
 * @param List<Parameter>      copied   The parameters the copy has, as they are in its document.
 * @param ParameterMatching    matching The parameters found for those.
 * @param Set<SelectionTarget> pasted   The pasted objects.
 * @return List<MatchedParameter> The parameters, in the order of [copied].
 */
private fun PuppetModel.matchedParametersIn(model: PuppetModel, copied: List<Parameter>, matching: ParameterMatching, pasted: Set<SelectionTarget>): List<MatchedParameter> {
	val ownById = parameters.associateBy { parameter -> parameter.id }
	val keysById = HashMap<ParameterId, MutableSet<Float>>()
	val drawables = model.drawables.filter { drawable -> SelectionTarget.Drawable(drawable.id) in pasted }
	val drawableIds = drawables.mapTo(HashSet()) { drawable -> drawable.id }

	// Read from the objects as they ended up: one that lost its parent may have been keyed anew to stay in place.
	model
		.copy(
			parts = model.parts.filter { part -> SelectionTarget.Part(part.id) in pasted },
			deformers = model.deformers.filter { deformer -> SelectionTarget.Deformer(deformer.id) in pasted },
			drawables = drawables,
			glues = model.glues.filter { glue -> glue.meshA in drawableIds && glue.meshB in drawableIds },
		).forEachKeyedParameter { id, keys -> keysById.getOrPut(id, ::HashSet).addAll(keys.asList()) }

	return copied.mapNotNull { parameter ->
		val used = ownById[matching.idByCopied.getValue(parameter.id)] ?: return@mapNotNull null
		val keys = keysById[used.id] ?: return@mapNotNull null

		MatchedParameter(parameter, used, gotEndKeys = used.id in matching.withEndKeys, keysPastRange = keys.filter { key -> key < used.min - EPS_KEY || key > used.max + EPS_KEY }.sorted())
	}
}

/**
 * Turns copied objects into the ones to paste, each reference repointed: to the copy of what it names, else to the
 * object the document has by that id.  What it can do neither with is dropped, and noted in [dropped].
 *
 * @property PuppetModel                   document       What an id in the copy can name: the model being pasted into, or an
 *   empty one when the copy is from another document.
 * @property CopiedFrom                    from           The document the copy is from.
 * @property Map<DrawableId, DrawableId>   drawableCopies Each copied drawable's new id.
 * @property Map<DeformerId, DeformerId>   deformerCopies Each copied deformer's new id.
 * @property Map<PartId, PartId>           partCopies     Each copied part's new id.
 * @property Map<DeformerId, DeformerId>   standIns       The new id of each parent the document no longer has.
 * @property Map<AtlasTileId, AtlasTileId> tileCopies     The tile each copied one is pasted over.
 */
private class PastedLinks(
	private val document: PuppetModel,
	private val from: CopiedFrom,
	private val drawableCopies: Map<DrawableId, DrawableId>,
	private val deformerCopies: Map<DeformerId, DeformerId>,
	private val partCopies: Map<PartId, PartId>,
	private val standIns: Map<DeformerId, DeformerId>,
	private val tileCopies: Map<AtlasTileId, AtlasTileId>,
) {
	/** The links that could not be kept, in the order they were met. */
	val dropped = ArrayList<DroppedReference>()

	private val documentDrawableIds = document.drawables.mapTo(HashSet()) { drawable -> drawable.id }

	/**
	 * A copied drawable as it is pasted, with arrays of its own.
	 *
	 * @param Drawable drawable The copied drawable.
	 * @param String   name     The name it takes.
	 * @return Drawable The drawable to paste.
	 */
	fun pastedDrawable(drawable: Drawable, name: String): Drawable {
		val pastedId = drawableCopies.getValue(drawable.id)

		return drawable.copy(
			id = pastedId,
			name = name,
			parentDeformerId = parentOf(drawable.parentDeformerId),
			maskedBy = masksOf(SelectionTarget.Drawable(pastedId), drawable.maskedBy),
			mesh = drawable.mesh?.let(::copiedMesh),
			geometryGrid = drawable.geometryGrid?.withCellsRewrapped(),
			// The atlas mapping is keyed by the source format's ids, so under a new id the drawable finds its texture
			// through the one it was copied from, or the original when that one was a copy itself.  Another document's
			// ids and pages mean something else in this one's mapping.
			textureSourceId =
				when {
					from is CopiedFrom.AnotherDocument -> null
					pastedId == drawable.id -> drawable.textureSourceId
					else -> drawable.textureSourceId ?: drawable.id
				},
			texturePage = if (from is CopiedFrom.AnotherDocument) -1 else drawable.texturePage,
			atlasTileId = drawable.atlasTileId?.let(tileCopies::get),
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
 * The parents above the copied objects that this model does not have, up to the nearest one it has or that was copied.
 *
 * @param PuppetModel      copied      The copied objects' model.
 * @param List<DeformerId> deformerIds The deformers of it that were copied.
 * @return List<Deformer> The missing parents, each once.
 */
private fun PuppetModel.missingParentsOf(copied: PuppetModel, deformerIds: List<DeformerId>): List<Deformer> {
	val copiedIds = deformerIds.toSet()
	val parentIds = copied.drawables.mapNotNull { drawable -> drawable.parentDeformerId } + deformerIds.mapNotNull { id -> copied.deformerById.getValue(id).parent }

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
 * This model with the parameters a paste added settled.  One nothing is keyed on is taken out again, since only a parent
 * that is gone used it.
 *
 * Each of the others joins the end of the panel's tree, when the panel has one.  From another document it goes with those
 * of its group instead: into the group by that name, or a new one at the end.  Two that were linked there are linked here,
 * where both were added.
 *
 * @param Set<ParameterId>   addedIds The parameters the paste added.
 * @param ParameterMatching? matching The copy they came with, from another document, or null for a paste into its own.
 * @return PuppetModel The model with only the parameters it needs added.
 */
private fun PuppetModel.withParametersSettled(addedIds: Set<ParameterId>, matching: ParameterMatching?): PuppetModel {
	if (addedIds.isEmpty()) {
		return this
	}

	val used = parameterIdsInUse()
	val kept = parameters.filter { parameter -> parameter.id !in addedIds || parameter.id in used }
	val settled = copy(parameters = kept)
	val keptIds = kept.mapNotNullTo(LinkedHashSet()) { parameter -> parameter.id.takeIf(addedIds::contains) }

	if (matching == null) {
		return settled.withParametersListed(keptIds.map { id -> id to null })
	}

	val grouped = matching.copied.parametersWithGroupNames().filter { (id, _) -> id in keptIds }

	return matching.copied.parameterLinks
		.filter { link -> link.horizontal in keptIds && link.vertical in keptIds }
		.fold(settled.withParametersListed(grouped)) { model, link -> model.withParameterLink(link.horizontal, link.vertical, linked = true) }
}

/**
 * The art copied drawables are pasted over.
 *
 * @property PuppetModel                   document   The model being pasted into, with any art it lacked.
 * @property Map<AtlasTileId, AtlasTileId> tileCopies The tile of [document] each copied one is pasted over.
 */
private class PastedArt(
	val document: PuppetModel,
	val tileCopies: Map<AtlasTileId, AtlasTileId>,
) {
	/**
	 * The tile a copied one is pasted over.
	 *
	 * @param AtlasTile copied The copied tile.
	 * @return AtlasTile The tile of [document].
	 */
	fun tileFor(copied: AtlasTile): AtlasTile = document.atlas.tileById.getValue(tileCopies.getValue(copied.id))
}

/**
 * Finds the art of [copied] in this model, and adds back what is not there with the artwork entries it came from.
 *
 * A reload replaces a tile with one of the same lineage, and undoing the reload brings the first one back.  Either
 * stands for the other, so the model never holds two tiles of one lineage.  A tile that is added back is on no page,
 * since another may have taken its place on the one it was on.
 *
 * @param PuppetModel copied The copied objects' model.
 * @return PastedArt The art to paste over.
 */
private fun PuppetModel.artFor(copied: PuppetModel): PastedArt {
	val tileCopies =
		copied.atlas.tiles.associate { tile ->
			val standing = atlas.tileById[tile.id] ?: atlas.tiles.firstOrNull { held -> held.id.lineageRoot == tile.id.lineageRoot } ?: tile

			tile.id to standing.id
		}
	val missingTiles = copied.atlas.tiles.filter { tile -> tileCopies.getValue(tile.id) !in atlas.tileById }

	if (missingTiles.isEmpty()) {
		return PastedArt(this, tileCopies)
	}

	val listedIds = sources.mapTo(HashSet()) { source -> source.id }
	val namedIds = missingTiles.mapNotNullTo(HashSet()) { tile -> tile.source?.sourceId }
	val allSources = sources + copied.sources.filter { source -> source.id in namedIds && source.id !in listedIds }
	val tiles = missingTiles.map { tile -> tile.copy(placement = null, pinned = false, source = tile.source?.takeIf { layer -> allSources.any { source -> source.id == layer.sourceId } }) }

	return PastedArt(copy(atlas = atlas.copy(tiles = atlas.tiles + tiles), sources = allSources), tileCopies)
}

/**
 * How coordinates over a copied tile's art move to the art of the tile standing for it.  Each keeps naming the canvas
 * pixel it named, as it does in a reload.  Without a record of where both were, the art is taken not to have moved.
 *
 * @param PuppetModel copied     The copied objects' model.
 * @param AtlasTile   copiedTile The copied tile.
 * @param PuppetModel document   The model being pasted into.
 * @param AtlasTile   tile       The tile of [document] standing for it.
 * @return FloatArray? The affine ([artUvCarryAffine]), or null when the art is the same or has no size.
 */
private fun artChangeBetween(copied: PuppetModel, copiedTile: AtlasTile, document: PuppetModel, tile: AtlasTile): FloatArray? {
	val isSameArt = tile.id == copiedTile.id && tile.width == copiedTile.width && tile.height == copiedTile.height

	if (isSameArt || tile.width <= 0 || tile.height <= 0) {
		return null
	}

	val copiedLayer = copiedTile.source?.let(copied::artLayerOf)
	val layer = tile.source?.let(document::artLayerOf)
	val (movedRight, movedDown) = if (copiedLayer == null || layer == null) 0 to 0 else layer.left - copiedLayer.left to layer.top - copiedLayer.top

	return artUvCarryAffine(ArtFrame(0, 0, copiedTile.width, copiedTile.height), ArtFrame(movedRight, movedDown, tile.width, tile.height))
}

/**
 * Copied glues as they are pasted, each between the copies of its two meshes.  An id is only the name a glue was
 * authored with, so one that is taken is left off instead of numbered.
 *
 * @param List<Glue>                  copied         The copied glues.
 * @param Map<DrawableId, DrawableId> drawableCopies Each copied drawable's new id.
 * @param Collection<String>          held           The ids that are taken.
 * @return List<Glue> The glues to paste.
 */
private fun pastedGlues(copied: List<Glue>, drawableCopies: Map<DrawableId, DrawableId>, held: Collection<String>): List<Glue> {
	val taken = held.toHashSet()

	return copied.mapNotNull { glue ->
		val meshA = drawableCopies[glue.meshA] ?: return@mapNotNull null
		val meshB = drawableCopies[glue.meshB] ?: return@mapNotNull null

		glue.copy(meshA = meshA, meshB = meshB, id = glue.id?.takeIf(taken::add))
	}
}

/**
 * These copied drawables with their texture coordinates carried over to the art they are pasted over.  Coordinates are
 * stored against a tile's place on its page, so a repack between the copy and the paste moves them, and so does a
 * reload.
 *
 * @param PuppetModel copied The copied objects' model, whose atlas the coordinates address.
 * @param PastedArt   art    The art to paste over.
 * @return List<Drawable> The drawables, still naming the copied tiles.
 */
private fun List<Drawable>.withCoordinatesOver(copied: PuppetModel, art: PastedArt): List<Drawable> {
	val remapByTile = HashMap<AtlasTileId, AtlasTileRemap>()

	for (copiedTile in copied.atlas.tiles) {
		val tile = art.tileFor(copiedTile)

		when (val outcome = tileRemap(copied.atlas, art.document.atlas, copiedTile.id, tile.id, artChangeBetween(copied, copiedTile, art.document, tile))) {
			TileRemapOutcome.Unchanged, TileRemapOutcome.Inexpressible -> {}

			is TileRemapOutcome.Remap -> {
				remapByTile[copiedTile.id] = outcome.remap
			}
		}
	}

	return remappedOver(remapByTile)
}

/**
 * The id each copied object takes: its own when nothing has it, else the next number on its base.  A copy of d_001 is
 * d_002, since numbering the whole id would only ever grow it.
 *
 * @param List<TId>       copied     The copied objects' ids.
 * @param List<TId>       held       The ids that are taken.
 * @param Function        raw        An id's text.
 * @param Function        wrap       The id of a text.
 * @param Collection<TId> passedOver Ids that are free to keep, and that no number may land on.
 * @return Map<TId, TId> Each copied id's new one, in the order given.
 */
internal fun <TId> idsOfCopies(copied: List<TId>, held: List<TId>, raw: (TId) -> String, wrap: (String) -> TId, passedOver: Collection<TId> = emptyList()): Map<TId, TId> =
	copied.zip(keptOrNumbered(copied.map(raw), held.map(raw), passedOver.map(raw)) { id, taken -> firstFreeSuffixedId(unsuffixedId(id), taken) }.map(wrap)).toMap()

/**
 * The display name each copied object takes, by [idsOfCopies]'s rule, except that one back in its own document under its
 * own id keeps its name too.  Names need not be unique, so an object that was cut may share its own with others that are
 * still there.
 *
 * @param List<TObject> copied The copied objects.
 * @param List<TObject> held   The model's objects of that kind.
 * @param Map<TId, TId> copies The id each copied object takes.
 * @param CopiedFrom    from   The document the copied objects are from.
 * @param Function      id     An object's id.
 * @param Function      name   An object's name.
 * @return List<String> Each one's name, in the order given.
 */
private fun <TObject, TId> namesOfCopies(copied: List<TObject>, held: List<TObject>, copies: Map<TId, TId>, from: CopiedFrom, id: (TObject) -> TId, name: (TObject) -> String): List<String> {
	val isBack = copied.map { item -> from is CopiedFrom.ThisDocument && copies[id(item)] == id(item) }

	return keptOrNumbered(copied.map(name), held.map(name), mayBeShared = isBack::get) { base, taken -> firstFreeSuffixed(unsuffixed(base), taken) }
}

/**
 * Each of [wanted] that [held] does not have or that may be shared, as it is, and a numbered form of every other.
 *
 * @param List<String> wanted      The ids or names wanted.
 * @param List<String> held        The ones that are taken.
 * @param List<String> passedOver  More that a numbered form must not be, though one of [wanted] may.
 * @param Function     mayBeShared Whether the one at an index is kept even when it is taken.
 * @param Function     numbered    The first numbered form of one that is not taken.
 * @return List<String> One for each wanted, in the order given.
 */
internal fun keptOrNumbered(
	wanted: List<String>,
	held: List<String>,
	passedOver: List<String> = emptyList(),
	mayBeShared: (Int) -> Boolean = { false },
	numbered: (String, (String) -> Boolean) -> String,
): List<String> {
	val heldSet = held.toHashSet()
	// Whatever is kept is taken before anything is numbered, so no number lands on one that a later object keeps.
	val taken = (held + wanted + passedOver).toHashSet()

	return wanted.mapIndexed { index, candidate -> if (candidate in heldSet && !mayBeShared(index)) numbered(candidate, taken::contains).also(taken::add) else candidate }
}

/**
 * This grid in cells of its own, each holding the form its source's cell holds, so a later write to one cell of a
 * copy never reaches the grid it was copied from.
 *
 * @return KeyformGrid<TForm> The re-wrapped grid.
 */
private fun <TForm> KeyformGrid<TForm>.withCellsRewrapped(): KeyformGrid<TForm> = KeyformGrid(axes, cells.map { cell -> KeyformCell(cell.coordinate, cell.form) })

/**
 * A copy of [mesh] with its own position arrays, so moving the copy never moves the original; a mesh whose canvas and
 * keyform-space positions are one shared array stays shared in the copy.
 *
 * @param DrawableMesh mesh The mesh to copy.
 * @return DrawableMesh The copy.
 */
private fun copiedMesh(mesh: DrawableMesh): DrawableMesh {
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
private fun copiedSkin(skin: SkinBinding): SkinBinding =
	SkinBinding(skin.influences.map { influence -> influence.copy(restPositions = influence.restPositions.copyOf(), offsetGrid = influence.offsetGrid?.withCellsRewrapped()) })