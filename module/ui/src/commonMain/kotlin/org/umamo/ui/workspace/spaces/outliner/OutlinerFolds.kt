package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.ui.workspace.AreaHub

/**
 * The shell's open outliners, or null outside an editor shell (previews, tests).  Each outliner registers its area;
 * the fold commands resolve one when they run.
 */
internal val LocalOutlinerFoldHub = staticCompositionLocalOf<OutlinerFoldHub?> { null }

/** The registry from an area id to its outliner's folds, which the fold commands act on. */
internal typealias OutlinerFoldHub = AreaHub<OutlinerFolds>

/**
 * What an outliner's row menu runs Expand Hierarchy and Collapse Hierarchy with.
 *
 * @property String      areaId  The area whose outliner is folded.
 * @property Set<String> nodeIds The rows whose hierarchies are folded.
 */
internal data class OutlinerFoldRequest(val areaId: String, val nodeIds: Set<String>)

/**
 * Folds and unfolds whole hierarchies of one open outliner.
 *
 * @property OutlinerViewState viewState The area's view state, which holds the folds.
 * @property Function          tree      Returns the whole tree, rows the filters hide included.
 */
internal class OutlinerFolds(private val viewState: OutlinerViewState, private val tree: () -> OutlinerNode) {
	/**
	 * Whether folding the hierarchies of [nodeIds] would do anything: never during a search, which shows every branch
	 * open, nor for rows with nothing under them.
	 *
	 * @param Set<String> nodeIds The rows.
	 * @return Boolean True when it would.
	 */
	fun canFold(nodeIds: Set<String>): Boolean = !viewState.searching && branchIdsUnder(tree(), nodeIds).isNotEmpty()

	/**
	 * Opens or closes [nodeIds] and every branch under them.  Closing leaves the puppet root open.
	 *
	 * @param Set<String> nodeIds The rows.
	 * @param Boolean     open    Whether the branches open.
	 */
	fun fold(nodeIds: Set<String>, open: Boolean) {
		val branchIds = branchIdsUnder(tree(), nodeIds)
		viewState.setFolds(if (open) branchIds else branchIds.filterNot { branchId -> branchId == OUTLINER_ROOT_ID }, open)
	}
}