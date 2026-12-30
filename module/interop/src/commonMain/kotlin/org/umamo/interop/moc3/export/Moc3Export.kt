package org.umamo.interop.moc3.export

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.moc.CanvasInfo
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.ExportReport
import org.umamo.interop.defaultFormsDroppedNotice
import org.umamo.interop.looseEdgesDroppedNotice
import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.interop.mocVersion
import org.umamo.interop.skinning.LoweredSkins
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.lowerSkins
import org.umamo.runtime.eval.defaultValueLookup
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/**
 * Lowers a [PuppetModel] into a [MocDocument] by full synthesis.
 *
 * Unlike CMO3 reconcile, MOC3 has no unmodeled XML payload to retain, so documents of any origin
 * lower through the same path.  Every geometry path relies on
 * `drawable.mesh.localPositions[i] + cell.positionDeltas[i]` being absolute in parent-deformer space.
 * Anything the target version cannot represent is reported as an [ExportNotice].  Skinned drawables
 * are lowered into glued segments via [lowerSkins] before indexing.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
object Moc3Export {
	/**
	 * The lowered document plus whatever the lowering could not express.
	 *
	 * @property MocDocument    document   The document to bake.
	 * @property ExportReport   report     The advisory findings; empty for a fully-lowered export.
	 * @property Moc3WrittenIds writtenIds What each object's id was written as, for the sidecars that
	 *                                     have to name the same objects (see [Moc3WrittenIds]).
	 * @property PuppetModel    puppet     The rig as written: stripped to the target version, each skin as
	 *                                     its segments, glue, and part.  A sidecar that lists the file's
	 *                                     objects is built from this one.
	 */
	class Lowered(
		val document: MocDocument,
		val report: ExportReport,
		val writtenIds: Moc3WrittenIds,
		val puppet: PuppetModel,
	)

	/**
	 * Lowers [puppet] into a [MocDocument] at [version], stripping unsupported features first.
	 *
	 * @param PuppetModel       puppet       The rig to export.
	 * @param MocVersion        version      Target moc version.
	 * @param Moc3ExportOptions options      Export inclusion options.
	 * @param StoredChains?     storedChains Source chains for preserving stored segment ids, or null.
	 * @return Lowered The lowered document and its notices.
	 */
	fun toMocDocument(
		puppet: PuppetModel,
		version: MocVersion = puppet.runtimeTarget.mocVersion(),
		options: Moc3ExportOptions = Moc3ExportOptions.Default,
		storedChains: StoredChains? = null,
	): Lowered {
		val noticeSink = Moc3ExportNotices()
		// The strip comes before the cut, so what it takes out is reported against the drawable the rigger
		// sees and is gone from every mesh the drawable is cut into.
		val downgraded = Moc3VersionDowngrade.strip(puppet, version)
		noticeSink.addStripNotices(downgraded.notices)
		val lowered = lowerSkins(downgraded.puppet, storedChains)
		lowered.notices(downgraded.puppet, partJoinsPieces = false, holdsLooseEdges = false).forEach(noticeSink::add)
		val eligibility = resolveExportEligibility(lowered.puppet, options)
		// MOC3 §5.7: a mesh is its triangles alone.
		val writtenDrawables = writtenDrawablesOf(downgraded.puppet, lowered, eligibility)
		looseEdgesDroppedNotice(writtenDrawables)?.let(noticeSink::add)
		defaultFormsDroppedNotice(downgraded.puppet.deformers, writtenDrawables, puppet.defaultValueLookup())?.let(noticeSink::add)
		// All producers read the stripped, lowered rig (identical to puppet when no strip/skin applies).
		val writtenPuppet = withoutGlueOfUnwrittenSegments(lowered, eligibility)
		val plan = Moc3IndexPlan.of(writtenPuppet, eligibility.drawables, eligibility.parts)
		val context = Moc3ExportContext(writtenPuppet, version, eligibility, plan, options)
		val pool = Moc3KeyformPool { parameterId -> plan.parameterIndex(parameterId) }
		// Built from the plan, so every id the file will contain is claimed before the first record is
		// written and an id too wide for the record can only be shortened INTO a free name.
		val ids = Moc3ExportIds(plan, writtenPuppet.glues, noticeSink)

		// Neither of these two interns: a parameter is an axis objects bind TO, and the render-order tree
		// addresses objects that already exist.
		val parameters = lowerParameters(context, ids)
		val renderOrderGroups = lowerRenderOrder(writtenPuppet, plan)

		// Binding numbering follows this call order; pinned by Moc3ExportBindingOrderTest.
		val loweredParts = lowerParts(context, pool, ids, noticeSink)
		val parts = loweredParts.records
		val deformers = lowerDeformers(context, pool, ids, noticeSink)
		val artMeshes = lowerArtMeshes(context, pool, ids, noticeSink)
		val glues = lowerGlues(writtenPuppet, context, pool, ids, noticeSink)

		// LAST, so drop notices trail the per-object findings rather than leading them.  The eligibility
		// pass runs first, but a rigger reads its findings better after the rest.
		noticeSink.reportDroppedDrawables(withoutCutMeshesOfWrittenChains(eligibility, lowered))

		val document =
			MocDocument(
				version = version,
				canvas =
					CanvasInfo(
						pixelsPerUnit = context.pixelsPerUnit,
						// MOC3 §5.3 CanvasInfo originX / originY: read off the same mapping every converted
						// position went through, so the record and the geometry share one origin.
						originX = context.canvas.originX,
						originY = context.canvas.originY,
						width = writtenPuppet.canvasWidth,
						height = writtenPuppet.canvasHeight,
					),
				parameters = parameters,
				keyformBindings = pool.bindings().associateBy { binding -> binding.index },
				parts = parts,
				deformers = deformers,
				artMeshes = artMeshes,
				glues = glues,
				renderOrderGroups = renderOrderGroups,
				offscreens =
					if (context.offscreensEnabled) {
						lowerOffscreens(writtenPuppet, plan, loweredParts.keyformsByPartId, context.colorsEnabled, noticeSink)
					} else {
						emptyList()
					},
				// Blend shapes arrived in Cubism 4.2; a lower target simply carries none.
				blendShapes =
					if (version.byteValue < 4) {
						emptyList()
					} else {
						lowerBlendShapes(
							plan.drawables,
							plan.deformers,
							plan.parts,
							plan.parameters,
							plan,
							context.canvas,
							{ parentId -> context.spaceOfParent(parentId) },
							{ rotation -> context.rotationScaleFactorFor(rotation) },
							context.colorsEnabled,
						)
					},
			)

		return Lowered(document, inSessionTerms(noticeSink.report(), lowered), ids.writtenIds(), writtenPuppet)
	}

	/**
	 * Removes internal glue between segments of the same skin when either segment is omitted from export.
	 *
	 * @param LoweredSkins          lowered     Lowered skins.
	 * @param Moc3ExportEligibility eligibility Export eligibility results.
	 * @return PuppetModel The filtered rig, or [lowered.puppet] if unchanged.
	 */
	private fun withoutGlueOfUnwrittenSegments(lowered: LoweredSkins, eligibility: Moc3ExportEligibility): PuppetModel {
		val writtenIds = eligibility.drawables.mapTo(HashSet()) { drawable -> drawable.id }
		val skinnedBySegment = HashMap<DrawableId, DrawableId>()

		for (chain in lowered.chains) {
			chain.segmentIds.forEach { segmentId -> skinnedBySegment[segmentId] = chain.drawableId }
		}

		val kept =
			lowered.puppet.glues.filterNot { glue ->
				val skinned = skinnedBySegment[glue.meshA]

				skinned != null && skinned == skinnedBySegment[glue.meshB] && (glue.meshA !in writtenIds || glue.meshB !in writtenIds)
			}

		return if (kept.size == lowered.puppet.glues.size) lowered.puppet else lowered.puppet.copy(glues = kept)
	}

	/**
	 * Returns session drawables included in the export, counting a skinned drawable if any segment is written.
	 *
	 * @param PuppetModel           session     Rig prior to skin lowering.
	 * @param LoweredSkins          lowered     Lowered skins.
	 * @param Moc3ExportEligibility eligibility Export eligibility results.
	 * @return List<Drawable> Written drawables in document order.
	 */
	private fun writtenDrawablesOf(session: PuppetModel, lowered: LoweredSkins, eligibility: Moc3ExportEligibility): List<Drawable> {
		val writtenIds = eligibility.drawables.mapTo(HashSet()) { drawable -> drawable.id }
		val writtenChains = lowered.chains.filter { chain -> chain.segmentIds.any { segmentId -> segmentId in writtenIds } }
		writtenChains.mapTo(writtenIds) { chain -> chain.drawableId }

		return session.drawables.filter { drawable -> drawable.id in writtenIds }
	}

	/**
	 * Drops omitted-hidden notices for original cut meshes whose lowered chain segments are exported.
	 *
	 * @param Moc3ExportEligibility eligibility Export eligibility results.
	 * @param LoweredSkins          lowered     Lowered skins.
	 * @return Map<DrawableId, ExportNoticeReason> Filtered omitted drawables and reasons.
	 */
	private fun withoutCutMeshesOfWrittenChains(eligibility: Moc3ExportEligibility, lowered: LoweredSkins): Map<DrawableId, ExportNoticeReason> {
		val writtenIds = eligibility.drawables.mapTo(HashSet()) { drawable -> drawable.id }
		val cutMeshes = lowered.chains.filter { chain -> chain.segmentIds.any { segmentId -> segmentId in writtenIds } }.mapNotNullTo(HashSet()) { chain -> chain.originalId }

		return eligibility.droppedDrawables.filterNot { (drawableId, reason) -> drawableId in cutMeshes && reason == ExportNoticeReason.HiddenDrawableOmittedByExportOption }
	}

	/**
	 * Remaps notices targeting lowered segment ids back to their owning skinned drawable id and deduplicates them.
	 *
	 * @param ExportReport report  Producer report.
	 * @param LoweredSkins lowered Lowered skins.
	 * @return ExportReport Remapped report.
	 */
	private fun inSessionTerms(report: ExportReport, lowered: LoweredSkins): ExportReport {
		if (lowered.chains.isEmpty()) {
			return report
		}

		val skinnedBySegment = HashMap<String, String>()

		for (chain in lowered.chains) {
			chain.segmentIds.forEach { segmentId -> skinnedBySegment[segmentId.raw] = chain.drawableId.raw }
		}

		val notices =
			report.notices.map { notice ->
				val skinnedId = (notice as? ExportNotice.UnsupportedChange)?.takeIf { finding -> finding.category == ExportEntityCategory.Drawable }?.subject?.let(skinnedBySegment::get)

				if (skinnedId == null) notice else notice.copy(subject = skinnedId)
			}

		return report.copy(notices = notices.distinct())
	}

	/**
	 * Lowers [puppet] and bakes it to `.moc3` bytes.
	 *
	 * @param PuppetModel       puppet       The rig to export.
	 * @param MocVersion        version      The moc version to target; the document's own runtime target by default.
	 * @param Moc3ExportOptions options      What the rigger chose to include; the default is the
	 *                                       options-less behavior.
	 * @param StoredChains?     storedChains The file [puppet]'s skins were merged from, or null; see [toMocDocument].
	 * @return Pair The bytes and the advisory report.
	 */
	fun write(
		puppet: PuppetModel,
		version: MocVersion = puppet.runtimeTarget.mocVersion(),
		options: Moc3ExportOptions = Moc3ExportOptions.Default,
		storedChains: StoredChains? = null,
	): Pair<ByteArray, ExportReport> {
		val lowered = toMocDocument(puppet, version, options, storedChains)

		return Moc3.write(lowered.document) to lowered.report
	}

	/**
	 * Returns the pixels-per-unit scale to bake for [puppet]: its recorded value, or the canvas width
	 * (defaulting to 1 if non-positive).
	 *
	 * `.cmo3` files store `CModelInfo.pixelsPerUnit = 1`, so baking without a recorded scale uses canvas
	 * width to match the official editor's default (21 of 25 corpus bakes).
	 *
	 * @param PuppetModel puppet The rig being exported.
	 * @return Float The bake scale.
	 */
	fun mocPixelsPerUnitFor(puppet: PuppetModel): Float {
		// Check null rather than magnitude because 1 is a valid explicit bake scale.
		puppet.pixelsPerUnit?.let { recorded -> return recorded }

		return puppet.canvasWidth.takeIf { width -> width > 0f } ?: 1f
	}
}