package org.umamo.ui.properties

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.transform.TexelAxis
import org.umamo.ui.kit.field.FieldStack
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.resources.*

/**
 * Joined Position X / Position Y fields for a UV surface coordinate in y-down texels from the top-left.
 *
 * Reports only the edited axis so the caller leaves the other axis untouched.
 *
 * @param Float          texelX        The position's x in texels.
 * @param Float          texelY        The position's y in texels, down from the top row.
 * @param StringResource xDescription  What Position X measures, for its tooltip.
 * @param StringResource yDescription  What Position Y measures, for its tooltip.
 * @param Boolean        enabled       Whether the fields accept input; disabled, they only show the position.
 * @param Function       onCommit      Called with the edited axis and its new texel value.
 * @param Function?      onPreview     Called with the axis and its texel value on each scrub frame, or null.
 * @param Function?      onScrubCancel Called when a scrub is cancelled, or null.
 */
@Composable
internal fun TexelPositionFields(
	texelX: Float,
	texelY: Float,
	xDescription: StringResource,
	yDescription: StringResource,
	enabled: Boolean = true,
	onCommit: (TexelAxis, Float) -> Unit = { _, _ -> },
	onPreview: ((TexelAxis, Float) -> Unit)? = null,
	onScrubCancel: (() -> Unit)? = null,
) {
	FieldStack(
		listOf(
			{ position ->
				PropertyFieldRow(stringResource(Res.string.properties_field_position_x), description = stringResource(xDescription)) {
					NumberField(
						value = texelX,
						onValueChange = { newX -> onCommit(TexelAxis.X, newX) },
						onPreview = onPreview?.let { preview -> { newX -> preview(TexelAxis.X, newX) } },
						onScrubCancel = onScrubCancel,
						modifier = Modifier.fillMaxWidth(),
						range = UNBOUNDED_RANGE,
						decimals = 1,
						enabled = enabled,
						stackPosition = position,
					)
				}
			},
			{ position ->
				PropertyFieldRow(stringResource(Res.string.properties_field_position_y), description = stringResource(yDescription)) {
					NumberField(
						value = texelY,
						onValueChange = { newY -> onCommit(TexelAxis.Y, newY) },
						onPreview = onPreview?.let { preview -> { newY -> preview(TexelAxis.Y, newY) } },
						onScrubCancel = onScrubCancel,
						modifier = Modifier.fillMaxWidth(),
						range = UNBOUNDED_RANGE,
						decimals = 1,
						enabled = enabled,
						stackPosition = position,
					)
				}
			},
		),
	)
}