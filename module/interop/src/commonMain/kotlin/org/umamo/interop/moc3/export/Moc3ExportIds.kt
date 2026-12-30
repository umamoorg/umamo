package org.umamo.interop.moc3.export

import org.umamo.format.moc3.moc.Sections
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.writtenGlueIds
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartId

/**
 * Allocates the written id for each object, one namespace per MOC3 id table.
 *
 * MOC3 §5.4 stores every id in a fixed 64-byte record.  Ids that exceed that limit are truncated and
 * disambiguated.  All ids that already fit are claimed up front so truncation never renames them.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.4</a>
 */
internal class Moc3ExportIds(
	plan: Moc3IndexPlan,
	glues: List<Glue>,
	noticeSink: Moc3ExportNotices,
) {
	// MOC3 sections are separate id tables, so collisions only occur within each category.
	private val parameterSpace = Moc3IdSpace(ExportEntityCategory.Parameter, plan.parameters.map { parameter -> parameter.id.raw }, noticeSink)
	private val partSpace = Moc3IdSpace(ExportEntityCategory.Part, plan.parts.map { part -> part.id.raw }, noticeSink)
	private val deformerSpace = Moc3IdSpace(ExportEntityCategory.Deformer, plan.deformers.map { deformer -> deformer.id.raw }, noticeSink)
	private val drawableSpace = Moc3IdSpace(ExportEntityCategory.Drawable, plan.drawables.map { drawable -> drawable.id.raw }, noticeSink)

	// Settle derived glue names up front so they participate in initial claiming.
	private val glueModelIds = writtenGlueIds(glues)
	private val glueSpace = Moc3IdSpace(ExportEntityCategory.Glue, glueModelIds, noticeSink)

	/**
	 * The id a parameter is written under.
	 *
	 * @param ParameterId id The parameter's model id.
	 * @return String The id to write.
	 */
	fun parameterId(id: ParameterId): String = parameterSpace.writtenId(id.raw)

	/**
	 * The id a part is written under.
	 *
	 * @param PartId id The part's model id.
	 * @return String The id to write.
	 */
	fun partId(id: PartId): String = partSpace.writtenId(id.raw)

	/**
	 * The id a deformer is written under.
	 *
	 * @param DeformerId id The deformer's model id.
	 * @return String The id to write.
	 */
	fun deformerId(id: DeformerId): String = deformerSpace.writtenId(id.raw)

	/**
	 * The id a drawable is written under.
	 *
	 * @param DrawableId id The drawable's model id.
	 * @return String The id to write.
	 */
	fun drawableId(id: DrawableId): String = drawableSpace.writtenId(id.raw)

	/**
	 * Returns the glue name at [glueIndex] before truncation, for use in notices.
	 *
	 * @param Int glueIndex The glue's index in the exported model's glue list.
	 * @return String The glue's model name.
	 */
	fun glueModelId(glueIndex: Int): String = glueModelIds[glueIndex]

	/**
	 * Returns the written id for the glue at [glueIndex].
	 *
	 * Indexed by position because glues carry no typed id in the runtime model.
	 *
	 * @param Int glueIndex The glue's index in the exported model's glue list.
	 * @return String The id to write.
	 */
	fun glueId(glueIndex: Int): String = glueSpace.writtenId(glueModelIds[glueIndex])

	/**
	 * Freezes the mapping of model ids to written ids for sidecar generation.
	 *
	 * Call after lowering completes so the snapshot matches the records actually written.
	 *
	 * @return Moc3WrittenIds The model-id to written-id mapping per space.
	 */
	fun writtenIds(): Moc3WrittenIds =
		Moc3WrittenIds(
			parameters = parameterSpace.writtenIds(),
			parts = partSpace.writtenIds(),
			deformers = deformerSpace.writtenIds(),
			drawables = drawableSpace.writtenIds(),
		)
}

/**
 * Maps model ids to the ids actually written into the MOC3, for sidecar files such as `cdi3.json`.
 *
 * Unwritten ids map to themselves; call [wrotePart] or [wroteDrawable] to test presence.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.4</a>
 */
class Moc3WrittenIds internal constructor(
	private val parameters: Map<String, String>,
	private val parts: Map<String, String>,
	private val deformers: Map<String, String>,
	private val drawables: Map<String, String>,
) {
	/**
	 * Returns whether the moc contains a record for [id].
	 *
	 * @param PartId id The part's model id.
	 * @return Boolean True when the export wrote it.
	 */
	fun wrotePart(id: PartId): Boolean = id.raw in parts

	/**
	 * Returns whether the moc contains a record for [id].
	 *
	 * Dropped drawables do not claim their ids, so another truncated id may reuse that string.
	 *
	 * @param DrawableId id The drawable's model id.
	 * @return Boolean True when the export wrote it.
	 */
	fun wroteDrawable(id: DrawableId): Boolean = id.raw in drawables

	/**
	 * The id [id] was written under.
	 *
	 * @param ParameterId id The parameter's model id.
	 * @return String The written id.
	 */
	fun parameterId(id: ParameterId): String = parameters[id.raw] ?: id.raw

	/**
	 * Returns every written parameter id present in the moc.
	 *
	 * @return Set<String> The written parameter ids.
	 */
	fun writtenParameterIds(): Set<String> = parameters.values.toSet()

	/**
	 * The id [id] was written under.
	 *
	 * @param PartId id The part's model id.
	 * @return String The written id.
	 */
	fun partId(id: PartId): String = parts[id.raw] ?: id.raw

	/**
	 * Returns every written part id present in the moc.
	 *
	 * @return Set<String> The written part ids.
	 */
	fun writtenPartIds(): Set<String> = parts.values.toSet()

	/**
	 * The id [id] was written under.
	 *
	 * @param DeformerId id The deformer's model id.
	 * @return String The written id.
	 */
	fun deformerId(id: DeformerId): String = deformers[id.raw] ?: id.raw

	/**
	 * The id [id] was written under.
	 *
	 * @param DrawableId id The drawable's model id.
	 * @return String The written id.
	 */
	fun drawableId(id: DrawableId): String = drawables[id.raw] ?: id.raw
}

/**
 * Tracks claimed names and assigned written ids for a single MOC3 id table.
 *
 * @param List<String> modelIds Every id in this space; those that fit are claimed up front.
 * @property ExportEntityCategory category   The entity category used in notices.
 * @property Moc3ExportNotices    noticeSink Sink for truncation notices.
 */
private class Moc3IdSpace(
	private val category: ExportEntityCategory,
	modelIds: List<String>,
	private val noticeSink: Moc3ExportNotices,
) {
	// Only claim ids that fit; over-long ids are never written under their original name.
	private val claimedIds: MutableSet<String> = modelIds.filterTo(HashSet()) { modelId -> fitsIdRecord(modelId) }

	// Memoized so repeated lookups return the same written id without raising duplicate notices.
	private val writtenIdByModelId = HashMap<String, String>()

	/**
	 * The id [modelId] is written under, shortened and disambiguated if it cannot be written as-is.
	 *
	 * @param String modelId The id the model carries.
	 * @return String The id to write.
	 */
	fun writtenId(modelId: String): String = writtenIdByModelId.getOrPut(modelId) { claim(modelId) }

	/**
	 * A snapshot of what this space has written so far.
	 *
	 * @return Map<String, String> Model id → written id.
	 */
	fun writtenIds(): Map<String, String> = writtenIdByModelId.toMap()

	/**
	 * Resolves and claims the written form of [modelId], reporting whatever had to be cut.
	 *
	 * @param String modelId The id the model carries.
	 * @return String The id to write.
	 */
	private fun claim(modelId: String): String {
		if (fitsIdRecord(modelId)) {
			claimedIds.add(modelId)

			return modelId
		}

		val truncated = fittedToIdRecord(modelId)
		var written = truncated
		var disambiguator = 2

		// Fit the suffix inside the record limit so disambiguation cannot overflow.
		while (!claimedIds.add(written)) {
			written = fittedToIdRecord(modelId, "-$disambiguator")
			disambiguator++
		}

		noticeSink.unsupported(
			category,
			modelId,
			if (written == truncated) {
				ExportNoticeReason.IdTruncated(Sections.ID_STRIDE, written)
			} else {
				ExportNoticeReason.IdTruncatedAndDisambiguated(Sections.ID_STRIDE, written)
			},
		)

		return written
	}
}

/**
 * Whether [id] can be written into a moc id record as-is.
 *
 * @param String id The id to measure.
 * @return Boolean True when its UTF-8 form leaves room for the terminator.
 */
private fun fitsIdRecord(id: String): Boolean = id.encodeToByteArray().size < Sections.ID_STRIDE

/**
 * The longest leading run of [id] that fits a moc id record with [suffix] appended.
 *
 * @param String id     The id to shorten.
 * @param String suffix A disambiguating suffix to keep room for; empty for a plain truncation.
 * @return String The shortened id, suffix included.
 */
private fun fittedToIdRecord(
	id: String,
	suffix: String = "",
): String {
	val suffixBytes = suffix.encodeToByteArray().size
	// Trim by character so UTF-8 sequences stay intact.
	var fitted = id

	while (fitted.isNotEmpty() && fitted.encodeToByteArray().size + suffixBytes >= Sections.ID_STRIDE) {
		fitted = fitted.dropLast(1)
	}

	// Avoid leaving a dangling high surrogate from a split surrogate pair.
	if (fitted.isNotEmpty() && fitted.last().isHighSurrogate()) {
		fitted = fitted.dropLast(1)
	}

	return fitted + suffix
}