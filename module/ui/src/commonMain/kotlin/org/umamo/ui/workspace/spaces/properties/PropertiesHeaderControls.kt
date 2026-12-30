package org.umamo.ui.workspace.spaces.properties

import org.umamo.ui.kit.container.OverflowRowScope
import org.umamo.ui.kit.field.SEARCH_FIELD_MIN_WIDTH
import org.umamo.ui.kit.field.SearchField
import org.umamo.ui.model.documentIsOpen
import org.umamo.ui.properties.PROPERTIES_VIEW_STATE_KEY
import org.umamo.ui.properties.PropertiesViewState
import org.umamo.ui.workspace.AreaScope

/**
 * Properties area-header controls: a centered search field bound to the area's [PropertiesViewState].
 * Hidden when no document is open.
 *
 * @param AreaScope scope The hosting area's scope carrying the shared view state.
 */
internal fun OverflowRowScope.propertiesHeaderControls(scope: AreaScope) {
	val viewState = scope.spaceState(PROPERTIES_VIEW_STATE_KEY) { PropertiesViewState() }
	flexibleSpace()
	item("search", minWidth = SEARCH_FIELD_MIN_WIDTH) {
		// Gate on documentIsOpen so an empty item collapses the strip without a CompositionLocal in the builder.
		if (documentIsOpen()) {
			SearchField(value = viewState.query, onValueChange = { newQuery -> viewState.query = newQuery })
		}
	}
	flexibleSpace()
}