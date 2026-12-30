package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.workspace.PersistentSpaceState
import org.umamo.ui.workspace.editorstate.booleanOf
import org.umamo.ui.workspace.editorstate.recordedFoldsOf
import org.umamo.ui.workspace.editorstate.stringArrayOrNull
import org.umamo.ui.workspace.editorstate.stringListOf

/** The AreaScope.spaceState key the parameters panel parks its view state under, and its member in an area block (UMA §7.3). */
internal const val PARAMETERS_VIEW_STATE_KEY = "parameters"

/**
 * Per-area parameters panel view state parked on `AreaScope.spaceState`.  Persists folds, open range
 * editors, and the selection filter (UMA §7.3), excluding transient search and inline-rename state.
 */
internal class ParametersViewState : PersistentSpaceState {
	/** Name or id search query (not persisted). */
	var query by mutableStateOf("")

	/** Whether a search is running; forces all groups open and disables header folding. */
	val searching: Boolean get() = query.isNotBlank()

	/**
	 * Islands with an open range editor, keyed by primary parameter id (horizontal member for a pad)
	 * so state survives link/unlink row-identity changes.
	 */
	val openRangeEditors = mutableStateMapOf<ParameterId, Boolean>()

	/**
	 * Group expansion state keyed by group id; absent entries fall back to `initiallyOpen`.
	 * Stored here so folds survive model edits that mint a new [org.umamo.runtime.model.PuppetModel].
	 */
	val expandedGroups = mutableStateMapOf<ParameterGroupId, Boolean>()

	/** Group currently being renamed inline, or null. */
	var renamingGroupId: ParameterGroupId? by mutableStateOf(null)

	/** Parameter currently being renamed inline, or null (mutually exclusive with [renamingGroupId]). */
	var renamingParameterId: ParameterId? by mutableStateOf(null)

	/** When true, restricts the list to parameters affecting the current selection (inert when empty). */
	var showOnlySelected: Boolean by mutableStateOf(false)

	/**
	 * The parameters panel's member of its area block.
	 *
	 * @return JsonObject The member, every known key named.
	 */
	override fun toJson(): JsonObject =
		buildJsonObject {
			// UMA §7.3: a group the rigger opened or closed; any other group follows its initiallyOpen (UMA §4.3).
			val (expandedGroupIds, collapsedGroupIds) = recordedFoldsOf(expandedGroups) { groupId -> groupId.raw }
			put("expandedGroups", expandedGroupIds)
			put("collapsedGroups", collapsedGroupIds)
			put("openRangeEditors", stringArrayOrNull(openRangeEditors.filterValues { open -> open }.keys.map { parameterId -> parameterId.raw }))
			put("onlySelected", if (showOnlySelected) JsonPrimitive(true) else JsonNull)
		}

	/**
	 * Takes the parameters state a document was saved with.
	 *
	 * @param JsonObject tree The member as the file held it.
	 */
	override fun restore(tree: JsonObject) {
		expandedGroups.clear()
		stringListOf(tree, "expandedGroups")?.forEach { raw -> expandedGroups[ParameterGroupId(raw)] = true }
		stringListOf(tree, "collapsedGroups")?.forEach { raw -> expandedGroups[ParameterGroupId(raw)] = false }
		openRangeEditors.clear()
		stringListOf(tree, "openRangeEditors")?.forEach { raw -> openRangeEditors[ParameterId(raw)] = true }
		showOnlySelected = booleanOf(tree, "onlySelected") ?: false
	}
}