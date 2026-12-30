package org.umamo.ui.workspace.editorstate

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.umamo.ui.workspace.sidebar.SIDEBAR_DEFAULT_WIDTH
import org.umamo.ui.workspace.sidebar.SIDEBAR_MAX_WIDTH
import org.umamo.ui.workspace.sidebar.SIDEBAR_MIN_WIDTH
import org.umamo.ui.workspace.sidebar.SidebarState

/*
 * Serializes and restores a work surface's `sidebar` member (UMA § 7.3).
 */

/** The member name a work surface's block holds its sidebar under (UMA § 7.3). */
internal const val SIDEBAR_MEMBER = "sidebar"

/** The member holding whether the sidebar is open, once the rigger chose. */
private const val OPEN_MEMBER = "open"

/** The member holding the panel stack's width in density-independent pixels. */
private const val WIDTH_MEMBER = "width"

/** The member holding the tab the rigger chose. */
private const val TAB_MEMBER = "tab"

/** The member listing the panels opened against their own default. */
private const val EXPANDED_PANELS_MEMBER = "expandedPanels"

/** The member listing the panels folded against their own default. */
private const val COLLAPSED_PANELS_MEMBER = "collapsedPanels"

/**
 * Serializes this state as the surface block's `sidebar` member, or null when at defaults.  Non-null objects
 * emit every member (defaulted values as JSON null) so merge-patch saves can clear them (UMA § 7.5).
 *
 * @return JsonElement The member value.
 */
internal fun SidebarState.sidebarJsonOrNull(): JsonElement {
	if (isAtDefaults) {
		return JsonNull
	}

	val (expandedPanels, collapsedPanels) = recordedFoldsOf(expandedByPanel) { panelId -> panelId }

	return buildJsonObject {
		put(OPEN_MEMBER, JsonPrimitive(visibility.choice))
		put(WIDTH_MEMBER, dpOrNull(width, SIDEBAR_DEFAULT_WIDTH))
		put(TAB_MEMBER, JsonPrimitive(activeTabId))
		put(EXPANDED_PANELS_MEMBER, expandedPanels)
		put(COLLAPSED_PANELS_MEMBER, collapsedPanels)
	}
}

/**
 * Restores sidebar state from [tree] after resetting to defaults, tolerating wrong types and clamping width
 * (UMA § 7.1).
 *
 * @param JsonObject? tree The member as the file held it, or null when it is absent or not an object.
 */
internal fun SidebarState.restoreSidebar(tree: JsonObject?) {
	reset()

	if (tree == null) {
		return
	}

	visibility.choice = booleanOf(tree, OPEN_MEMBER)
	width = positiveDpOf(tree[WIDTH_MEMBER], SIDEBAR_MIN_WIDTH, SIDEBAR_MAX_WIDTH) ?: SIDEBAR_DEFAULT_WIDTH
	activeTabId = stringOf(tree, TAB_MEMBER)
	restoreFoldStates(expandedByPanel, tree, EXPANDED_PANELS_MEMBER, COLLAPSED_PANELS_MEMBER)
}