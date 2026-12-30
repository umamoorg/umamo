package org.umamo.edit

/**
 * A weight tool and its default settings.  History records the tool via WeightChange.Rework; weight math lives in
 * weight/SkinWeightTools.kt.
 */
sealed interface WeightTool {
	/** Scales a deformer's weights so that the largest of them becomes 1. */
	data object Normalize : WeightTool

	/**
	 * Replaces each weight with `1 - weight`.
	 *
	 * @property Boolean addWeights    Whether non-member vertices count as weight 0 and join at weight 1.
	 * @property Boolean removeWeights Whether vertices reduced to weight 0 are removed from the deformer.
	 */
	data class Invert(val addWeights: Boolean = true, val removeWeights: Boolean = true) : WeightTool

	/**
	 * Removes vertices with low weight from a deformer.
	 *
	 * @property Float   limit      Maximum weight threshold to remove.
	 * @property Boolean keepSingle Whether a vertex that would be removed from all deformers stays in its highest-weighted one.
	 */
	data class Clean(val limit: Float = 0f, val keepSingle: Boolean = false) : WeightTool

	/**
	 * Rounds each weight to the nearest of [steps] equal intervals between 0 and 1.
	 *
	 * @property Int steps Number of intervals from 0 to 1.
	 */
	data class Quantize(val steps: Int = 4) : WeightTool

	/**
	 * Applies `(weight + offset) * gain` to each weight.
	 *
	 * @property Float offset Amount added before multiplying.
	 * @property Float gain   Multiplier applied after adding [offset].
	 */
	data class Levels(val offset: Float = 0f, val gain: Float = 1f) : WeightTool

	/**
	 * Blends each weight toward the mean of its edge-connected neighbors (treating non-members as 0).
	 *
	 * @property Float factor     Blend factor toward the neighbor mean per iteration.
	 * @property Int   iterations Number of smoothing passes.
	 * @property Float expand     Positive values reduce the weight of lower neighbors (growing weights); negative values
	 *                            reduce higher neighbors (shrinking weights).
	 */
	data class Smooth(val factor: Float = 0.5f, val iterations: Int = 1, val expand: Float = 0f) : WeightTool
}

/** The operation this tool runs as on the operation strip. */
val WeightTool.operationKind: AdjustableOperationKind
	get() =
		when (this) {
			WeightTool.Normalize -> AdjustableOperationKind.NormalizeWeights
			is WeightTool.Invert -> AdjustableOperationKind.InvertWeights
			is WeightTool.Clean -> AdjustableOperationKind.CleanWeights
			is WeightTool.Quantize -> AdjustableOperationKind.QuantizeWeights
			is WeightTool.Levels -> AdjustableOperationKind.LevelsWeights
			is WeightTool.Smooth -> AdjustableOperationKind.SmoothWeights
		}