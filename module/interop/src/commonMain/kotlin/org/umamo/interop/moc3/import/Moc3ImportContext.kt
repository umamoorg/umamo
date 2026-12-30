package org.umamo.interop.moc3.import

import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.json.Cdi3Json
import org.umamo.format.moc3.moc.CanvasInfo
import org.umamo.format.moc3.model.BlendShapeTarget
import org.umamo.format.moc3.model.KeyformBinding
import org.umamo.format.moc3.model.Offscreen
import org.umamo.format.moc3.model.Rgb
import org.umamo.format.moc3.model.RotationDeformer
import org.umamo.format.moc3.model.WarpDeformer
import org.umamo.interop.moc3.MocCanvasMapping
import org.umamo.interop.moc3.PointSpace
import org.umamo.interop.moc3.convertDeltasToRuntime
import org.umamo.interop.moc3.convertPointsToRuntime
import org.umamo.interop.moc3.rotationAncestorFlags
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartId
import org.umamo.format.moc3.model.BlendShape as MocBlendShape

/**
 * Immutable state derived from a [MocDocument] and optional [Cdi3Json] for all import producers.
 *
 * Holds the file-index-to-runtime-id tables, canvas mapping, and blend-record index shared across
 * multiple producers so they agree on ids and coordinate conversions.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
internal class Moc3ImportContext(
	val mocDocument: MocDocument,
	val displayInfo: Cdi3Json?,
) {
	/**
	 * The document's canvas record, or null when absent.
	 *
	 * MOC3 §5.3 CanvasInfo defines the Y-down affine canvasX = originX + ppu * modelX,
	 * canvasY = originY + ppu * modelY.  A missing canvas falls back to the identity mapping.
	 */
	val canvas: CanvasInfo? = mocDocument.canvas

	/** The canvas origin's x in canvas space. */
	val canvasOriginX: Float = canvas?.originX ?: 0f

	/** The canvas origin's y in canvas space, before the negation into world space. */
	val canvasOriginY: Float = canvas?.originY ?: 0f

	/** The px↔model mapping every geometry conversion goes through. */
	val canvasMapping: MocCanvasMapping = MocCanvasMapping(canvas?.pixelsPerUnit ?: 1f, canvasOriginX, canvasOriginY)

	/** cdi3 parameter id → display label, for the parameters that have one. */
	val parameterNameById: Map<String, String> = displayLabelsOf(displayInfo?.parameters?.map { entry -> entry.id to entry.name })

	/** cdi3 part id → display label, for the parts that have one. */
	val partNameById: Map<String, String> = displayLabelsOf(displayInfo?.parts?.map { entry -> entry.id to entry.name })

	/** cdi3 art-mesh id → display label, from the cdi3's ArtMeshes, since a moc alone cannot carry these. */
	val drawableNameById: Map<String, String> = displayLabelsOf(displayInfo?.artMeshes?.map { entry -> entry.id to entry.name })

	/**
	 * Parameter file index to deduplicated runtime id.
	 *
	 * MOC3 allows blank or duplicate id strings because cross-references use file indices.  The first
	 * claimant keeps the file id and later duplicates receive synthesized ids.
	 */
	val parameterIds: List<ParameterId> =
		distinctIdsOf(mocDocument.parameters.map { parameter -> parameter.id }, "Parameter").map(::ParameterId)

	/** Part file index → runtime id, with blank and duplicate slots synthesized. */
	val partIds: List<PartId> =
		distinctIdsOf(mocDocument.parts.map { part -> part.id }, "Part").map(::PartId)

	/** Drawable file index → runtime id, with blank and duplicate slots synthesized. */
	val drawableIdsByFileIndex: List<DrawableId> =
		distinctIdsOf(mocDocument.artMeshes.map { artMesh -> artMesh.id }, "ArtMesh").map(::DrawableId)

	/**
	 * Deformer file index to deduplicated runtime id.
	 *
	 * MOC3 §5.6 s11 carries authored deformer ids; blank or duplicate slots receive synthesized ids.
	 */
	val deformerIds: List<DeformerId> =
		distinctIdsOf(mocDocument.deformers.map { deformer -> deformer.id }, "Deformer").map(::DeformerId)

	/** Per deformer file index, whether a rotation ancestor already applied the px→model factor. */
	val hasRotationAncestor: BooleanArray =
		rotationAncestorFlags(
			mocDocument.deformers.size,
			{ index -> mocDocument.deformers[index].parentDeformerIndex },
			{ index -> mocDocument.deformers[index] is RotationDeformer },
		)

	/**
	 * Blend records (MOC3 v4+ §5.6) grouped by target kind and target file index.
	 *
	 * Keyed by both kind and index because `targetIndex` indexes deformers for WARP/ROTATION,
	 * drawables for ART_MESH, and parts for PART.
	 */
	val blendRecordsByTarget: Map<Pair<BlendShapeTarget, Int>, List<MocBlendShape>> =
		mocDocument.blendShapes.groupBy { record -> record.target to record.targetIndex }

	// Keyed by deduplicated id so duplicate raw parameter ids keep distinct default values.
	private val defaultValueById: Map<ParameterId, Float> =
		parameterIds.withIndex().associate { (parameterIndex, parameterId) ->
			parameterId to mocDocument.parameters[parameterIndex].defaultValue
		}

	/**
	 * The default value of the parameter at [parameterIndex], as a keyform axis names it.
	 *
	 * @param Int parameterIndex The parameter's file index.
	 * @return Float The default, or 0 when the index names nothing.
	 */
	fun defaultValueAt(parameterIndex: Int): Float = mocDocument.parameters.getOrNull(parameterIndex)?.defaultValue ?: 0f

	/**
	 * The default value of [parameterId], as a blend record's driving parameter names it.
	 *
	 * @param ParameterId parameterId The parameter's runtime id.
	 * @return Float The default, or 0 when the id names nothing.
	 */
	fun defaultValueOf(parameterId: ParameterId): Float = defaultValueById[parameterId] ?: 0f

	/**
	 * Offscreen records keyed by owner part file index (MOC3 v6 §5.6 s155).
	 *
	 * Keyed by index because part ids are not guaranteed unique.
	 */
	val offscreenByPartIndex: Map<Int, Offscreen> =
		mocDocument.offscreens
			.filter { offscreen -> offscreen.ownerPartIndex in mocDocument.parts.indices }
			.associateBy { offscreen -> offscreen.ownerPartIndex }

	/**
	 * Resolves the keyform binding for [bindingIndex], or null when the document carries none.
	 *
	 * @param Int bindingIndex A `keyformBindingIndex` from a moc object.
	 * @return KeyformBinding? The binding (a static object resolves to a zero-axis binding).
	 */
	fun bindingOf(bindingIndex: Int): KeyformBinding? = mocDocument.keyformBinding(bindingIndex)

	/**
	 * Returns the stored coordinate space for children of [parentDeformerIndex].
	 *
	 * Unresolvable indices normalize to [PointSpace.ModelRoot], matching [deformerIds].
	 *
	 * @param Int parentDeformerIndex The owning object's parent deformer index (-1 at the root).
	 * @return PointSpace The stored point space.
	 */
	fun pointSpaceOf(parentDeformerIndex: Int): PointSpace =
		when (mocDocument.deformers.getOrNull(parentDeformerIndex)) {
			is WarpDeformer -> PointSpace.WarpLattice
			is RotationDeformer -> PointSpace.RotationLocal
			null -> PointSpace.ModelRoot
		}

	/**
	 * Converts interleaved x,y [points] from [space] to runtime coordinates.
	 *
	 * Only [PointSpace.ModelRoot] maps through CanvasInfo; warp-lattice and rotation-local values
	 * pass through unchanged.
	 *
	 * @param PointSpace space  The stored space (from [pointSpaceOf]).
	 * @param FloatArray points Interleaved x,y positions as stored in the moc.
	 * @return FloatArray The converted positions as a fresh array.
	 */
	fun convertPoints(
		space: PointSpace,
		points: FloatArray,
	): FloatArray = convertPointsToRuntime(space, points, canvasMapping)

	/**
	 * Converts interleaved x,y [deltas] from [space] to runtime coordinates.
	 *
	 * Root-space deltas scale by ppu without adding the canvas origin; other spaces pass through.
	 *
	 * @param PointSpace space  The stored space (from [pointSpaceOf]).
	 * @param FloatArray deltas Interleaved x,y deltas as stored in the moc.
	 * @return FloatArray The converted deltas as a fresh array.
	 */
	fun convertDeltas(
		space: PointSpace,
		deltas: FloatArray,
	): FloatArray = convertDeltasToRuntime(space, deltas, canvasMapping)
}

/**
 * Converts a decoded MOC3 [Rgb] row to a runtime [ColorRgb], or null when absent.
 *
 * @param Rgb? color The decoded color row (MOC3 color tables 108-113), or null when absent.
 * @return ColorRgb? The runtime color, or null so the caller can supply its channel identity.
 */
internal fun colorRgbOf(color: Rgb?): ColorRgb? = color?.let { ColorRgb(it.r, it.g, it.b) }

/**
 * Maps a section's file ids onto distinct runtime ids in file order.
 *
 * The first occurrence of a non-empty id is kept; blanks and duplicates receive synthesized ids.
 * Existing file ids are claimed up front so synthesized ids never collide with them.
 *
 * @param List<String> fileIds        The section's ids in file order.
 * @param String       fallbackPrefix The stem for synthesized ids ("Deformer", "Part", ...).
 * @return List<String> One distinct id per file index.
 */
private fun distinctIdsOf(
	fileIds: List<String>,
	fallbackPrefix: String,
): List<String> {
	val claimedIds = fileIds.filterTo(HashSet()) { fileId -> fileId.isNotEmpty() }
	val usedIds = HashSet<String>()

	return fileIds.mapIndexed { fileIndex, fileId ->
		if (fileId.isNotEmpty() && usedIds.add(fileId)) {
			fileId
		} else {
			synthesizedId(fallbackPrefix, fileIndex, claimedIds)
		}
	}
}

/**
 * Synthesizes an id for a slot the file leaves blank (or duplicates).
 *
 * The result joins [claimedIds], so it collides neither with an id the file already uses nor with
 * another synthesized one.
 *
 * @param String     fallbackPrefix The stem to build from.
 * @param Int        fileIndex      The record's file index.
 * @param MutableSet claimedIds     Every id already spoken for; the returned id is added to it.
 * @return String The synthesized id.
 */
private fun synthesizedId(
	fallbackPrefix: String,
	fileIndex: Int,
	claimedIds: MutableSet<String>,
): String {
	var candidate = "$fallbackPrefix$fileIndex"
	var disambiguator = 2

	while (!claimedIds.add(candidate)) {
		candidate = "$fallbackPrefix$fileIndex-$disambiguator"
		disambiguator++
	}

	return candidate
}

/**
 * Builds an id-to-display-label map from cdi3 entries, omitting blank labels.
 *
 * Blank labels are omitted so callers fall back to the object id.
 *
 * @param List<Pair<String, String>>? entries Each entry's id and label, or null when absent.
 * @return Map<String, String> The non-blank labels by id.
 */
internal fun displayLabelsOf(entries: List<Pair<String, String>>?): Map<String, String> =
	entries.orEmpty().filter { (_, label) -> label.isNotBlank() }.toMap()