package org.umamo.ui.kit.field

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.StackPosition
import org.umamo.ui.kit.stackPositionOf

/**
 * The hairline seam between two butted fields in a vertical [FieldStack], letting the panel surface show
 * through so the division follows the theme.
 */
val FIELD_STACK_SEAM = 1.dp

/**
 * Lays out a vertical run of butted fields separated by [FIELD_STACK_SEAM], rounding only the outer
 * corners.  Passes each row its [StackPosition] in the run.
 *
 * @param List     rows     The stacked rows in top-to-bottom order; each is given its position in the run.
 * @param Modifier modifier The layout modifier for the enclosing column.
 */
@Composable
fun FieldStack(
	rows: List<@Composable (StackPosition) -> Unit>,
	modifier: Modifier = Modifier,
) {
	Column(modifier = modifier) {
		rows.forEachIndexed { rowIndex, row ->
			if (rowIndex > 0) {
				Spacer(modifier = Modifier.height(FIELD_STACK_SEAM))
			}

			row(stackPositionOf(rowIndex, rows.size))
		}
	}
}