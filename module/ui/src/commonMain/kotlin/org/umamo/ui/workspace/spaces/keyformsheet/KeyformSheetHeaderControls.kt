package org.umamo.ui.workspace.spaces.keyformsheet

import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.kit.chip.FilterPopupChip
import org.umamo.ui.kit.chip.FilterSectionLabel
import org.umamo.ui.kit.container.OverflowRowScope
import org.umamo.ui.kit.field.Checkbox
import org.umamo.ui.kit.field.SEARCH_FIELD_MIN_WIDTH
import org.umamo.ui.kit.field.SearchField
import org.umamo.ui.model.documentIsOpen
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.workspace.AreaScope

/**
 * Area-header controls for the keyform sheet: a centered name search field and the track-kind filter chip.
 *
 * @param AreaScope scope The hosting area's scope.
 */
internal fun OverflowRowScope.keyformSheetHeaderControls(scope: AreaScope) {
	val viewState = scope.spaceState(KEYFORM_SHEET_VIEW_STATE_KEY) { KeyformSheetViewState() }
	flexibleSpace()
	item("search", minWidth = SEARCH_FIELD_MIN_WIDTH) {
		if (documentIsOpen()) {
			SearchField(value = viewState.query, onValueChange = { newQuery -> viewState.query = newQuery })
		}
	}
	flexibleSpace()
	item("filter") {
		FilterPopupChip(
			contentDescription = stringResource(Res.string.common_filters),
			icon = if (viewState.isUnfiltered) LocalUmamoIcons.filterUnfiltered else LocalUmamoIcons.filterFiltered,
		) {
			FilterSectionLabel(stringResource(Res.string.common_filters))
			Checkbox(
				checked = viewState.showGeometry,
				onCheckedChange = { checked -> viewState.showGeometry = checked },
				label = stringResource(Res.string.keyform_sheet_filter_geometry),
			)
			Checkbox(
				checked = viewState.showChannels,
				onCheckedChange = { checked -> viewState.showChannels = checked },
				label = stringResource(Res.string.keyform_sheet_filter_channels),
			)
			Checkbox(
				checked = viewState.showBlendShapes,
				onCheckedChange = { checked -> viewState.showBlendShapes = checked },
				label = stringResource(Res.string.keyform_sheet_filter_blend_shapes),
			)
		}
	}
}