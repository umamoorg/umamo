package org.umamo.ui.sidebar

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.BrushKind
import org.umamo.edit.brush.RelaxMethod
import org.umamo.edit.canLockBorders
import org.umamo.edit.hasRelaxMethods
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
import org.umamo.ui.kit.field.SelectField
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.relaxMethodLabel

/** Step size for one chevron press or scrub notch on the Strength field. */
private const val STRENGTH_ROW_STEP = 0.01f

/**
 * Renders per-brush settings rows for [brush]; changes apply starting with the next stroke.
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

	if (brush.hasRelaxMethods) {
		RelaxMethodRow(settings.relaxMethod) { method -> brushSettings.update(brush) { present -> present.copy(relaxMethod = method) } }
	}

	Tooltip(text = stringResource(Res.string.brush_options_falloff_description)) {
		Text(text = stringResource(Res.string.transform_options_falloff), style = LocalUmamoTypography.current.bodySmall, color = LocalUmamoColors.current.text)
	}
	// Keyed on falloff so curve button items rebuild only when the selected falloff changes.
	ButtonGroup(
		items = key(settings.falloff) { familyButtons(CommandFamily.BrushFalloff, commands, labeled = true) },
		modifier = Modifier.fillMaxWidth(),
		axis = StackAxis.Vertical,
	)
	// Each checkbox spans the full panel width because a split row leaves too little room for labels.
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

	if (brush.canLockBorders) {
		Tooltip(text = stringResource(Res.string.brush_options_lock_borders_description)) {
			Checkbox(
				checked = settings.lockBorders,
				onCheckedChange = { lockBorders -> brushSettings.update(brush) { present -> present.copy(lockBorders = lockBorders) } },
				label = stringResource(Res.string.brush_options_lock_borders),
			)
		}
	}
}

/**
 * Renders the Method row of the Relax brush.
 *
 * @param RelaxMethod selected The method in use.
 * @param Function    onSelect Invoked with the chosen method.
 */
@Composable
private fun RelaxMethodRow(selected: RelaxMethod, onSelect: (RelaxMethod) -> Unit) {
	// Resolved here because the field's label callback is not composable.
	val labels = RelaxMethod.entries.associateWith { method -> relaxMethodLabel(method) }
	PropertyFieldRow(label = stringResource(Res.string.brush_options_method), description = stringResource(Res.string.brush_options_method_description)) {
		SelectField(
			selected = selected,
			options = RelaxMethod.entries,
			label = { method -> labels.getValue(method) },
			onSelect = onSelect,
			modifier = Modifier.fillMaxWidth(),
		)
	}
}

/** Renders the ring radius setting row for Circle select. */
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
 * Renders a radius field row for pointer-ring tools.
 *
 * @param Float    size         The ring radius in screen pixels.
 * @param String   description  The row's localized description.
 * @param Function onSizeChange Invoked with the new radius.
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