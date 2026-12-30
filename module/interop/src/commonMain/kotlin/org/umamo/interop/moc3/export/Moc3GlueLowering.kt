package org.umamo.interop.moc3.export

import org.umamo.format.moc3.model.GlueVertexPair
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNoticeReason
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.format.moc3.model.Glue as MocGlue

/**
 * Lowers every glue whose two meshes survived into its MOC3 record.
 *
 * Skips glues referencing dropped meshes before interning so binding indices stay aligned.
 *
 * @param PuppetModel       puppet     The stripped rig, for its glue list.
 * @param Moc3ExportContext context    The export's derived state.
 * @param Moc3KeyformPool   pool       Pool to intern binding indices into.
 * @param Moc3ExportIds     ids        Id allocator for surviving glues.
 * @param Moc3ExportNotices noticeSink Sink for demotions and unknown mesh references.
 * @return List<MocGlue> The lowered records in model order.
 */
internal fun lowerGlues(
	puppet: PuppetModel,
	context: Moc3ExportContext,
	pool: Moc3KeyformPool,
	ids: Moc3ExportIds,
	noticeSink: Moc3ExportNotices,
): List<MocGlue> {
	val plan = context.plan

	return puppet.glues.mapIndexedNotNull { glueIndex, glue ->
		val meshA = plan.drawableIndex(glue.meshA)
		val meshB = plan.drawableIndex(glue.meshB)

		if (meshA < 0 || meshB < 0) {
			noticeSink.unsupported(
				ExportEntityCategory.Glue,
				glue.id ?: "Glue$glueIndex",
				ExportNoticeReason.GlueNamesAnUnknownDrawable,
			)

			return@mapIndexedNotNull null
		}

		// Use the resolved model name for notices; dropped glues above have no written id and use their ordinal.
		val glueId = ids.glueModelId(glueIndex)
		val keyforms =
			lowerObjectKeyforms(
				pool,
				noticeSink,
				ExportEntityCategory.Glue,
				glueId,
				null as KeyformGrid<Unit>?,
				UnitInterpolator,
				glue.channelGrids.onlyChannels(FormChannel.GLUE_INTENSITY),
				mapOf(FormChannel.GLUE_INTENSITY to ChannelValue.Scalar(glue.intensity)),
				requireGeometry = false,
			)
		val bundle = keyforms?.bundle
		val cellCount = maxOf(bundle?.cells?.size ?: 0, 1)
		MocGlue(
			id = ids.glueId(glueIndex),
			meshAIndex = meshA,
			meshBIndex = meshB,
			keyformBindingIndex = keyforms?.bindingIndex ?: 0,
			pairs =
				glue.pairs.map { pair ->
					GlueVertexPair(pair.indexA, pair.indexB, pair.weightA, pair.weightB)
				},
			intensityKeyforms =
				FloatArray(cellCount) { cellIndex ->
					bundle?.let { scalarOf(it, cellIndex, FormChannel.GLUE_INTENSITY, glue.intensity) }
						?: glue.intensity
				},
		)
	}
}