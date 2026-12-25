package org.umamo.edit

/**
 * A weight tool with its settings.  The defaults are the ones each starts from until the rigger sets others on the
 * strip.  A history step records the tool that ran (WeightChange.Rework), so the type sits beside the session's own;
 * what each does to a weight is in weight/SkinWeightTools.kt.
 */
sealed interface WeightTool {
	/** Scales a deformer's weights so that the largest of them becomes 1. */
	data object Normalize : WeightTool

	/**
	 * Turns each weight into 1 less itself.
	 *
	 * @property Boolean addWeights    Whether a vertex the deformer does not hold counts as one at 0, and so joins it at 1.
	 * @property Boolean removeWeights Whether a vertex left at 0 leaves the deformer.
	 */
	data class Invert(val addWeights: Boolean = true, val removeWeights: Boolean = true) : WeightTool

	/**
	 * Takes the vertices with little weight out of a deformer.
	 *
	 * @property Float   limit      The largest weight that is taken out.
	 * @property Boolean keepSingle Whether a vertex that would leave every deformer stays in the one it has most weight in.
	 */
	data class Clean(val limit: Float = 0f, val keepSingle: Boolean = false) : WeightTool

	/**
	 * Rounds each weight to the nearest of so many even steps.
	 *
	 * @property Int steps How many steps there are from 0 to 1.
	 */
	data class Quantize(val steps: Int = 4) : WeightTool

	/**
	 * Adds to each weight, then multiplies it.
	 *
	 * @property Float offset What is added.
	 * @property Float gain   What the sum is multiplied by.
	 */
	data class Levels(val offset: Float = 0f, val gain: Float = 1f) : WeightTool

	/**
	 * Blends each weight with the ones of the vertices an edge joins its vertex to.  A vertex the deformer does not hold
	 * counts as one at 0, so the weights spread past the deformer's edge.
	 *
	 * @property Float factor     How far a weight moves toward the others' mean each time.
	 * @property Int   iterations How many times it does.
	 * @property Float expand     Above 0, how far the smaller weights around a vertex are left out, so the weights grow;
	 *   below 0, how far the larger ones are, so they shrink.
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