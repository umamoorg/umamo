package org.umamo.interop.moc3.export

import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.partByDrawable

/**
 * Maximum vertices per art mesh: MOC3 §5.7 s79 ARTMESH_INDEX_DATA stores triangle indices as u16.
 */
internal const val MOC3_MAXIMUM_VERTEX_COUNT: Int = 65536

/**
 * Selects which rig objects are written by an export and records why the rest were omitted.
 *
 * @property List<Drawable>                      drawables        Surviving drawables in model order.
 * @property Set<PartId>                         parts            Surviving part ids.
 * @property Map<DrawableId, PartId?>            partByDrawable   Each drawable's owning part, or null when unparented.
 * @property Map<PartId, PartId>                 partParentById   Each part's parent part id.
 * @property Map<DrawableId, ExportNoticeReason> droppedDrawables Omitted drawables and their notice reasons.
 */
internal class Moc3ExportEligibility(
	val drawables: List<Drawable>,
	val parts: Set<PartId>,
	val partByDrawable: Map<DrawableId, PartId?>,
	val partParentById: Map<PartId, PartId>,
	val droppedDrawables: Map<DrawableId, ExportNoticeReason>,
)

/**
 * Determines which parts and drawables of [puppet] are eligible for export.
 *
 * Runs after version stripping and before index planning so dropped drawables do not shift indices.
 *
 * @param PuppetModel       puppet  The rig to export, already stripped to the target version.
 * @param Moc3ExportOptions options Inclusion options (defaults keep hidden objects and drop guides).
 * @return Moc3ExportEligibility The surviving objects and drop reasons.
 */
internal fun resolveExportEligibility(
	puppet: PuppetModel,
	options: Moc3ExportOptions = Moc3ExportOptions.Default,
): Moc3ExportEligibility {
	// Sketch parts are guide overlays; omit the whole subtree unless requested.
	val sketchParts =
		if (options.exportGuideImageParts) {
			emptySet()
		} else {
			partSubtree(puppet, puppet.parts.filter { part -> part.isSketch })
		}
	// Hidden parts cascade to their entire subtree.
	val hiddenParts =
		if (options.exportHiddenParts) {
			emptySet()
		} else {
			partSubtree(puppet, puppet.parts.filter { part -> !part.isVisible })
		}
	val exportableParts =
		puppet.parts.mapNotNullTo(LinkedHashSet()) { part ->
			part.id.takeIf { it !in sketchParts && it !in hiddenParts }
		}
	val partByDrawable = puppet.partByDrawable()
	val partParentById = HashMap<PartId, PartId>()

	for (part in puppet.parts) {
		for (child in part.children) {
			if (child is OrgChild.Part) {
				partParentById[child.id] = part.id
			}
		}
	}

	val dropped = LinkedHashMap<DrawableId, ExportNoticeReason>()

	// Check structural limits before visibility options so the mask exemption below cannot keep an invalid mesh.
	for (drawable in puppet.drawables) {
		val vertexCount = drawable.mesh?.vertexCount ?: 0

		if (partByDrawable[drawable.id] in sketchParts) {
			dropped[drawable.id] = ExportNoticeReason.SketchPartIsNotRuntimeContent
		} else if (drawable.mesh == null) {
			dropped[drawable.id] = ExportNoticeReason.DrawableHasNoMesh
		} else if (vertexCount > MOC3_MAXIMUM_VERTEX_COUNT) {
			dropped[drawable.id] = ExportNoticeReason.VertexCountExceedsIndexWidth(vertexCount, MOC3_MAXIMUM_VERTEX_COUNT)
		} else if (partByDrawable[drawable.id] in hiddenParts) {
			dropped[drawable.id] = ExportNoticeReason.HiddenPartOmittedByExportOption
		} else if (!options.exportHiddenDrawables && !drawable.isVisible) {
			dropped[drawable.id] = ExportNoticeReason.HiddenDrawableOmittedByExportOption
		}
	}

	// Keep hidden drawables that serve as masks for surviving drawables.  Hidden-part drops are not
	// exempted because their part record is absent; those mask references are filtered during lowering.
	if (dropped.isNotEmpty()) {
		val masksOfSurvivors = LinkedHashSet<DrawableId>()

		for (drawable in puppet.drawables) {
			if (drawable.id !in dropped) {
				masksOfSurvivors.addAll(drawable.maskedBy)
			}
		}

		for (maskId in masksOfSurvivors) {
			if (dropped[maskId] == ExportNoticeReason.HiddenDrawableOmittedByExportOption) {
				dropped.remove(maskId)
			}
		}
	}

	return Moc3ExportEligibility(
		drawables = puppet.drawables.filter { drawable -> drawable.id !in dropped },
		parts = exportableParts,
		partByDrawable = partByDrawable,
		partParentById = partParentById,
		droppedDrawables = dropped,
	)
}

/**
 * Collects all parts in the subtrees rooted at [roots], inclusive.
 *
 * @param PuppetModel puppet The rig.
 * @param List<Part>  roots  The subtree roots.
 * @return Set<PartId> The part ids in those subtrees.
 */
private fun partSubtree(puppet: PuppetModel, roots: List<Part>): Set<PartId> {
	if (roots.isEmpty()) {
		return emptySet()
	}

	val partsById = puppet.parts.associateBy { part -> part.id }
	val omitted = LinkedHashSet<PartId>()
	val pending = ArrayDeque(roots.map { part -> part.id })

	while (pending.isNotEmpty()) {
		val partId = pending.removeFirst()

		if (!omitted.add(partId)) {
			continue
		}

		for (child in partsById[partId]?.children.orEmpty()) {
			if (child is OrgChild.Part) {
				pending.addLast(child.id)
			}
		}
	}

	return omitted
}