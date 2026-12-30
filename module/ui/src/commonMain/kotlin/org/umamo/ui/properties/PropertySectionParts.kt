package org.umamo.ui.properties

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoTypography

/*
 * Shared numeric ranges and labelled list wrapper for Properties sections.
 */

/** An unbounded float range for a numeric field that clamps nothing and draws no magnitude fill. */
internal val UNBOUNDED_RANGE = Float.NEGATIVE_INFINITY..Float.POSITIVE_INFINITY

/** A half-open float range (min set, no max): clamps below and draws no fill (needs both bounds). */
internal val POSITIVE_RANGE = 1f..Float.POSITIVE_INFINITY

/**
 * Clamp range for a drawable's fractional world extent; the 0.1 floor matches one-decimal display precision.
 */
internal val DRAWABLE_EXTENT_RANGE = 0.1f..Float.POSITIVE_INFINITY

/**
 * Labelled block wrapping a relation list that does not fit in a two-column field row.
 *
 * @param String   label       The block's localized label.
 * @param String   description What the list does, as the label's tooltip; blank attaches none.
 * @param Function content     The list to draw beneath it.
 */
@Composable
internal fun RelationListBlock(label: String, description: String = "", content: @Composable () -> Unit) {
	Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
		Tooltip(text = description) {
			Text(text = label, style = LocalUmamoTypography.current.bodySmall, color = LocalUmamoColors.current.text)
		}
		content()
	}
}