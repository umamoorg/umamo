package org.umamo.interop.moc3.export

import org.umamo.format.moc3.moc.ConstantFlag
import org.umamo.format.moc3.model.ArtMesh
import org.umamo.format.moc3.model.ArtMeshKeyform
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.exactLegacyBlendFlagOf
import org.umamo.interop.legacyBlendFlagOf
import org.umamo.interop.moc3.convertPointsToMoc
import org.umamo.interop.packedBlendOf
import org.umamo.runtime.keyform.MeshDeltaInterpolator
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.MeshDeltaForm

/**
 * Lowers every exportable drawable into its MOC3 art-mesh record.
 *
 * @param Moc3ExportContext context    The export's derived state.
 * @param Moc3KeyformPool   pool       Interned into: every art mesh claims a binding index here.
 * @param Moc3ExportIds     ids        Claimed from: each drawable's written id.
 * @param Moc3ExportNotices noticeSink Appended to: keyform losses, unbound atlas pages, and unresolvable masks.
 * @return List<ArtMesh> The records, in plan order.
 */
internal fun lowerArtMeshes(
	context: Moc3ExportContext,
	pool: Moc3KeyformPool,
	ids: Moc3ExportIds,
	noticeSink: Moc3ExportNotices,
): List<ArtMesh> {
	val plan = context.plan

	return plan.drawables.map { drawable ->
		val mesh = drawable.mesh!!
		val space = context.spaceOfParent(drawable.parentDeformerId)
		// The keyform-space base the deltas are measured from (DrawableMesh.localPositions): the parent's space,
		// the one a moc stores every keyform in, keyed or not.
		val basePositions = mesh.localPositions
		val keyforms =
			lowerObjectKeyforms(
				pool,
				noticeSink,
				ExportEntityCategory.Drawable,
				drawable.id.raw,
				drawable.geometryGrid,
				MeshDeltaInterpolator,
				drawable.channelGrids.onlyChannels(
					*(renderChannels(context.colorsEnabled) + arrayOf(FormChannel.DRAW_ORDER)),
				),
				renderStatics(drawable.opacity, drawable.multiplyColor, drawable.screenColor, context.colorsEnabled) +
					mapOf(FormChannel.DRAW_ORDER to ChannelValue.Scalar(drawable.drawOrder)),
				requireGeometry = false,
			)
		val bundle = keyforms?.bundle
		val cellCount = maxOf(bundle?.cells?.size ?: 0, 1)
		// MOC3 §5.7 s79 ARTMESH_INDEX_DATA: each index is a u16, written as its 16-bit pattern; the
		// eligibility pass drops any mesh whose indices would not fit.
		val triangleIndices =
			ShortArray(mesh.indices.size) { index -> mesh.indices[index].toShort() }

		// MOC3 cannot represent -1 ("no atlas page"), so clamp to page 0 and report it.
		if (drawable.texturePage < 0) {
			noticeSink.unsupported(
				ExportEntityCategory.Drawable,
				drawable.id.raw,
				ExportNoticeReason.NoAtlasPageBound,
			)
		}

		// Drop masks referencing excluded drawables and report them.
		val maskIndices = ArrayList<Int>(drawable.maskedBy.size)
		val unresolvedMasks = ArrayList<String>()

		for (maskId in drawable.maskedBy) {
			val maskIndex = plan.drawableIndex(maskId)

			if (maskIndex >= 0) {
				maskIndices.add(maskIndex)
			} else {
				unresolvedMasks.add(maskId.raw)
			}
		}

		if (unresolvedMasks.isNotEmpty()) {
			noticeSink.unsupported(
				ExportEntityCategory.Drawable,
				drawable.id.raw,
				ExportNoticeReason.ClippingMaskNotInExport(unresolvedMasks.toList()),
			)
		}

		ArtMesh(
			id = ids.drawableId(drawable.id),
			textureIndex = maxOf(drawable.texturePage, 0),
			constantFlags = constantFlagsOf(drawable, context.extendedBlendEnabled),
			// The 5.3 blend surface; below v6 the mode falls back to the legacy constant-flag bits.
			extendedBlend =
				if (context.extendedBlendEnabled) packedBlendOf(drawable.blendMode, drawable.alphaBlendMode) else 0,
			isVisible = drawable.isVisible,
			isEnabled = true,
			parentPartIndex = plan.partIndex(context.partByDrawable[drawable.id]),
			parentDeformerIndex = plan.deformerIndex(drawable.parentDeformerId),
			vertexUvs = mesh.uvs.copyOf(),
			triangleIndices = triangleIndices,
			maskDrawableIndices = maskIndices.toIntArray(),
			keyformBindingIndex = keyforms?.bindingIndex ?: 0,
			keyforms =
				(0 until cellCount).map { cellIndex ->
					// Base + delta gives the absolute parent-space position.
					val deltas =
						(bundle?.cells?.getOrNull(cellIndex)?.geometry as? MeshDeltaForm)
							?.positionDeltas
					val absolute =
						FloatArray(basePositions.size) { coordinate ->
							basePositions[coordinate] + (deltas?.getOrNull(coordinate) ?: 0f)
						}
					ArtMeshKeyform(
						vertexPositions = convertPointsToMoc(space, absolute, context.canvas),
						opacity =
							bundle?.let { scalarOf(it, cellIndex, FormChannel.OPACITY, drawable.opacity) }
								?: drawable.opacity,
						drawOrder =
							bundle?.let { scalarOf(it, cellIndex, FormChannel.DRAW_ORDER, drawable.drawOrder) }
								?: drawable.drawOrder,
						multiplyColor =
							colorOf(bundle, cellIndex, FormChannel.MULTIPLY_COLOR, drawable.multiplyColor, context.colorsEnabled),
						screenColor =
							colorOf(bundle, cellIndex, FormChannel.SCREEN_COLOR, drawable.screenColor, context.colorsEnabled),
					)
				},
		)
	}
}

/**
 * The drawable's constant-flag byte.  Bit 2 means double-sided (the inverse of culling).
 *
 * @param Drawable drawable             The drawable.
 * @param Boolean  extendedBlendEnabled Whether the target version carries the 5.3 extended-blend
 *                                      section, which then states the blend mode and leaves the
 *                                      legacy bits an exact echo.
 * @return Int The flag bits.
 */
private fun constantFlagsOf(drawable: Drawable, extendedBlendEnabled: Boolean): Int {
	// MOC3 §5.6 (153): on moc 6 the extended-blend section is authoritative, and the legacy 2-bit pair
	// echoes it only for the two legacy modes themselves - the editor's v6 bake of modelC sets it beside
	// 153 = 1 / 2, while modelA's 5.3 Multiply drawables (153 = 6) leave it clear.  Below moc 6 the pair
	// is the only record, so a 5.3 mode degrades to its nearest legacy mode.
	var flags = if (extendedBlendEnabled) exactLegacyBlendFlagOf(drawable.blendMode) else legacyBlendFlagOf(drawable.blendMode)

	if (!drawable.culling) {
		flags = flags or ConstantFlag.IS_DOUBLE_SIDED
	}

	if (drawable.invertMask) {
		flags = flags or ConstantFlag.IS_INVERTED_MASK
	}

	return flags
}