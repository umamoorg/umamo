package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.umamo.ui.workspace.PersistentSpaceState
import org.umamo.ui.workspace.editorstate.foldDeviationsOf
import org.umamo.ui.workspace.editorstate.restoreFoldStates
import org.umamo.ui.workspace.editorstate.stringArrayOrNull
import org.umamo.ui.workspace.editorstate.stringListOf

/** The AreaScope.spaceState key the outliner parks its view state under, and its member in an area block (UMA §7.3). */
internal const val OUTLINER_VIEW_STATE_KEY = "outliner"

/**
 * Per-area outliner search, filter, and branch-fold state shared between the header and body via
 * `AreaScope.spaceState`.  Persists everything except the search query (UMA §7.3).
 */
internal class OutlinerViewState : PersistentSpaceState {
	/** The name-search query; blank shows the whole tree. */
	var query by mutableStateOf("")

	/**
	 * Whether a search is running.  While one is, every branch shows open and a press on a chevron folds
	 * nothing.
	 */
	val searching: Boolean get() = query.isNotBlank()

	/**
	 * Branch open state keyed by stable node id; absent ids fall back to [outlinerOpensByDefault].
	 */
	val expanded = mutableStateMapOf<String, Boolean>()

	/** Whether part rows are shown. */
	var showParts by mutableStateOf(true)

	/** Whether drawable rows are shown. */
	var showDrawables by mutableStateOf(true)

	/** Whether the Deformers hierarchy is shown. */
	var showDeformers by mutableStateOf(true)

	/** Whether the pointer restriction indicator column renders on the rows. */
	var showSelectableColumn by mutableStateOf(true)

	/** Whether the eye restriction indicator column renders on the rows. */
	var showVisibilityColumn by mutableStateOf(true)

	val isUnfiltered: Boolean get() = showParts && showDrawables && showDeformers

	/**
	 * Whether the branch [nodeId] is open.
	 *
	 * @param String nodeId The outliner node id.
	 * @return Boolean True when open.
	 */
	fun isOpen(nodeId: String): Boolean = expanded[nodeId] ?: outlinerOpensByDefault(nodeId)

	/**
	 * Toggles the fold state of [nodeId]; ignored while searching so hidden folds are not recorded.
	 *
	 * @param String nodeId The outliner node id.
	 */
	fun toggleFold(nodeId: String) {
		if (searching) {
			return
		}

		expanded[nodeId] = !isOpen(nodeId)
	}

	/**
	 * Opens or closes every branch of [nodeIds]; ignored while searching, as [toggleFold] is.
	 *
	 * @param Collection<String> nodeIds The outliner node ids.
	 * @param Boolean            open    Whether they open.
	 */
	fun setFolds(nodeIds: Collection<String>, open: Boolean) {
		if (searching) {
			return
		}

		nodeIds.forEach { nodeId -> expanded[nodeId] = open }
	}

	/**
	 * Opens [nodeId] if closed without inserting a redundant entry when already open.  Writes even
	 * during a search so reveals and drops persist after the search clears.
	 *
	 * @param String nodeId The outliner node id.
	 */
	fun open(nodeId: String) {
		if (!isOpen(nodeId)) {
			expanded[nodeId] = true
		}
	}

	/**
	 * The outliner's member of its area block.
	 *
	 * @return JsonObject The member, every known key named.
	 */
	override fun toJson(): JsonObject {
		// UMA §7.3: the fold state is two arrays of node ids, the deviations from "only the root is open".
		val (opened, closed) = foldDeviationsOf(expanded, ::outlinerOpensByDefault)

		return buildJsonObject {
			put("expanded", opened)
			put("collapsed", closed)
			// UMA §7.3: `hidden` names the row kinds filtered out, `hiddenColumns` the restriction columns switched off.
			put("hidden", stringArrayOrNull(listOfNotNull("parts".takeUnless { showParts }, "drawables".takeUnless { showDrawables }, "deformers".takeUnless { showDeformers })))
			put("hiddenColumns", stringArrayOrNull(listOfNotNull("selectable".takeUnless { showSelectableColumn }, "visibility".takeUnless { showVisibilityColumn })))
		}
	}

	/**
	 * Takes the outliner state a document was saved with.
	 *
	 * @param JsonObject tree The member as the file held it.
	 */
	override fun restore(tree: JsonObject) {
		restoreFoldStates(expanded, tree, "expanded", "collapsed")
		val hidden = stringListOf(tree, "hidden").orEmpty()
		showParts = "parts" !in hidden
		showDrawables = "drawables" !in hidden
		showDeformers = "deformers" !in hidden
		val hiddenColumns = stringListOf(tree, "hiddenColumns").orEmpty()
		showSelectableColumn = "selectable" !in hiddenColumns
		showVisibilityColumn = "visibility" !in hiddenColumns
	}
}

/**
 * Whether an outliner branch is open when nothing is recorded for it: only the root is.
 *
 * @param String nodeId The outliner node id.
 * @return Boolean True for the root.
 */
internal fun outlinerOpensByDefault(nodeId: String): Boolean = nodeId == OUTLINER_ROOT_ID