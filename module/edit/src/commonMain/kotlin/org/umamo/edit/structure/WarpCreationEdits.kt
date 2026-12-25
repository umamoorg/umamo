package org.umamo.edit.structure

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterUnit
import org.umamo.edit.mesh.LATTICE_DIVISION_MAX

/*
 * Add Warp Deformer's face on the operation settings strip.  Building the warp - the selection's bounds mapped
 * into its parent's space, the wrapped items kept in place under it - needs the evaluator, which :edit cannot see, so
 * the caller computes the created model and commitDeformerCreation records it.
 */

/** The cells along each axis a warp is born with, and the fewest it is born with under a warp the pose moves. */
const val WARP_BIRTH_DIVISIONS = 5

/** The margin, in percent of the selection's larger side, a warp is born with on every edge. */
const val WARP_BIRTH_MARGIN_PERCENT = 10f

/** The parameter keys Add Warp Deformer's rows carry. */
object WarpCreationParameterKeys {
	/** The Rows row: the new warp's cells along v. */
	const val ROWS = "addWarp.rows"

	/** The Columns row: its cells along u. */
	const val COLUMNS = "addWarp.columns"

	/** The Margin row: the space around the selection, in percent of its larger side. */
	const val MARGIN = "addWarp.margin"

	/** The Bilinear row: whether the new warp maps bilinearly (quad) rather than by triangle split. */
	const val QUAD = "addWarp.quad"
}

/**
 * The strip's rows for a warp created at [rows] x [columns] cells with [marginPercent] around the selection: the two
 * counts ratio-paired, the margin, and, when the runtime target allows a choice, the bilinear mapping.
 *
 * @param Int      rows          The cells along v.
 * @param Int      columns       The cells along u.
 * @param Float    marginPercent The margin in percent of the selection's larger side.
 * @param Boolean? quad          Whether it maps bilinearly, or null when the target offers no choice (the row is left out).
 * @return List The rows.
 */
fun warpCreationParameters(rows: Int, columns: Int, marginPercent: Float, quad: Boolean?): List<OperatorParameter> =
	listOfNotNull(
		OperatorParameter.IntParameter(WarpCreationParameterKeys.ROWS, WarpCreationParameterKeys.ROWS, rows, 1, LATTICE_DIVISION_MAX, ratioPartnerKey = WarpCreationParameterKeys.COLUMNS),
		OperatorParameter.IntParameter(WarpCreationParameterKeys.COLUMNS, WarpCreationParameterKeys.COLUMNS, columns, 1, LATTICE_DIVISION_MAX),
		OperatorParameter.FloatParameter(WarpCreationParameterKeys.MARGIN, WarpCreationParameterKeys.MARGIN, marginPercent, 0f, 100f, 1f, ParameterUnit.Percent),
		quad?.let { value -> OperatorParameter.BooleanParameter(WarpCreationParameterKeys.QUAD, WarpCreationParameterKeys.QUAD, value) },
	)