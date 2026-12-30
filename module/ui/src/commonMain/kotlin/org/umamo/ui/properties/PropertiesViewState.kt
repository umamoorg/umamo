package org.umamo.ui.properties

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.umamo.ui.workspace.PersistentSpaceState
import org.umamo.ui.workspace.editorstate.finiteFloatOf
import org.umamo.ui.workspace.editorstate.stringArrayOrNull
import org.umamo.ui.workspace.editorstate.stringListOf
import org.umamo.ui.workspace.editorstate.stringOf

/** The AreaScope.spaceState key the Properties panel parks its view state under, and its member in an area block (UMA §7.3). */
internal const val PROPERTIES_VIEW_STATE_KEY = "properties"

/**
 * The view state of the Properties area a row is rendering in, or null outside one (previews, tests), where a row
 * keeps such state to itself.
 */
internal val LocalPropertiesViewState = compositionLocalOf<PropertiesViewState?> { null }

/**
 * Per-area view state shared between the Properties header search and body via `AreaScope.spaceState`.
 * Saved documents persist the active tab, folded sections, and relation list heights (UMA §7.3),
 * excluding the search query.
 */
internal class PropertiesViewState : PersistentSpaceState {
	/** The header search query; blank shows every section. */
	var query by mutableStateOf("")

	/** The tab the user last selected; clamped to a visible tab at render time. */
	var activeTab by mutableStateOf(PropertyTabId.Document)

	/** Per-section expanded state keyed by section id; absent entries default to expanded. */
	val expandedSections = mutableStateMapOf<String, Boolean>()

	/**
	 * Dragged heights of relation lists keyed by list name ("maskedBy").  Stored here so heights survive
	 * tab changes, section folds, and selection changes; absent entries use the default height.
	 */
	val listHeights = mutableStateMapOf<String, Dp>()

	/**
	 * The Properties panel's member of its area block.
	 *
	 * @return JsonObject The member, every known key named.
	 */
	override fun toJson(): JsonObject =
		buildJsonObject {
			put("tab", if (activeTab == PropertyTabId.Document) JsonNull else JsonPrimitive(propertyTabWireName(activeTab)))
			put("collapsedSections", stringArrayOrNull(expandedSections.filterValues { open -> !open }.keys))
			// UMA §7.3: keyed by a fixed list name, not an object id, so an object is safe under the merge (UMA §7.5).
			// A null for the whole member clears every height at once when none is held.
			put("listHeights", if (listHeights.isEmpty()) JsonNull else buildJsonObject { listHeights.keys.sorted().forEach { listName -> put(listName, JsonPrimitive(listHeights.getValue(listName).value)) } })
		}

	/**
	 * Takes the Properties state a document was saved with.
	 *
	 * @param JsonObject tree The member as the file held it.
	 */
	override fun restore(tree: JsonObject) {
		activeTab = stringOf(tree, "tab")?.let { wireName -> PropertyTabId.entries.firstOrNull { tab -> propertyTabWireName(tab) == wireName } } ?: PropertyTabId.Document
		expandedSections.clear()
		stringListOf(tree, "collapsedSections")?.forEach { sectionId -> expandedSections[sectionId] = false }
		listHeights.clear()
		(tree["listHeights"] as? JsonObject)?.forEach { (listName, height) ->
			finiteFloatOf(height)?.takeIf { value -> value > 0f }?.let { value -> listHeights[listName] = value.dp }
		}
	}
}

/**
 * A Properties tab's name in the editor entry.
 *
 * @param PropertyTabId tab The tab.
 * @return String The wire name.
 */
internal fun propertyTabWireName(tab: PropertyTabId): String =
	// UMA §7.3: properties `tab`.
	when (tab) {
		PropertyTabId.Document -> "document"
		PropertyTabId.Object -> "object"
		PropertyTabId.Data -> "data"
	}