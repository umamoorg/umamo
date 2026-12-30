package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.kit.BelowAnchorPositionProvider
import org.umamo.ui.kit.button.IconButton
import org.umamo.ui.kit.button.IconButtonAppearance
import org.umamo.ui.kit.chip.DropdownChip
import org.umamo.ui.kit.chip.FilterPopupChip
import org.umamo.ui.kit.chip.FilterSectionLabel
import org.umamo.ui.kit.container.OverflowRowScope
import org.umamo.ui.kit.field.Checkbox
import org.umamo.ui.kit.field.SEARCH_FIELD_MIN_WIDTH
import org.umamo.ui.kit.field.SearchField
import org.umamo.ui.kit.menu.Menu
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalLiveParams
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.documentIsOpen
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.workspace.AreaScope

/**
 * Parameters area-header controls.  These stay inline handlers because adding items and resetting the
 * pose are direct manipulation, with newly created ids parked on [scope]'s view state for inline rename.
 *
 * @param AreaScope scope The hosting area's scope carrying the panel's view state.
 */
internal fun OverflowRowScope.parametersHeaderControls(scope: AreaScope) {
	val viewState = scope.spaceState(PARAMETERS_VIEW_STATE_KEY) { ParametersViewState() }
	// Each control is registered as its own item so it folds into overflow independently; each gates
	// on documentIsOpen so empty items collapse the strip when no document is loaded.
	item("add") {
		if (documentIsOpen()) {
			AddParameterChip(viewState)
		}
	}
	item("new") {
		if (documentIsOpen()) {
			NewParameterGroupButton(viewState)
		}
	}
	flexibleSpace()
	item("search", minWidth = SEARCH_FIELD_MIN_WIDTH) {
		if (documentIsOpen()) {
			SearchField(value = viewState.query, onValueChange = { newQuery -> viewState.query = newQuery })
		}
	}
	flexibleSpace()
	item("resetAll") {
		if (documentIsOpen()) {
			ResetAllParametersButton()
		}
	}
	item("filter") {
		if (documentIsOpen()) {
			ParametersFilterChip(viewState)
		}
	}
}

/**
 * Dropdown to add a keyform or blend-shape parameter using the same menu items as the panel body.
 *
 * @param ParametersViewState viewState The panel's shared view state, which parks the id to rename.
 */
@Composable
private fun AddParameterChip(viewState: ParametersViewState) {
	val puppet = LocalPuppet.current ?: return
	val session = LocalEditorSession.current
	val labels = parameterLabels()
	var addMenuExpanded by remember { mutableStateOf(false) }
	DropdownChip(
		expanded = addMenuExpanded,
		onExpandRequest = { addMenuExpanded = true },
		contentDescription = stringResource(Res.string.parameter_menu_add),
		icon = LocalUmamoIcons.parameterAdd,
		enabled = session != null,
	) {
		Menu(
			items = createParameterMenuItems(labels, puppet.runtimeTarget, session, viewState),
			onDismissRequest = { addMenuExpanded = false },
			positionProvider = BelowAnchorPositionProvider,
		)
	}
}

/**
 * The New Group button: creates an empty parameter group and opens it for inline rename.
 *
 * @param ParametersViewState viewState The panel's shared view state, which parks the id to rename.
 */
@Composable
private fun NewParameterGroupButton(viewState: ParametersViewState) {
	val session = LocalEditorSession.current
	val labels = parameterLabels()
	IconButton(
		icon = LocalUmamoIcons.groupAdd,
		onClick = { createParameterGroupForRename(session, viewState, labels.defaultGroupName) },
		contentDescription = labels.newGroup,
		appearance = IconButtonAppearance.Filled(LocalUmamoShapes.current.small),
	)
}

/**
 * Resets every parameter to its default value in one undo step through the shared pose writer.
 */
@Composable
private fun ResetAllParametersButton() {
	val puppet = LocalPuppet.current ?: return
	val poseWriter = rememberParameterPoseWriter(LocalLiveParams.current, LocalEditorSession.current)
	IconButton(
		icon = LocalUmamoIcons.resetAll,
		onClick = { poseWriter.resetAll(puppet.parameters) },
		contentDescription = stringResource(Res.string.parameter_reset_all),
		appearance = IconButtonAppearance.Filled(LocalUmamoShapes.current.small),
	)
}

/**
 * Dropdown holding the panel's view filters, sharing [FilterPopupChip] with the outliner.
 *
 * @param ParametersViewState viewState The panel's shared view state.
 */
@Composable
private fun ParametersFilterChip(viewState: ParametersViewState) {
	FilterPopupChip(
		contentDescription = stringResource(Res.string.common_filters),
		icon = if (viewState.showOnlySelected) LocalUmamoIcons.filterFiltered else LocalUmamoIcons.filterUnfiltered,
	) {
		FilterSectionLabel(stringResource(Res.string.common_filters))
		Checkbox(
			checked = viewState.showOnlySelected,
			onCheckedChange = { checked -> viewState.showOnlySelected = checked },
			label = stringResource(Res.string.parameter_filter_selected),
		)
	}
}