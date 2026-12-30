package org.umamo.interop.moc3.export

import org.umamo.interop.ExportEntityCategory
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PartId
import org.umamo.format.moc3.model.Part as MocPart

/**
 * Lowered part records and the keyform bundles reused by offscreen lowering.
 *
 * @property List<MocPart>                    records          The part records in file order.
 * @property Map<PartId, Moc3ObjectKeyforms?> keyformsByPartId Each part's bundle for offscreen lowering.
 */
internal class Moc3LoweredParts(
	val records: List<MocPart>,
	val keyformsByPartId: Map<PartId, Moc3ObjectKeyforms?>,
)

/**
 * Lowers every exportable part into a MOC3 part record.
 *
 * Returns each part's keyform bundle because offscreens share their owner part's grid
 * (sum of owner grid sizes is CountInfo 36).
 *
 * @param Moc3ExportContext context    The export's derived state.
 * @param Moc3KeyformPool   pool       Pool to intern binding indices into.
 * @param Moc3ExportIds     ids        Id allocator for part ids.
 * @param Moc3ExportNotices noticeSink Sink for channel demotions.
 * @return Moc3LoweredParts The lowered records and their bundles.
 */
internal fun lowerParts(
	context: Moc3ExportContext,
	pool: Moc3KeyformPool,
	ids: Moc3ExportIds,
	noticeSink: Moc3ExportNotices,
): Moc3LoweredParts {
	val plan = context.plan
	val partKeyformsById = HashMap<PartId, Moc3ObjectKeyforms?>()
	val records =
		plan.parts.map { part ->
			// Isolated parts store composite channels alongside draw order on the same grid.
			val compositeChannels =
				if (context.offscreensEnabled && part.isIsolated) {
					renderChannels(context.colorsEnabled)
				} else {
					emptyArray()
				}
			val compositeStatics =
				if (context.offscreensEnabled && part.isIsolated) {
					renderStatics(
						part.composite.opacity,
						part.composite.multiplyColor,
						part.composite.screenColor,
						context.colorsEnabled,
					)
				} else {
					emptyMap()
				}
			val keyforms =
				lowerObjectKeyforms(
					pool,
					noticeSink,
					ExportEntityCategory.Part,
					part.id.raw,
					null as KeyformGrid<Unit>?,
					UnitInterpolator,
					part.channelGrids.onlyChannels(*(compositeChannels + arrayOf(FormChannel.DRAW_ORDER))),
					compositeStatics + mapOf(FormChannel.DRAW_ORDER to ChannelValue.Scalar(part.drawOrder.toFloat())),
					requireGeometry = false,
				)
			partKeyformsById[part.id] = keyforms
			val bundle = keyforms?.bundle
			val cellCount = bundle?.cells?.size ?: 0
			MocPart(
				id = ids.partId(part.id),
				parentPartIndex = plan.partIndex(context.partParentById[part.id]),
				// Static parts use binding index 0, matching the import's > 0 check.
				keyformBindingIndex = if (cellCount > 1) keyforms!!.bindingIndex else 0,
				drawOrderKeyforms =
					FloatArray(maxOf(cellCount, 1)) { cellIndex ->
						bundle?.let { scalarOf(it, cellIndex, FormChannel.DRAW_ORDER, part.drawOrder.toFloat()) }
							?: part.drawOrder.toFloat()
					},
				isVisible = part.isVisible,
			)
		}

	return Moc3LoweredParts(records, partKeyformsById)
}