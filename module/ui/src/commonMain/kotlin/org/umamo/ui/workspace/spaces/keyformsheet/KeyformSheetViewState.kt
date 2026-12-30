package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.tracks.TRACK_LABEL_COLUMN_DEFAULT_WIDTH
import org.umamo.ui.tracks.TRACK_LABEL_COLUMN_MAX_WIDTH
import org.umamo.ui.tracks.TRACK_LABEL_COLUMN_MIN_WIDTH
import org.umamo.ui.tracks.TrackWindow
import org.umamo.ui.workspace.PersistentSpaceState
import org.umamo.ui.workspace.editorstate.dpOrNull
import org.umamo.ui.workspace.editorstate.floatListOf
import org.umamo.ui.workspace.editorstate.positiveDpOf
import org.umamo.ui.workspace.editorstate.stringArrayOrNull
import org.umamo.ui.workspace.editorstate.stringListOf

/** The key this space's view state is stored under on its hosting area, and its member in an area block (UMA §7.3). */
internal const val KEYFORM_SHEET_VIEW_STATE_KEY = "keyformSheet"

/**
 * One lane of the sheet.  The row alone does not say which: a track keyed on two targeted parameters has a lane in both of
 * their sections.
 *
 * @property ParameterId parameterId The parameter of the section it is in.
 * @property String      rowKey      The key of its row there.
 */
internal data class SheetLane(val parameterId: ParameterId, val rowKey: String)

/**
 * Per-area view state for a keyform sheet (column width, fold state, search, filters, and zoom window).
 * Key selection lives on [org.umamo.edit.EditorSession.keySelection] so undo can restore it.
 */
internal class KeyformSheetViewState : PersistentSpaceState {
	/** The label column's width, dragged on the separator. */
	var labelColumnWidth: Dp by mutableStateOf(TRACK_LABEL_COLUMN_DEFAULT_WIDTH)

	/** The group rows whose tracks are shown. */
	var expandedKeys: Set<String> by mutableStateOf(emptySet())

	/**
	 * Whether [expandedKeys] has been initialized once with all groups open.
	 */
	var seeded: Boolean = false

	/**
	 * Collapsed parameter section ids.  Stored as collapsed so newly targeted parameters open by default.
	 */
	var collapsedParameters: Set<ParameterId> by mutableStateOf(emptySet())

	/**
	 * Normalized visible domain slice shared across all sections in this sheet.
	 */
	var window: TrackWindow by mutableStateOf(TrackWindow.Full)

	/** Whether a box-select marquee is awaiting its drag. */
	var boxSelectArmed: Boolean by mutableStateOf(false)

	/**
	 * In-flight clamped group drag fraction, or null when idle.
	 * Null is distinct from `0f`, which indicates a drag clamped at the parameter boundary.
	 */
	var dragPreviewFraction: Float? by mutableStateOf(null)

	/** Whether the pointer is held down on the sheet (read non-reactively by commands). */
	var pointerHeld: Boolean = false

	/**
	 * Last reported window-coordinate bounds per lane for marquee hit-testing.
	 * Plain map so layout updates do not trigger recomposition.
	 */
	val laneBounds: MutableMap<SheetLane, Rect> = mutableMapOf()

	/** The name-search query; blank lists every track. */
	var query: String by mutableStateOf("")

	/** Whether a search is on.  It shows every section and group open, and leaves the folds as they were. */
	val searching: Boolean get() = query.isNotBlank()

	/** The parameter sections shown folded: [collapsedParameters], or none during a search. */
	val foldedSections: Set<ParameterId> get() = if (searching) emptySet() else collapsedParameters

	/** Whether GEOMETRY tracks are listed. */
	var showGeometry: Boolean by mutableStateOf(true)

	/** Whether CHANNEL tracks (opacity, draw order, the colors, the flips) are listed. */
	var showChannels: Boolean by mutableStateOf(true)

	/** Whether BLEND-SHAPE tracks are listed. */
	var showBlendShapes: Boolean by mutableStateOf(true)

	/** Whether every track kind is shown - what the header's funnel glyph reports. */
	val isUnfiltered: Boolean get() = showGeometry && showChannels && showBlendShapes

	/**
	 * The group rows of [projections] shown open: [expandedKeys], or every one of them during a search.
	 *
	 * @param List<KeyformSheetProjection> projections The sections' tracks.
	 * @return Set<String> The open group row keys.
	 */
	fun openGroupsIn(projections: List<KeyformSheetProjection>): Set<String> =
		if (searching) projections.flatMap { projection -> projection.groupRowKeys }.toSet() else expandedKeys

	/**
	 * Toggles the fold of the group row [rowKey]; ignored while searching so hidden folds are not recorded.
	 *
	 * @param String rowKey The group row's key.
	 */
	fun toggleGroup(rowKey: String) {
		if (searching) {
			return
		}

		expandedKeys = if (rowKey in expandedKeys) expandedKeys - rowKey else expandedKeys + rowKey
	}

	/**
	 * Toggles the fold of [parameterId]'s section; ignored while searching, as [toggleGroup] is.
	 *
	 * @param ParameterId parameterId The section's parameter.
	 */
	fun toggleSection(parameterId: ParameterId) {
		if (searching) {
			return
		}

		collapsedParameters = if (parameterId in collapsedParameters) collapsedParameters - parameterId else collapsedParameters + parameterId
	}

	/**
	 * The keyform sheet's member of its area block.  The marquee arm, the drag preview, the held pointer, and
	 * the lane bounds are a gesture in flight and layout bookkeeping, so they are not written, and neither is the search.
	 *
	 * @return JsonObject The member, every known key named.
	 */
	override fun toJson(): JsonObject =
		buildJsonObject {
			// UMA §7.3: `expanded` is exactly the group rows shown, and is absent until the sheet has seeded itself
			// with every group open - an unseeded sheet has no fold state of its own to save.
			put("expanded", if (seeded) JsonArray(expandedKeys.sorted().map(::JsonPrimitive)) else JsonNull)
			put("collapsedParameters", stringArrayOrNull(collapsedParameters.map { parameterId -> parameterId.raw }))
			put("hidden", stringArrayOrNull(listOfNotNull("geometry".takeUnless { showGeometry }, "channels".takeUnless { showChannels }, "blendShapes".takeUnless { showBlendShapes })))
			put("window", if (window == TrackWindow.Full) JsonNull else JsonArray(listOf(JsonPrimitive(window.start), JsonPrimitive(window.end))))
			put("labelColumnWidth", dpOrNull(labelColumnWidth, TRACK_LABEL_COLUMN_DEFAULT_WIDTH))
		}

	/**
	 * Takes the keyform sheet state a document was saved with.  A saved fold state counts as the seed, so the
	 * open-everything pass a fresh sheet runs does not overwrite it.
	 *
	 * @param JsonObject tree The member as the file held it.
	 */
	override fun restore(tree: JsonObject) {
		stringListOf(tree, "expanded")?.let { groupKeys ->
			expandedKeys = groupKeys.toSet()
			seeded = true
		}
		collapsedParameters = stringListOf(tree, "collapsedParameters").orEmpty().map(::ParameterId).toSet()
		val hidden = stringListOf(tree, "hidden").orEmpty()
		showGeometry = "geometry" !in hidden
		showChannels = "channels" !in hidden
		showBlendShapes = "blendShapes" !in hidden
		// UMA §7.3: `window` is [start, end] with 0 <= start < end <= 1; anything else keeps the whole domain.
		window = floatListOf(tree, "window", 2)?.takeIf { (start, end) -> start >= 0f && end <= 1f && start < end }?.let { (start, end) -> TrackWindow(start, end) } ?: TrackWindow.Full
		labelColumnWidth = positiveDpOf(tree["labelColumnWidth"], TRACK_LABEL_COLUMN_MIN_WIDTH, TRACK_LABEL_COLUMN_MAX_WIDTH) ?: TRACK_LABEL_COLUMN_DEFAULT_WIDTH
	}
}