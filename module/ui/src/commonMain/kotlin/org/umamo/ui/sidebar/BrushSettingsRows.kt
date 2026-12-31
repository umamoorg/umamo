package org.umamo.ui.sidebar

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.BrushKind
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.familyButtons
import org.umamo.ui.kit.StackAxis
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.kit.button.ButtonGroup
import org.umamo.ui.kit.field.Checkbox
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.ViewportSettings

/** The change of one chevron press or scrub notch on the Strength row. */
private const val STRENGTH_ROW_STEP = 0.01f

/**
 * The settings of the brush that is armed, each of them that brush's own and in effect from the next stroke.
 *
 * @param BrushKind brush The armed brush.
 */
@Composable
internal fun BrushSettingsRows(brush: BrushKind) {
	val commands = LocalCommands.current
	val brushSettings = LocalBrushSettings.current
	val settings = brushSettings[brush]

	SizeRow(
		size = settings.size,
		description = stringResource(Res.string.brush_settings_size_description),
		onSizeChange = { size -> brushSettings.update(brush) { present -> present.copy(size = size) } },
	)
	PropertyFieldRow(label = stringResource(Res.string.brush_options_strength), description = stringResource(Res.string.brush_options_strength_description)) {
		NumberField(
			value = settings.strength,
			onValueChange = { strength -> brushSettings.update(brush) { present -> present.copy(strength = strength) } },
			range = ViewportSettings.BRUSH_STRENGTH_RANGE,
			step = STRENGTH_ROW_STEP,
			modifier = Modifier.fillMaxWidth(),
		)
	}
	Tooltip(text = stringResource(Res.string.brush_options_falloff_description)) {
		Text(text = stringResource(Res.string.transform_options_falloff), style = LocalUmamoTypography.current.bodySmall, color = LocalUmamoColors.current.text)
	}
	// Keyed on the falloff for its changes alone: each rebuilds the curves, whose commands say which is current.
	ButtonGroup(
		items = key(settings.falloff) { familyButtons(CommandFamily.BrushFalloff, commands, labeled = true) },
		modifier = Modifier.fillMaxWidth(),
		axis = StackAxis.Vertical,
	)
	// The width of the panel for each, since half of it has no room for their labels.
	Tooltip(text = stringResource(Res.string.brush_settings_selected_description)) {
		Checkbox(
			checked = settings.selectedOnly,
			onCheckedChange = { selectedOnly -> brushSettings.update(brush) { present -> present.copy(selectedOnly = selectedOnly) } },
			label = stringResource(Res.string.brush_settings_selected),
		)
	}
	Tooltip(text = stringResource(Res.string.brush_options_connected_description)) {
		Checkbox(
			checked = settings.connectedOnly,
			onCheckedChange = { connectedOnly -> brushSettings.update(brush) { present -> present.copy(connectedOnly = connectedOnly) } },
			label = stringResource(Res.string.transform_options_connected),
		)
	}
}

/** The settings of Circle select while it is armed: the size of its ring. */
@Composable
internal fun CircleSelectSettingsRows() {
	val brushSettings = LocalBrushSettings.current
	SizeRow(
		size = brushSettings.circleSelectSize,
		description = stringResource(Res.string.circle_select_settings_size_description),
		onSizeChange = brushSettings::updateCircleSelectSize,
	)
}

/**
 * The size of the ring a tool has at the pointer.
 *
 * @param Float    size         The ring's radius in screen pixels.
 * @param String   description  The row's localized description.
 * @param Function onSizeChange Takes the size entered.
 */
@Composable
private fun SizeRow(size: Float, description: String, onSizeChange: (Float) -> Unit) {
	PropertyFieldRow(label = stringResource(Res.string.brush_options_size), description = description) {
		NumberField(
			value = size,
			onValueChange = onSizeChange,
			range = ViewportSettings.BRUSH_SIZE_RANGE,
			unitSuffix = stringResource(Res.string.unit_pixels),
			modifier = Modifier.fillMaxWidth(),
		)
	}
}