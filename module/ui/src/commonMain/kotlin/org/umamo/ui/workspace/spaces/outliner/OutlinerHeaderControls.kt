package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.kit.button.ButtonGroup
import org.umamo.ui.kit.button.ButtonGroupItem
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
 * Outliner area-header controls with a centered name search field and a trailing filter dropdown chip
 * backed by the area's [OutlinerViewState].  Hidden when no document is open.
 *
 * @param AreaScope scope The hosting area's scope carrying the shared view state.
 */
internal fun OverflowRowScope.outlinerHeaderControls(scope: AreaScope) {
	val viewState = scope.spaceState(OUTLINER_VIEW_STATE_KEY) { OutlinerViewState() }
	// Equal flexible gaps center the search field; slight offset from the trailing chip is accepted.
	flexibleSpace()
	item("search", minWidth = SEARCH_FIELD_MIN_WIDTH) {
		// Each item gates on documentIsOpen so zero-sized items hide the strip without a CompositionLocal in the builder.
		if (documentIsOpen()) {
			SearchField(value = viewState.query, onValueChange = { newQuery -> viewState.query = newQuery })
		}
	}
	flexibleSpace()
	item("filter") {
		if (documentIsOpen()) {
			FilterDropdownButton(viewState)
		}
	}
}

/**
 * Filter dropdown holding row-kind checkboxes and column visibility toggles for the outliner.
 *
 * @param OutlinerViewState viewState The area's shared search and filter state.
 */
@Composable
private fun FilterDropdownButton(viewState: OutlinerViewState) {
	FilterPopupChip(
		contentDescription = stringResource(Res.string.common_filters),
		icon = if (viewState.isUnfiltered) LocalUmamoIcons.filterUnfiltered else LocalUmamoIcons.filterFiltered,
	) {
		FilterSectionLabel(stringResource(Res.string.outliner_restriction_toggles))
		// One segment per indicator column; lit while the column is shown.
		ButtonGroup(
			items =
				listOf(
					ButtonGroupItem(
						icon = LocalUmamoIcons.selectable,
						selected = viewState.showSelectableColumn,
						onClick = { viewState.showSelectableColumn = !viewState.showSelectableColumn },
						contentDescription = stringResource(Res.string.outliner_column_selectable),
					),
					ButtonGroupItem(
						icon = LocalUmamoIcons.eyeVisible,
						selected = viewState.showVisibilityColumn,
						onClick = { viewState.showVisibilityColumn = !viewState.showVisibilityColumn },
						contentDescription = stringResource(Res.string.outliner_column_visibility),
					),
				),
			modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
		)
		FilterSectionLabel(stringResource(Res.string.common_filters))
		Checkbox(
			checked = viewState.showParts,
			onCheckedChange = { checked -> viewState.showParts = checked },
			label = stringResource(Res.string.outliner_filter_parts),
		)
		Checkbox(
			checked = viewState.showDrawables,
			onCheckedChange = { checked -> viewState.showDrawables = checked },
			label = stringResource(Res.string.outliner_filter_drawables),
		)
		Checkbox(
			checked = viewState.showDeformers,
			onCheckedChange = { checked -> viewState.showDeformers = checked },
			label = stringResource(Res.string.outliner_filter_deformers),
		)
	}
}