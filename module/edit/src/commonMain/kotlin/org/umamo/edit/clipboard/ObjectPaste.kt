package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.parameter.withParameterLink
import org.umamo.edit.structure.firstFreeSuffixed
import org.umamo.edit.structure.firstFreeSuffixedId
import org.umamo.edit.structure.withDeformerDeleted
import org.umamo.edit.structure.withInsertions
import org.umamo.runtime.eval.EPS_KEY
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
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.unsuffixed
import org.umamo.runtime.model.unsuffixedId
import org.umamo.runtime.model.withDerivedRenderRoot

/** Empty sentinel model used when resolving ids copied from another document. */
private val NOTHING_TO_LINK_TO = PuppetModel(parameters = emptyList(), parts = emptyList(), deformers = emptyList(), drawables = emptyList(), rootChildren = emptyList(), rootPartId = null)

/** A reference dropped during paste because its target was neither copied nor present in the destination. */
sealed interface DroppedReference {
	/**
	 * A clipping mask reference that was dropped.
	 *
	 * @property SelectionTarget pasted The pasted drawable or part.
	 * @property SelectionTarget mask   The missing mask target.
	 */
	data class Mask(val pasted: SelectionTarget, val mask: SelectionTarget) : DroppedReference

	/**
	 * Skin weights referencing a missing deformer; their weight returns to the drawable's parent.
	 *
	 * @property DrawableId pasted   The pasted drawable.
	 * @property DeformerId deformer The missing deformer.
	 */
	data class Weights(val pasted: DrawableId, val deformer: DeformerId) : DroppedReference
}

/**
 * Result of pasting copied objects into a [PuppetModel].
 *
 * @property PuppetModel                           model                 The updated model.
 * @property Map<DrawableId, DrawableId>           drawableCopies        Original-to-pasted drawable id map, in copy order.
 * @property Map<DeformerId, DeformerId>           deformerCopies        Original-to-pasted deformer id map, in copy order.
 * @property Map<PartId, PartId>                   partCopies            Original-to-pasted part id map, in copy order.
 * @property Map<ParameterId, ParameterId>         addedParameters       Parameters added by the paste, keyed by copied id.
 * @property List<MatchedParameter>                matchedParameters     Destination parameters bound to objects copied from another document.
 * @property Boolean                               hasMatchingParameters Whether cross-document objects key on parameters also present here.
 * @property List<AtlasTileId>                     tilesToPack           Unplaced atlas tiles sampled by pasted drawables that must be packed before finalizing.
 * @property List<DroppedReference>                droppedReferences     References dropped during paste.
 * @property Map<SelectionTarget, SelectionTarget> copies                Combined map of pasted parts, drawables, and deformers.
 * @property SelectionTarget                       active                The pasted target that should become active.
 */
class PastedObjects(
	val model: PuppetModel,
	val drawableCopies: Map<DrawableId, DrawableId>,
	val deformerCopies: Map<DeformerId, DeformerId>,
	val partCopies: Map<PartId, PartId>,
	val addedParameters: Map<ParameterId, ParameterId>,
	val matchedParameters: List<MatchedParameter>,
	val hasMatchingParameters: Boolean,
	val tilesToPack: List<AtlasTileId>,
	val droppedReferences: List<DroppedReference>,
	val copies: Map<SelectionTarget, SelectionTarget>,
	val active: SelectionTarget,
)

/**
 * Pastes [objects] into this model at [landing], resolving ids, names, parameters, artwork tiles,
 * and missing parent deformers according to [from].
 *
 * @param ObjectCopy   objects The copied objects.
 * @param PasteLanding landing Target location in the parts tree and deformer list.
 * @param CopiedFrom   from    Origin document relative to this model.
 * @param Function     rehome  Re-expresses children in place when removing a missing parent deformer, called deepest first.
 * @return PastedObjects The updated model and paste metadata.
 */
fun PuppetModel.withObjectsPasted(
	objects: ObjectCopy,
	landing: PasteLanding,
	from: CopiedFrom = CopiedFrom.ThisDocument,
	rehome: (before: PuppetModel, unwrapped: PuppetModel, removedId: DeformerId) -> PuppetModel,
): PastedObjects =
	when (from) {
		is CopiedFrom.ThisDocument -> {
			withPlacedObjectsPasted(objects, landing, from, rehome)
		}

		is CopiedFrom.AnotherDocument -> {
			val document = withCanvasOf(objects.model)

			document.withPlacedObjectsPasted(objects.placedOn(document), landing, from, rehome)
		}
	}

/**
 * Pastes [objects] that are already positioned on this model's canvas.
 *
 * @param ObjectCopy   objects The copied objects.
 * @param PasteLanding landing Target location in the parts tree and deformer list.
 * @param CopiedFrom   from    Origin document relative to this model.
 * @param Function     rehome  Re-expresses children in place when removing a missing parent deformer.
 * @return PastedObjects The updated model and paste metadata.
 */
private fun PuppetModel.withPlacedObjectsPasted(
	objects: ObjectCopy,
	landing: PasteLanding,
	from: CopiedFrom,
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
	// Assign stand-in ids last so temporary missing-parent wrappers do not shift copied deformer ids.
	val standIns = idsOfCopies(missingParents.map { deformer -> deformer.id }, taken.deformers + deformerCopies.values, DeformerId::raw, ::DeformerId)
	val art = artFor(copied, from)
	val links = PastedLinks(linkable, from, drawableCopies, deformerCopies, partCopies, standIns, art.tileCopies)

	val drawableNames = namesOfCopies(copied.drawables, drawables, drawableCopies, from, Drawable::id, Drawable::name)
	val pastedDrawables = art.drawablesOverIt().mapIndexed { index, drawable -> links.pastedDrawable(drawable, drawableNames[index]) }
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
	val addedParameters =
		objects.model.parameters
			.map { parameter -> parameter.id to (matching?.idByCopied?.getValue(parameter.id) ?: parameter.id) }
			.filter { (_, id) -> id !in listedParameterIds && id in keptParameterIds }
			.toMap()
	val matchedParameters = matching?.let { found -> matchedParametersIn(pasted, objects.model.parameters, found, copies.values.toSet()) }.orEmpty()

	return PastedObjects(
		// Skip re-deriving the render root when only deformers were pasted.
		model = if (pastedDrawables.isEmpty() && pastedParts.isEmpty()) pasted else pasted.withDerivedRenderRoot(),
		drawableCopies = drawableCopies,
		deformerCopies = deformerCopies,
		partCopies = partCopies,
		addedParameters = addedParameters,
		matchedParameters = matchedParameters,
		hasMatchingParameters = matchedParameters.isNotEmpty() || addedParameters.keys.any { id -> id in matching?.inBoth.orEmpty() },
		tilesToPack = art.tilesToPack(),
		droppedReferences = links.dropped,
		copies = copies,
		active = copies.getValue(objects.active),
	)
}

/**
 * Ids reserved during paste so copied objects do not collide with existing entities.
 *
 * @property List<DrawableId> drawables Reserved drawable ids.
 * @property List<DeformerId> deformers Reserved deformer ids.
 * @property List<PartId>     parts     Reserved part ids.
 * @property List<String>     glues     Reserved glue names.
 */
private class TakenIds(
	val drawables: List<DrawableId>,
	val deformers: List<DeformerId>,
	val parts: List<PartId>,
	val glues: List<String>,
)

/**
 * Collects the ids pasted objects must avoid.  For cross-document pastes, also reserves ids from
 * the file as opened and texture source ids so pasted objects cannot alias existing entries.
 *
 * @param CopiedFrom from Origin document relative to this model.
 * @return TakenIds The reserved ids.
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
 * Reports destination parameters keyed by the pasted objects, in the order of [copied].
 *
 * @param PuppetModel          model    The model containing the pasted objects.
 * @param List<Parameter>      copied   The copied parameters as authored in their source document.
 * @param ParameterMatching    matching Parameter match results.
 * @param Set<SelectionTarget> pasted   The pasted targets.
 * @return List<MatchedParameter> Matched parameters used by the pasted objects.
 */
private fun PuppetModel.matchedParametersIn(model: PuppetModel, copied: List<Parameter>, matching: ParameterMatching, pasted: Set<SelectionTarget>): List<MatchedParameter> {
	val ownById = parameters.associateBy { parameter -> parameter.id }
	val keysById = HashMap<ParameterId, MutableSet<Float>>()
	val drawables = model.drawables.filter { drawable -> SelectionTarget.Drawable(drawable.id) in pasted }
	val drawableIds = drawables.mapTo(HashSet()) { drawable -> drawable.id }

	// Inspect the final pasted objects because rehoming may have added keys.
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
 * Remaps copied objects and their references onto destination ids, recording unresolvable links in [dropped].
 *
 * @property PuppetModel                   document       Reference lookup model (empty for cross-document pastes).
 * @property CopiedFrom                    from           Origin document relative to the destination.
 * @property Map<DrawableId, DrawableId>   drawableCopies Original-to-pasted drawable id map.
 * @property Map<DeformerId, DeformerId>   deformerCopies Original-to-pasted deformer id map.
 * @property Map<PartId, PartId>           partCopies     Original-to-pasted part id map.
 * @property Map<DeformerId, DeformerId>   standIns       Temporary ids for missing parent deformers.
 * @property Map<AtlasTileId, AtlasTileId> tileCopies     Original-to-destination atlas tile id map.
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
	/** References dropped during remapping, in encounter order. */
	val dropped = ArrayList<DroppedReference>()

	private val documentDrawableIds = document.drawables.mapTo(HashSet()) { drawable -> drawable.id }

	/**
	 * Builds a pasted copy of [drawable] with remapped references and cloned position arrays.
	 *
	 * @param Drawable drawable The copied drawable.
	 * @param String   name     The assigned display name.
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
			// Atlas mapping keys by source id, so renamed copies retain their original textureSourceId.
			// Cross-document ids and pages refer to a different atlas mapping and are cleared.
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
	 * Builds a pasted copy of [deformer] (or a missing-parent stand-in) with remapped references.
	 *
	 * @param Deformer   deformer The copied deformer.
	 * @param DeformerId pastedId The assigned id.
	 * @param String     name     The assigned display name.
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
	 * Builds a pasted copy of [part] with remapped children and masks.
	 *
	 * @param Part   part The copied part.
	 * @param String name The assigned display name.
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
	 * Maps an org-tree child to its pasted copy, or null if it was not copied.
	 *
	 * @param OrgChild child The copied child reference.
	 * @return OrgChild? The pasted reference, or null.
	 */
	fun copyOf(child: OrgChild): OrgChild? =
		when (child) {
			is OrgChild.Drawable -> drawableCopies[child.id]?.let { id -> OrgChild.Drawable(id) }
			is OrgChild.Part -> partCopies[child.id]?.let { id -> OrgChild.Part(id) }
		}

	/**
	 * Resolves the destination parent deformer id for a copied object.
	 *
	 * @param DeformerId? parentId The original parent id, or null.
	 * @return DeformerId? The resolved parent id, or null.
	 */
	private fun parentOf(parentId: DeformerId?): DeformerId? = parentId?.let { id -> deformerCopies[id] ?: id.takeIf(document.deformerById::containsKey) ?: standIns[id] }

	/**
	 * Resolves drawable mask ids, recording dropped ones in [dropped].
	 *
	 * @param SelectionTarget  pasted The pasted object.
	 * @param List<DrawableId> masks  The original mask ids.
	 * @return List<DrawableId> The kept mask ids.
	 */
	private fun masksOf(pasted: SelectionTarget, masks: List<DrawableId>): List<DrawableId> =
		masks.mapNotNull { id ->
			drawableCopies[id] ?: id.takeIf(documentDrawableIds::contains) ?: run {
				dropped.add(DroppedReference.Mask(pasted, SelectionTarget.Drawable(id)))
				null
			}
		}

	/**
	 * Resolves part mask ids, recording dropped ones in [dropped].
	 *
	 * @param SelectionTarget pasted The pasted part.
	 * @param List<PartId>    masks  The original part mask ids.
	 * @return List<PartId> The kept part mask ids.
	 */
	private fun partMasksOf(pasted: SelectionTarget, masks: List<PartId>): List<PartId> =
		masks.mapNotNull { id ->
			partCopies[id] ?: id.takeIf(document.partById::containsKey) ?: run {
				dropped.add(DroppedReference.Mask(pasted, SelectionTarget.Part(id)))
				null
			}
		}

	/**
	 * Remaps skin influences onto pasted or existing deformers, recording dropped ones in [dropped].
	 *
	 * @param DrawableId  pastedId The pasted drawable id.
	 * @param SkinBinding skin     The original skin binding.
	 * @return SkinBinding? The remapped binding, or null if no influences remain.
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
 * Collects unique ancestor deformers in [copied] missing from both this model and [deformerIds].
 *
 * @param PuppetModel      copied      The copied objects' model.
 * @param List<DeformerId> deformerIds The copied deformer ids.
 * @return List<Deformer> The missing ancestors.
 */
private fun PuppetModel.missingParentsOf(copied: PuppetModel, deformerIds: List<DeformerId>): List<Deformer> {
	val copiedIds = deformerIds.toSet()
	val parentIds = copied.drawables.mapNotNull { drawable -> drawable.parentDeformerId } + deformerIds.mapNotNull { id -> copied.deformerById.getValue(id).parent }

	return parentIds
		.flatMap { parentId -> copied.deformerChain(parentId).takeWhile { deformer -> deformer.id !in copiedIds && deformer.id !in deformerById } }
		.distinctBy { deformer -> deformer.id }
}

/**
 * Removes temporary [standIns] deepest first, rehoming their children in place via [rehome].
 *
 * @param Collection<DeformerId> standIns Stand-in deformer ids to remove.
 * @param Function               rehome   Re-expresses children in place when removing a stand-in.
 * @return PuppetModel The model without stand-ins.
 */
private fun PuppetModel.withStandInsRemoved(
	standIns: Collection<DeformerId>,
	rehome: (before: PuppetModel, unwrapped: PuppetModel, removedId: DeformerId) -> PuppetModel,
): PuppetModel =
	standIns.sortedByDescending { id -> deformerChain(id).size }.fold(this) { before, id -> rehome(before, before.withDeformerDeleted(id, emptyMap()), id) }

/**
 * Drops unused parameters in [addedIds] and inserts the remaining ones into the parameter panel tree.
 * Cross-document parameters preserve their source group names and links.
 *
 * @param Set<ParameterId>   addedIds Parameters added by the paste.
 * @param ParameterMatching? matching Cross-document parameter match data, or null for same-document pastes.
 * @return PuppetModel The updated model.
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
 * Remaps copied glues onto their pasted drawable copies, clearing duplicate glue names.
 *
 * @param List<Glue>                  copied         The copied glues.
 * @param Map<DrawableId, DrawableId> drawableCopies Original-to-pasted drawable id map.
 * @param Collection<String>          held           Glue names already in use.
 * @return List<Glue> The remapped glues.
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
 * Assigns each copied id its original value if free, otherwise the next numbered suffix on its base.
 *
 * @param List<TId>       copied     Copied ids.
 * @param List<TId>       held       Reserved ids.
 * @param Function        raw        Extracts the string form of an id.
 * @param Function        wrap       Constructs an id from its string form.
 * @param Collection<TId> passedOver Ids allowed to be kept verbatim, but unavailable for numbering.
 * @return Map<TId, TId> Original-to-assigned id map.
 */
internal fun <TId> idsOfCopies(copied: List<TId>, held: List<TId>, raw: (TId) -> String, wrap: (String) -> TId, passedOver: Collection<TId> = emptyList()): Map<TId, TId> =
	copied.zip(keptOrNumbered(copied.map(raw), held.map(raw), passedOver.map(raw)) { id, taken -> firstFreeSuffixedId(unsuffixedId(id), taken) }.map(wrap)).toMap()

/**
 * Assigns display names for copied objects.  Objects returning to their own document under their
 * original id may keep their existing name even when already used.
 *
 * @param List<TObject> copied Copied objects.
 * @param List<TObject> held   Existing destination objects of the same kind.
 * @param Map<TId, TId> copies Assigned id map.
 * @param CopiedFrom    from   Origin document relative to the destination.
 * @param Function      id     Extracts an object's id.
 * @param Function      name   Extracts an object's name.
 * @return List<String> Assigned names, in input order.
 */
private fun <TObject, TId> namesOfCopies(copied: List<TObject>, held: List<TObject>, copies: Map<TId, TId>, from: CopiedFrom, id: (TObject) -> TId, name: (TObject) -> String): List<String> {
	val isBack = copied.map { item -> from is CopiedFrom.ThisDocument && copies[id(item)] == id(item) }

	return keptOrNumbered(copied.map(name), held.map(name), mayBeShared = isBack::get) { base, taken -> firstFreeSuffixed(unsuffixed(base), taken) }
}

/**
 * Keeps each entry in [wanted] when unused or allowed by [mayBeShared]; otherwise replaces it via [numbered].
 *
 * @param List<String> wanted      Candidate ids or names.
 * @param List<String> held        Already-used values.
 * @param List<String> passedOver  Values disallowed as generated suffixes.
 * @param Function     mayBeShared Returns whether the entry at an index may collide with [held].
 * @param Function     numbered    Produces the next free numbered form for a colliding value.
 * @return List<String> Resolved values, in input order.
 */
internal fun keptOrNumbered(
	wanted: List<String>,
	held: List<String>,
	passedOver: List<String> = emptyList(),
	mayBeShared: (Int) -> Boolean = { false },
	numbered: (String, (String) -> Boolean) -> String,
): List<String> {
	val heldSet = held.toHashSet()
	// Reserve all kept candidates before numbering so suffixes do not collide with later entries.
	val taken =
		buildList {
			addAll(held)
			addAll(wanted)
			addAll(passedOver)
		}.toHashSet()

	return wanted.mapIndexed { index, candidate -> if (candidate in heldSet && !mayBeShared(index)) numbered(candidate, taken::contains).also(taken::add) else candidate }
}

/**
 * Copies the grid's cell wrappers so mutating a pasted cell does not affect the source grid.
 *
 * @return KeyformGrid<TForm> The re-wrapped grid.
 */
private fun <TForm> KeyformGrid<TForm>.withCellsRewrapped(): KeyformGrid<TForm> = KeyformGrid(axes, cells.map { cell -> KeyformCell(cell.coordinate, cell.form) })

/**
 * Copies [mesh] with cloned position arrays, preserving aliasing where two of them share an array.
 *
 * @param DrawableMesh mesh The mesh to copy.
 * @return DrawableMesh The copy.
 */
private fun copiedMesh(mesh: DrawableMesh): DrawableMesh {
	val positions = mesh.positions.copyOf()
	val localPositions = if (mesh.localPositions === mesh.positions) positions else mesh.localPositions.copyOf()

	return mesh.withPositions(positions, localPositions, mesh.defaultMovedWith(localPositions) { default -> default.copyOf() })
}

/**
 * Copies [skin] with cloned rest position arrays and re-wrapped offset cells.
 *
 * @param SkinBinding skin The skin to copy.
 * @return SkinBinding The copy.
 */
private fun copiedSkin(skin: SkinBinding): SkinBinding =
	SkinBinding(skin.influences.map { influence -> influence.copy(restPositions = influence.restPositions.copyOf(), offsetGrid = influence.offsetGrid?.withCellsRewrapped()) })