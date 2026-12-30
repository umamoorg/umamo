package org.umamo.interop.cmo3.export

import org.umamo.format.cmo3.Cmo3Model
import org.umamo.format.cmo3.edit
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CTextureManager
import org.umamo.format.cmo3.model.identity.Id
import org.umamo.format.raster.RasterImage
import org.umamo.interop.DeformerField
import org.umamo.interop.DrawableField
import org.umamo.interop.EntityDiff
import org.umamo.interop.ExportFormat
import org.umamo.interop.ExportReport
import org.umamo.interop.GlueDiff
import org.umamo.interop.GlueField
import org.umamo.interop.ParameterField
import org.umamo.interop.ParameterGroupField
import org.umamo.interop.PartField
import org.umamo.interop.PuppetDiff
import org.umamo.interop.cmo3.Cmo3TextureFrames
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.defaultFormsDroppedNotice
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.sameCanvasMesh
import org.umamo.interop.skinning.LoweredSkins
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.lowerSkins
import org.umamo.runtime.eval.defaultValueLookup
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel

/**
 * State-based reconcile that lowers an edited [PuppetModel] onto a freshly read or synthesized CMO3 graph.
 *
 * [apply] re-imports the target graph as a baseline, diffs [edited] against it, and patches only changed
 * elements.  Unedited models leave `main.xml` byte-for-byte unchanged on re-write.  Skinned drawables are
 * lowered into glued segment chains first (docs/format/CMO3.md §3 Skinning Chains).
 *
 * The target graph is mutated in place without rollback, so callers must pass a dedicated graph read
 * from a retained archive or freshly synthesized.
 */
object Cmo3Export {
	/** Every field of a synthesized drawable, so its shell is populated through the Changed path. */
	private val ALL_DRAWABLE_FIELDS =
		setOf(
			DrawableField.NAME,
			DrawableField.PARENT_DEFORMER,
			DrawableField.BLEND_MODE,
			DrawableField.ALPHA_BLEND_MODE,
			DrawableField.MASKED_BY,
			DrawableField.INVERT_MASK,
			DrawableField.CULLING,
			DrawableField.VISIBLE,
			DrawableField.SELECTABLE,
			DrawableField.MESH_TOPOLOGY,
			DrawableField.GEOMETRY,
			DrawableField.CHANNELS,
			DrawableField.STATICS,
			DrawableField.BLEND_SHAPES,
			DrawableField.SKIN,
		)

	/** Every field of a synthesized part. */
	private val ALL_PART_FIELDS = PartField.entries.toSet()

	/** Every warp field except KIND (fixed at synthesis) and the rotation-only BASE_ANGLE, LENGTH, and ENVELOPE. */
	private val ALL_WARP_FIELDS =
		buildSet {
			addAll(DeformerField.entries.toSet())
			remove(DeformerField.KIND)
			remove(DeformerField.BASE_ANGLE)
			remove(DeformerField.LENGTH)
			remove(DeformerField.ENVELOPE)
		}

	/** Every rotation field except KIND (fixed at synthesis) and the warp-only lattice pair, depth, and default form. */
	private val ALL_ROTATION_FIELDS =
		buildSet {
			addAll(DeformerField.entries.toSet())
			remove(DeformerField.KIND)
			remove(DeformerField.LATTICE)
			remove(DeformerField.QUAD_TRANSFORM)
			remove(DeformerField.DEPTH)
			remove(DeformerField.DEFAULT_FORM)
		}

	/** Every field of a synthesized glue. */
	private val ALL_GLUE_FIELDS = GlueField.entries.toSet()

	/**
	 * Reconciles [edited] onto [target]'s graph in place and returns the advisory report.
	 *
	 * The fresh-graph synthesis path reuses this same reconcile over a blank target graph, whose
	 * empty baseline lowers everything as created.
	 *
	 * @param PuppetModel  edited                  The session's current model (EditorSession.model.value - NOT the
	 *                                             document's original import, which edits never update), with its skins.
	 * @param Cmo3Model    target                  The model whose graph and archive receive the edits, mutated in place
	 *                                             and left half-reconciled when a pass fails - a fresh read of a
	 *                                             retained archive or a synthesized graph, never a model something
	 *                                             else reads.
	 * @param Map          drawableTextureBindings Per-drawable-id texture webs for created drawables
	 *                                             without a texture source; empty for CMO3-origin exports.  A skinned
	 *                                             drawable's is the web of every mesh it is written as.
	 * @param List         recomposedPages         The pages a repack composed for the edited model's packing,
	 *                                             in the edited model's page order; empty when the session did not
	 *                                             repack, which leaves the graph and archive untouched.
	 * @param Function     tileRasters             The document's own pixels for a tile, or null when it holds none;
	 *                                             a reloaded or added tile with a raster writes its real layer into the
	 *                                             retained graph, and one without declines the atlas-web reconcile.
	 * @param Long         nowMillis               The timestamp a layer minted into the retained graph records.
	 * @param RasterImage  modelThumbnail          The model's rest-pose thumbnail the three model icons take on
	 *                                             an edited export, or null to leave the icons the graph has.
	 * @param StoredChains storedChains            The file the session's skins were merged from when it is not
	 *                                             [target]'s own graph: a MOC3's, written onto a fresh graph.  Its segments,
	 *                                             glue, and parts come back under the ids the file had.  Null when the
	 *                                             skins were merged from the graph itself, or from no file.
	 * @return ExportReport The notices for everything not (yet) lowered.
	 */
	fun apply(
		edited: PuppetModel,
		target: Cmo3Model,
		drawableTextureBindings: Map<String, Cmo3DrawableTextureBinding> = emptyMap(),
		recomposedPages: List<Cmo3PageImage> = emptyList(),
		tileRasters: (AtlasTileId) -> RasterImage? = { null },
		nowMillis: Long = 0L,
		modelThumbnail: RasterImage? = null,
		storedChains: StoredChains? = null,
	): ExportReport {
		val modelSource = target.root as? CModelSource ?: error("CMO3 model root is not a CModelSource")
		// The file is read with its chains merged only when the session holds a skin to write back onto them: the
		// merged puppet and its records say which of the file's objects each skin was lifted from.
		val imported = Cmo3Import.importModelSource(modelSource, liftSkinning = edited.drawables.any { drawable -> drawable.skin != null })
		val graphChains = imported.storedChains
		// Another file's chains are a bake's, whose copies of one vertex rest apart: a CMO3's rest at one place.
		// Whatever is made takes no id the graph holds, or the diff below would set it against the graph's object.
		val lowered = lowerSkins(edited, graphChains ?: storedChains?.withSegmentsOnTheMergedMesh(), target = imported.stored)
		// Rename colliding chain objects in place so session additions diff as creations.
		renameChainObjects(modelSource, lowered)
		// Diff against the stored graph; chains from another file are treated as new.
		val baseline = if (graphChains != null) checkNotNull(lowered.stored).stored else imported.stored
		val written = lowered.puppet
		val diff = diffPuppetModels(baseline, written)
		val sessionNameById = edited.drawables.associate { drawable -> drawable.id to drawable.name }
		// Emit skin fidelity notices even on an empty diff, since weight reduction can match the stored file.
		val inexactSkins = lowered.notices(edited, partJoinsPieces = true, holdsLooseEdges = true)

		if (diff.isEmpty) {
			return ExportReport(ExportFormat.Cmo3, inexactSkins)
		}

		// Taken before any pass writes: a reload rewrite rebuilds a model image's cache, and every later
		// pass must still know which textures were the editor's reduced copies.  The chains' vertex ids and
		// stored texture coordinates are read from the graph now for the same reason.
		val textureFrames = Cmo3TextureFrames(modelSource)
		val notices = Cmo3ExportNotices()
		val graphAsRead = Cmo3GraphIndex(modelSource)
		val chainVertexIds = Cmo3ChainVertexIds.of(graphAsRead, edited, lowered.stored?.lifted, lowered.stored?.chains.orEmpty(), lowered)
		val chainStoredUvs = Cmo3ChainStoredUvs.of(graphAsRead, baseline, lowered)
		// A notice names what the session shows: the skinned drawable, and never a segment it is written as.
		val skinnedNameByMesh =
			buildMap {
				for (chain in lowered.chains) {
					val name = sessionNameById[chain.drawableId] ?: chain.drawableId.raw
					(chain.segmentIds + listOfNotNull(chain.originalId)).forEach { meshId -> put(meshId, name) }
				}
			}
		val context = Cmo3ExportContext(target, modelSource, target.edit(), baseline, written, textureFrames, tileRasters, nowMillis, chainVertexIds, chainStoredUvs, skinnedNameByMesh, weldKeptMeshIdsOf(edited, lowered, diff, modelSource))

		inexactSkins.forEach(notices::add)
		// Judged on the session and not on the diff: a lattice keyed away from its default form changes no default form.
		defaultFormsDroppedNotice(edited.deformers, edited.drawables, edited.defaultValueLookup())?.let(notices::add)

		// The atlas-web reconcile runs before the graph lowering so the stale-page notices know
		// whether the stored pages already show the new packing.  Strictly diff-gated by the CALLER:
		// an unedited document passes no pages, and the graph and archive are then never touched.
		val webResult = Cmo3AtlasWebLowering(context).reconcile(recomposedPages)

		// The model icons follow an edited export (the diff is non-empty here): the editor regenerates
		// them on its own saves, and a thumbnail of the rest pose is what it shows for the file.
		if (modelThumbnail != null) {
			(modelSource.textureManager as? CTextureManager)?.let { textureManager ->
				Cmo3RetainedIcons(context, Cmo3RetainedArchive(target, textureManager)).replaceModelIcons(modelSource, modelThumbnail)
			}
		}

		// A created drawable over art the reconcile minted binds through the binding it handed back;
		// a caller's own binding for the same drawable (the fresh-graph path) outranks it.
		val sessionBindings =
			if (webResult.mintedBindings.isEmpty()) {
				drawableTextureBindings
			} else {
				webResult.mintedBindings + drawableTextureBindings
			}
		val structure = lowerStructure(context, diff, notices, withChainMeshes(sessionBindings, lowered))
		val changedDeformPaths = lowerFields(context, promotedDiff(context, diff, structure), notices, webResult)

		if (webResult.pruneNeeded || structure.deletedAnything || changedDeformPaths) {
			context.editor.pruneUnreachableShared()
		}

		return notices.report()
	}

	/**
	 * Copies each skinned drawable's texture binding onto its lowered segment ids.
	 *
	 * @param Map          bindings Texture webs keyed by session drawable id.
	 * @param LoweredSkins lowered  Lowered skins.
	 * @return Map<String, Cmo3DrawableTextureBinding> Texture webs keyed by written drawable id.
	 */
	private fun withChainMeshes(bindings: Map<String, Cmo3DrawableTextureBinding>, lowered: LoweredSkins): Map<String, Cmo3DrawableTextureBinding> {
		if (lowered.chains.none { chain -> chain.drawableId.raw in bindings }) {
			return bindings
		}

		val written = HashMap(bindings)

		for (chain in lowered.chains) {
			val binding = bindings[chain.drawableId.raw] ?: continue

			for (segmentId in chain.segmentIds) {
				written[segmentId.raw] = binding
			}
		}

		return written
	}

	/**
	 * Returns mesh ids whose canvas geometry matches the lifted file so vertex positions keep their stored locations.
	 *
	 * @param PuppetModel  edited      Session model.
	 * @param LoweredSkins lowered     Lowered model.
	 * @param PuppetDiff   diff        Export diff.
	 * @param CModelSource modelSource Target graph before writes.
	 * @return Set<DrawableId> Segment ids (or the drawable id itself when unskinned).
	 */
	private fun weldKeptMeshIdsOf(edited: PuppetModel, lowered: LoweredSkins, diff: PuppetDiff, modelSource: CModelSource): Set<DrawableId> {
		// A session with no skin was compared with the file's meshes as stored, so nothing is lifted yet.  Taking the last skin
		// off deletes meshes and glue, so only an export that deletes both reads the file a second time to find it.
		val lostMeshesAndGlue = diff.drawables.any { drawable -> drawable is EntityDiff.Deleted } && diff.glues.any { glue -> glue is GlueDiff.Deleted }
		val lifted = lowered.stored?.lifted ?: if (lostMeshesAndGlue) Cmo3Import.fromModelSource(modelSource, liftSkinning = true) else return emptySet()
		val sessionDrawableById = edited.drawables.associateBy { drawable -> drawable.id }
		val segmentIdsByDrawable = lowered.chains.associate { chain -> chain.drawableId to chain.segmentIds }

		return buildSet {
			for (asLifted in lifted.drawables) {
				val inSession = sessionDrawableById[asLifted.id] ?: continue

				if ((inSession.skin != null || asLifted.skin != null) && sameCanvasMesh(asLifted.mesh, inSession.mesh)) {
					addAll(if (inSession.skin == null) listOf(asLifted.id) else segmentIdsByDrawable[asLifted.id].orEmpty())
				}
			}
		}
	}

	/**
	 * Gives the graph's own objects the ids a lowering renamed them to.
	 *
	 * @param CModelSource modelSource The graph's root.
	 * @param LoweredSkins lowered     What the lowering gave, with the ids it renamed.
	 */
	private fun renameChainObjects(modelSource: CModelSource, lowered: LoweredSkins) {
		if (lowered.renamedDrawableIds.isEmpty() && lowered.renamedPartIds.isEmpty()) {
			return
		}

		val index = Cmo3GraphIndex(modelSource)

		// CMO3: ACDrawableSource field id (CDrawableId) and CPartSource field id (CPartId).  The id object a source
		// holds is renamed where it stands, so whatever shares it follows.
		for ((storedId, writtenId) in lowered.renamedDrawableIds) {
			(index.drawableByIdStr[storedId.raw]?.id as? Id)?.idstr = writtenId.raw
		}

		for ((storedId, writtenId) in lowered.renamedPartIds) {
			(index.partByIdStr[storedId.raw]?.id as? Id)?.idstr = writtenId.raw
		}
	}

	/**
	 * What the structural pass did.
	 *
	 * @property Set     parameters      The parameters whose shells were synthesized.
	 * @property Set     parameterGroups The parameter groups whose shells were synthesized.
	 * @property Set     parts           The parts whose shells were synthesized.
	 * @property Set     deformers       The deformers whose shells were synthesized.
	 * @property Set     drawables       The drawables whose shells were synthesized.
	 * @property Set     glues           The glues whose shells were synthesized.
	 * @property Boolean deletedAnything True when a source was removed, so the shared pool needs its prune.
	 */
	private class StructuralOutcome(
		val parameters: Set<ParameterId>,
		val parameterGroups: Set<ParameterGroupId>,
		val parts: Set<PartId>,
		val deformers: Set<DeformerId>,
		val drawables: Set<DrawableId>,
		val glues: Set<GlueKey>,
		val deletedAnything: Boolean,
	)

	/**
	 * What names one glue in a diff: its two meshes, and its place among the glues between them.
	 *
	 * @property DrawableId meshA   The glue's first mesh.
	 * @property DrawableId meshB   The glue's second mesh.
	 * @property Int        ordinal The glue's index among the glues of that pair.
	 */
	private data class GlueKey(val meshA: DrawableId, val meshB: DrawableId, val ordinal: Int)

	/**
	 * Structural pass: creates identity shells for additions and removes deleted sources in dependency order.
	 *
	 * @param Cmo3ExportContext context  Export context.
	 * @param PuppetDiff        diff     Diff against baseline.
	 * @param Cmo3ExportNotices notices  Notice sink.
	 * @param Map               bindings Texture webs for created drawables.
	 * @return StructuralOutcome Synthesized ids and whether any source was deleted.
	 */
	private fun lowerStructure(
		context: Cmo3ExportContext,
		diff: PuppetDiff,
		notices: Cmo3ExportNotices,
		bindings: Map<String, Cmo3DrawableTextureBinding>,
	): StructuralOutcome {
		var deletedAnything = false
		var structural = Cmo3StructureLowering(context, Cmo3GraphIndex(context.modelSource), notices, bindings)

		/**
		 * Rolls the structural lowering onto a fresh index, carrying the deletion flag forward.
		 *
		 * @return Cmo3StructureLowering The replacement instance.
		 */
		fun refreshedStructural(): Cmo3StructureLowering {
			deletedAnything = deletedAnything || structural.deletedAnything

			return Cmo3StructureLowering(context, Cmo3GraphIndex(context.modelSource), notices, bindings)
		}

		val parameters =
			runStructuralPass(
				diff.parameters,
				synthesize = { id -> context.editedParameterById[id]?.let { parameter -> structural.synthesizeParameter(parameter) } ?: false },
				delete = { id -> structural.deleteParameter(id) },
			)
		val parameterGroups =
			runStructuralPass(
				diff.parameterGroups,
				synthesize = { id -> structural.synthesizeParameterGroup(id) },
				delete = { id -> structural.deleteParameterGroup(id) },
			)
		val parts =
			runStructuralPass(
				diff.parts,
				synthesize = { id -> context.editedPartById[id]?.let { part -> structural.synthesizePart(part) } ?: false },
				delete = { id -> structural.deletePart(id.raw) },
			)
		val deformers =
			runStructuralPass(
				diff.deformers,
				synthesize = { id -> context.editedDeformerById[id]?.let { deformer -> structural.synthesizeDeformer(deformer) } ?: false },
				delete = { id -> structural.deleteDeformer(id.raw) },
			)
		structural = refreshedStructural()
		val (deletedGlues, otherGlues) = diff.glues.partition { glueDiff -> glueDiff is GlueDiff.Deleted }
		runGlueStructuralPass(deletedGlues, synthesize = { false }, delete = { deleted -> structural.deleteGlue(deleted.meshA, deleted.meshB, deleted.ordinal) })
		val createdDrawables = diff.drawables.filterIsInstance<EntityDiff.Created<DrawableId>>().mapTo(HashSet()) { created -> created.id }
		// A drawable that samples through another one made by this export is made after it, so its shell finds
		// the texture web it shares: a cut mesh comes before its segments.
		val (throughCreated, standingAlone) = diff.drawables.partition { entry -> entry is EntityDiff.Created && context.editedDrawableById[entry.id]?.textureSourceId in createdDrawables }
		val drawables =
			runStructuralPass(
				standingAlone + throughCreated,
				synthesize = { id -> context.editedDrawableById[id]?.let { drawable -> structural.synthesizeDrawable(drawable) } ?: false },
				delete = { id -> structural.deleteDrawable(id) },
			)
		structural = refreshedStructural()
		val editedGluesByPair = context.edited.glues.groupBy { glue -> glue.meshA to glue.meshB }
		val glues =
			runGlueStructuralPass(
				otherGlues,
				synthesize = { created ->
					editedGluesByPair[created.meshA to created.meshB]?.getOrNull(created.ordinal)?.let { glue -> structural.synthesizeGlue(glue, created.ordinal) } ?: false
				},
				delete = { deleted -> structural.deleteGlue(deleted.meshA, deleted.meshB, deleted.ordinal) },
			)

		if (diff.parts.any { partDiff -> partDiff is EntityDiff.Deleted }) {
			refreshedStructural().fileUnlistedGlues()
		}

		deletedAnything = deletedAnything || structural.deletedAnything

		return StructuralOutcome(parameters, parameterGroups, parts, deformers, drawables, glues, deletedAnything)
	}

	/**
	 * Runs one category's structural pass: synthesizes a shell for each creation, removes the source of
	 * each deletion, and leaves a change to the field pass.
	 *
	 * @param List     diffs      The category's diffs.
	 * @param Function synthesize Synthesizes the shell of a created entity, true when it now exists.
	 * @param Function delete     Removes a deleted entity's source.
	 * @return Set The ids whose shells were synthesized.
	 */
	private fun <TId, TField> runStructuralPass(
		diffs: List<EntityDiff<TId, TField>>,
		synthesize: (TId) -> Boolean,
		delete: (TId) -> Unit,
	): Set<TId> {
		val synthesized = HashSet<TId>()

		for (entityDiff in diffs) {
			when (entityDiff) {
				is EntityDiff.Created -> {
					if (synthesize(entityDiff.id)) {
						synthesized.add(entityDiff.id)
					}
				}

				is EntityDiff.Deleted -> {
					delete(entityDiff.id)
				}

				is EntityDiff.Changed -> {}
			}
		}

		return synthesized
	}

	/**
	 * The glues' structural pass, [runStructuralPass] over the glue diff's own shape.
	 *
	 * @param List     diffs      The glue diffs.
	 * @param Function synthesize Synthesizes the shell of a created glue, true when it now exists.
	 * @param Function delete     Removes a deleted glue's source.
	 * @return Set The glues whose shells were synthesized.
	 */
	private fun runGlueStructuralPass(
		diffs: List<GlueDiff>,
		synthesize: (GlueDiff.Created) -> Boolean,
		delete: (GlueDiff.Deleted) -> Unit,
	): Set<GlueKey> {
		val synthesized = HashSet<GlueKey>()

		for (glueDiff in diffs) {
			when (glueDiff) {
				is GlueDiff.Created -> {
					if (synthesize(glueDiff)) {
						synthesized.add(GlueKey(glueDiff.meshA, glueDiff.meshB, glueDiff.ordinal))
					}
				}

				is GlueDiff.Deleted -> {
					delete(glueDiff)
				}

				is GlueDiff.Changed -> {}
			}
		}

		return synthesized
	}

	/**
	 * The diff the field pass runs on.  Deletions are done and leave it; a synthesized creation becomes
	 * Changed with every field, so its shell is populated by the ordinary field lowering (one tested
	 * path, no synthesis copy of it).
	 *
	 * @param Cmo3ExportContext context   The export's context.
	 * @param PuppetDiff        diff      The edited model's diff against the baseline.
	 * @param StructuralOutcome structure What the structural pass synthesized.
	 * @return PuppetDiff The diff for the field pass.
	 */
	private fun promotedDiff(context: Cmo3ExportContext, diff: PuppetDiff, structure: StructuralOutcome): PuppetDiff =
		PuppetDiff(
			parameters = promoteSynthesized(diff.parameters, structure.parameters) { setOf(ParameterField.NAME, ParameterField.RANGE, ParameterField.REPEAT, ParameterField.NOTE) },
			parameterGroups =
				promoteSynthesized(diff.parameterGroups, structure.parameterGroups) {
					setOf(ParameterGroupField.NAME, ParameterGroupField.INITIALLY_OPEN, ParameterGroupField.CHILDREN)
				},
			parts = promoteSynthesized(diff.parts, structure.parts) { ALL_PART_FIELDS },
			deformers =
				promoteSynthesized(diff.deformers, structure.deformers) { id ->
					if (context.editedDeformerById[id] is Deformer.Warp) ALL_WARP_FIELDS else ALL_ROTATION_FIELDS
				},
			drawables = promoteSynthesized(diff.drawables, structure.drawables) { ALL_DRAWABLE_FIELDS }.map { entityDiff -> withTradedVerticesRedrawn(context, entityDiff) },
			glues = promoteSynthesizedGlues(diff.glues, structure.glues),
			// Tiles have no structural pass: art arrives and leaves with an import, never with a pack,
			// so a created or deleted tile forwards as-is and takes its notice in the lowering.
			atlasTiles = diff.atlasTiles,
			document = diff.document,
		)

	/**
	 * Promotes a renumbered chain segment's position/UV diff to a full topology rebuild so stored chain UVs
	 * are preserved ([Cmo3ChainStoredUvs]).
	 *
	 * @param Cmo3ExportContext                     context    Export context.
	 * @param EntityDiff<DrawableId, DrawableField> entityDiff Drawable diff.
	 * @return EntityDiff<DrawableId, DrawableField> Adjusted drawable diff.
	 */
	private fun withTradedVerticesRedrawn(context: Cmo3ExportContext, entityDiff: EntityDiff<DrawableId, DrawableField>): EntityDiff<DrawableId, DrawableField> {
		val movesVertices = entityDiff is EntityDiff.Changed && (DrawableField.MESH_POSITIONS in entityDiff.fields || DrawableField.MESH_UVS in entityDiff.fields)

		if (!movesVertices || entityDiff.id !in context.chainVertexIds.renumbered) {
			return entityDiff
		}

		return EntityDiff.Changed(
			entityDiff.id,
			buildSet {
				addAll(entityDiff.fields)
				remove(DrawableField.MESH_POSITIONS)
				remove(DrawableField.MESH_UVS)
				add(DrawableField.MESH_TOPOLOGY)
			},
		)
	}

	/**
	 * One category's diffs for the field pass: a synthesized creation as a change of [fieldsOf] its id,
	 * no deletion, and everything else as it is.  A creation whose synthesis failed stays Created, which
	 * the field pass skips.
	 *
	 * @param List     diffs       The category's diffs.
	 * @param Set      synthesized The ids whose shells were synthesized.
	 * @param Function fieldsOf    The fields a synthesized entity's shell is populated through.
	 * @return List The diffs for the field pass.
	 */
	private fun <TId, TField> promoteSynthesized(
		diffs: List<EntityDiff<TId, TField>>,
		synthesized: Set<TId>,
		fieldsOf: (TId) -> Set<TField>,
	): List<EntityDiff<TId, TField>> =
		diffs.mapNotNull { entityDiff ->
			when {
				entityDiff is EntityDiff.Created && entityDiff.id in synthesized -> {
					EntityDiff.Changed(entityDiff.id, fieldsOf(entityDiff.id))
				}

				entityDiff is EntityDiff.Deleted -> {
					null
				}

				else -> {
					entityDiff
				}
			}
		}

	/**
	 * The glue diffs for the field pass, [promoteSynthesized] over the glue diff's own shape.
	 *
	 * @param List diffs       The glue diffs.
	 * @param Set  synthesized The glues whose shells were synthesized.
	 * @return List The diffs for the field pass.
	 */
	private fun promoteSynthesizedGlues(diffs: List<GlueDiff>, synthesized: Set<GlueKey>): List<GlueDiff> =
		diffs.mapNotNull { glueDiff ->
			when {
				glueDiff is GlueDiff.Created && GlueKey(glueDiff.meshA, glueDiff.meshB, glueDiff.ordinal) in synthesized -> {
					GlueDiff.Changed(glueDiff.meshA, glueDiff.meshB, glueDiff.ordinal, ALL_GLUE_FIELDS)
				}

				glueDiff is GlueDiff.Deleted -> {
					null
				}

				else -> {
					glueDiff
				}
			}
		}

	/**
	 * Field pass: writes every diffed field over a fresh index reflecting structural changes.
	 *
	 * Assignments targeting elements or attributes absent from the source document must pair with
	 * editor ensure calls in generated-model order so the writer emits them.
	 *
	 * @param Cmo3ExportContext           context   Export context.
	 * @param PuppetDiff                  diff      Promoted diff.
	 * @param Cmo3ExportNotices           notices   Notice sink.
	 * @param Cmo3AtlasWebLowering.Result webResult Atlas-web reconcile result.
	 * @return Boolean True if any deform path changed and the shared pool needs pruning.
	 */
	private fun lowerFields(context: Cmo3ExportContext, diff: PuppetDiff, notices: Cmo3ExportNotices, webResult: Cmo3AtlasWebLowering.Result): Boolean {
		val index = Cmo3GraphIndex(context.modelSource)
		val keyforms = Cmo3KeyformLowering(context, index, notices)
		val deformPaths = Cmo3DeformPathLowering(context, index, notices)
		val topology = Cmo3MeshTopologyLowering(context, index, notices, deformPaths)
		val panelTree = Cmo3PanelTreeLowering(context, index, notices)
		val parameters = Cmo3ParameterLowering(context, index, notices, panelTree)
		parameters.lowerParameters(diff.parameters)
		parameters.lowerParameterGroups(diff.parameterGroups)
		Cmo3DeformerLowering(context, index, notices, keyforms).lowerDeformers(diff.deformers)
		Cmo3PartLowering(context, index, notices, keyforms, panelTree).lowerParts(diff.parts)
		val drawables = Cmo3DrawableLowering(context, index, notices, keyforms, topology)
		drawables.lowerDrawables(diff.drawables)
		drawables.flushWeldNotice()
		Cmo3GlueLowering(context, index, notices, keyforms, topology).lowerGlues(diff.glues)
		Cmo3AtlasTileLowering(context, index, notices, webResult.pagesRecomposed, webResult.reconciledTileIds).lowerAtlasTiles(diff.atlasTiles)
		Cmo3DocumentLowering(context, index, notices, panelTree, webResult.pagesRecomposed).lowerDocument(diff.document)

		return deformPaths.settle()
	}
}