package org.umamo.interop.moc3.export

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.moc.CanvasInfo
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.ExportReport
import org.umamo.interop.looseEdgesDroppedNotice
import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.interop.mocVersion
import org.umamo.interop.skinning.LoweredSkins
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.lowerSkins
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/**
 * Lowers a [PuppetModel] into a [MocDocument] - the semantic half of writing a `.moc3` from a rig
 * that may never have been one.
 *
 * This is a FULL SYNTHESIS, deliberately unlike the CMO3 export's state-based reconcile.  That
 * reconcile exists to preserve unmodeled XML the writer does not understand; a MOC3 has no such
 * payload once every section index is modeled, so there is nothing to carry and a reference
 * container would only constrain the output.  A CMO3-origin or UMA-origin document
 * therefore exports exactly like a MOC3-origin one.
 *
 * THE LOAD-BEARING INVARIANT, which every geometry path here depends on:
 * `drawable.mesh.localPositions[i] + cell.positionDeltas[i]` is the drawable's ABSOLUTE position in its
 * parent-deformer space, for every document origin.  Every importer measures the deltas from a base in
 * that space, and `restMeshesToCanvasSpace` sets only the canvas mesh, so one lowering serves every
 * origin.
 *
 * An export ALWAYS writes: anything it cannot express becomes an [ExportNotice] rather than a silent
 * drop, and hidden objects are CARRIED with their flag clear unless [Moc3ExportOptions] says otherwise.
 *
 * A MOC3 holds no weights, so a drawable with bone weights is written as the Skinning command's bake holds
 * one: a segment mesh per deformer, welded by glue, in a part of their own ([lowerSkins]).  Every producer
 * works on that lowered rig, and the report still names the drawable the rigger sees.
 *
 * This object is only the orchestrator.  The work sits in per-concern producers beside it -
 * [resolveExportEligibility] for what gets written at all, then [lowerParameters], [lowerRenderOrder],
 * [lowerParts], [lowerDeformers], [lowerArtMeshes], [lowerGlues], [lowerOffscreens], and
 * [lowerBlendShapes] - over one immutable [Moc3ExportContext] and three collaborators each producer
 * takes explicitly: the [Moc3KeyformPool] it interns bindings into, the [Moc3ExportIds] it claims
 * written ids from, and the [Moc3ExportNotices] it reports through.  A producer's signature is
 * therefore the statement of what it can change.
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
	 *                                      have to name the same objects (see [Moc3WrittenIds]).
	 * @property PuppetModel    puppet     The rig as written: stripped to the target version, each skin as
	 *                                      its segments, glue, and part.  A sidecar that lists the file's
	 *                                      objects is built from this one.
	 */
	class Lowered(
		val document: MocDocument,
		val report: ExportReport,
		val writtenIds: Moc3WrittenIds,
		val puppet: PuppetModel,
	)

	/**
	 * Lowers [puppet] into a [MocDocument] at [version], stripping whatever that version cannot carry.
	 *
	 * The strip runs FIRST, on the model (see [Moc3VersionDowngrade]), so every producer works on a rig
	 * the target version can express completely - and the loss is reported against entities the rigger
	 * recognizes rather than against section indices.
	 *
	 * @param PuppetModel       puppet       The rig to export.
	 * @param MocVersion        version      The moc version to target; the document's own runtime target by default.
	 * @param Moc3ExportOptions options      What the rigger chose to include; the default is the
	 *   options-less behavior.
	 * @param StoredChains?     storedChains The file [puppet]'s skins were merged from, so each is written back
	 *   as the segments, glue, and part that file holds, under their ids; null writes each skin as the
	 *   Skinning command would.
	 * @return Lowered The document and its notices.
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
		looseEdgesDroppedNotice(writtenDrawablesOf(downgraded.puppet, lowered, eligibility))?.let(noticeSink::add)
		// Everything below works on the STRIPPED and LOWERED rig, never the parameter.  The two are the
		// same object whenever the target carries every feature the rig uses and the rig holds no skin,
		// which is most corpus exports - so reading the parameter by mistake is invisible on all of them.
		// Naming them apart is what makes the mistake say so.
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

		// The four producers below intern into the shared pool IN THIS ORDER, and that order is the
		// file's binding numbering.  Reordering them is semantically harmless - the numbering is a
		// permutation nothing downstream reads - but it is also the visible symptom of a producer moving
		// relative to a data dependency it has, which is not harmless.  Moc3ExportBindingOrderTest pins
		// it so that second thing cannot happen quietly.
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
	 * The lowered rig less the glue between two segments of one skin when either is left out.
	 *
	 * That glue is how the skinned drawable is written, and the document holds no such glue.  A drawable left out
	 * is reported as the drawable, so its glue goes with it and is not reported as a glue naming a mesh the file
	 * lacks.
	 *
	 * @param LoweredSkins          lowered     The rig's skins as they are written.
	 * @param Moc3ExportEligibility eligibility What the export writes and leaves out.
	 * @return PuppetModel The rig to write; the lowered rig itself when every such glue stays.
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
	 * The session's drawables that the file holds, a skinned one by any of its segments.
	 *
	 * @param PuppetModel           session     The rig before its skins were lowered.
	 * @param LoweredSkins          lowered     The rig's skins as they are written.
	 * @param Moc3ExportEligibility eligibility What the export writes and leaves out.
	 * @return List<Drawable> The drawables, in document order.
	 */
	private fun writtenDrawablesOf(session: PuppetModel, lowered: LoweredSkins, eligibility: Moc3ExportEligibility): List<Drawable> {
		val writtenIds = eligibility.drawables.mapTo(HashSet()) { drawable -> drawable.id }
		val writtenChains = lowered.chains.filter { chain -> chain.segmentIds.any { segmentId -> segmentId in writtenIds } }
		writtenChains.mapTo(writtenIds) { chain -> chain.drawableId }

		return session.drawables.filter { drawable -> drawable.id in writtenIds }
	}

	/**
	 * The dropped drawables with the reason to report for each, less the mesh a written chain was cut from.
	 *
	 * That mesh is hidden by construction and stands for the skinned drawable, which is written as its segments,
	 * so leaving it out as the hidden mesh it is says nothing about the drawable.
	 *
	 * @param Moc3ExportEligibility eligibility What the export writes and leaves out.
	 * @param LoweredSkins          lowered     The rig's skins as they are written.
	 * @return Map<DrawableId, ExportNoticeReason> Each omitted drawable to report, and why.
	 */
	private fun withoutCutMeshesOfWrittenChains(eligibility: Moc3ExportEligibility, lowered: LoweredSkins): Map<DrawableId, ExportNoticeReason> {
		val writtenIds = eligibility.drawables.mapTo(HashSet()) { drawable -> drawable.id }
		val cutMeshes = lowered.chains.filter { chain -> chain.segmentIds.any { segmentId -> segmentId in writtenIds } }.mapNotNullTo(HashSet()) { chain -> chain.originalId }

		return eligibility.droppedDrawables.filterNot { (drawableId, reason) -> drawableId in cutMeshes && reason == ExportNoticeReason.HiddenDrawableOmittedByExportOption }
	}

	/**
	 * A report with each finding about a segment said of the skinned drawable it is cut from, once.
	 *
	 * A segment's id is the file's, or one made for the export, and the rigger's document shows neither.
	 *
	 * @param ExportReport report  The report the producers gave.
	 * @param LoweredSkins lowered The rig's skins as they are written.
	 * @return ExportReport The report, in the document's own terms.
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
	 *   options-less behavior.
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
	 * The pixels-per-unit a bake of [puppet] should carry: the scale a MOC3-origin document's file already
	 * had, else the canvas WIDTH, the official editor's bake default (21 of the 25 corpus bakes use it
	 * exactly).  The export dialog seeds its scale field from this function, which is why it is public.
	 *
	 * A moc's canvas scale is a BAKE parameter, not a project property: every corpus `.cmo3` stores
	 * `CModelInfo.pixelsPerUnit = 1`, and writing that literal 1 would store the whole rig at PIXEL scale,
	 * which every runtime then draws hundreds of times too large.
	 *
	 * @param PuppetModel puppet The rig being exported.
	 * @return Float The canvas scale to write.
	 */
	fun mocPixelsPerUnitFor(puppet: PuppetModel): Float {
		// Told apart by NULL, never by magnitude: 1 is a legitimate bake scale, so a `> 1` test would
		// rescale a moc that baked at 1 by the canvas width.
		puppet.pixelsPerUnit?.let { recorded -> return recorded }

		return puppet.canvasWidth.takeIf { width -> width > 0f } ?: 1f
	}
}