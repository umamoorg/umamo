package org.umamo.interop

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.isFlat

/**
 * Returns a document-level notice for warps whose lattices carry editing depth (UMA-only), or null if none do.
 * Exports keep the 2D points used by deformation, dropping only depth.
 *
 * @param Iterable<Deformer.Warp> warps The exported warps, in document order.
 * @return ExportNotice? The notice naming the affected warps, or null.
 */
internal fun latticeDepthFlattenedNotice(warps: Iterable<Deformer.Warp>): ExportNotice? {
	val warpNames = warps.filter { warp -> warp.carriesDepth }.map { warp -> warp.name }

	if (warpNames.isEmpty()) {
		return null
	}

	return ExportNotice.UnsupportedChange(ExportEntityCategory.Deformer, null, ExportNoticeReason.LatticeDepthFlattened(warpNames))
}

/** Whether any keyform of this warp's lattice sits off the art plane. */
internal val Deformer.Warp.carriesDepth: Boolean
	get() = geometryGrid?.cells.orEmpty().any { cell -> !cell.form.depth.isFlat }