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
 * The keyform sheet's per-area view state: the label column's width, which groups are open, the zoom window.
 *
 * On the AreaScope rather than the session because these are how one area is LOOKING at the rig, not what
 * the rig is - two sheets side by side may reasonably be folded differently, and none of it belongs in undo.
 *
 * The selected keys are the exception: undo restores session state, so a selection that undo is meant to
 * bring back has to be session state, and that outranks letting two sheets disagree about what is selected.
 * They are EditorSession.keySelection, alongside the object, mesh, and parameter selections.
 */
internal class KeyformSheetViewState : PersistentSpaceState {
	/** The label column's width, dragged on the separator. */
	var labelColumnWidth: Dp by mutableStateOf(TRACK_LABEL_COLUMN_DEFAULT_WIDTH)

	/** The group rows whose tracks are shown. */
	var expandedKeys: Set<String> by mutableStateOf(emptySet())

	/**
	 * Whether [expandedKeys] has been seeded yet.
	 *
	 * A fresh sheet opens with every group expanded (an all-collapsed sheet looks identical to one with
	 * nothing keyed), but "collapse everything" has to stay reachable - so the seed happens ONCE rather
	 * than whenever the set is empty.
	 */
	var seeded: Boolean = false

	/**
	 * The parameter sections folded away.
	 *
	 * COLLAPSED rather than expanded, so a section that appears later (targeting a second parameter) opens
	 * rather than arriving invisible.  Sections matter for a linked pad, where one parameter's tracks can
	 * bury the other's.
	 */
	var collapsedParameters: Set<ParameterId> by mutableStateOf(emptySet())

	/**
	 * The visible slice of every section's domain.
	 *
	 * ONE window for the whole area, normalized, so zooming works like a timeline's: every track and both
	 * of a linked pad's sections move together.  Per-track zoom would make comparing two rows - the reason
	 * the sheet exists - impossible.
	 */
	var window: TrackWindow by mutableStateOf(TrackWindow.Full)

	/** Whether a box-select marquee is awaiting its drag. */
	var boxSelectArmed: Boolean by mutableStateOf(false)

	/**
	 * The in-flight group drag, as a signed fraction of each dragged key's parameter range, or NULL when
	 * no group drag is in flight.
	 *
	 * Null rather than 0f for "none", because 0f is a real state: a group whose most constrained member is
	 * already at its parameter's end clamps the whole drag to a standstill, and the mark under the hand
	 * has to stop with the rest rather than run on to the pointer and snap back on release.
	 *
	 * Held on the SHEET rather than in the lane that owns the gesture because the selection it previews
	 * spans rows and sections, and a lane knows only its own marks.  Already clamped to the group's most
	 * constrained member (`limitedDragFraction`), so what is drawn is what the release will commit.
	 */
	var dragPreviewFraction: Float? by mutableStateOf(null)

	/** Whether the pointer is held down on the sheet.  Read only as a command is offered or run, so not observed. */
	var pointerHeld: Boolean = false

	/**
	 * Where each lane sits, in WINDOW coordinates, so a marquee drawn over the whole scrolling sheet can
	 * say which rows it crossed without either side knowing the other's scroll offset.
	 *
	 * A plain map rather than snapshot state: it is written during layout and only ever read when a
	 * marquee is released, so observing it would recompose the sheet on every scroll for nothing.
	 */
	val laneBounds: MutableMap<SheetLane, Rect> = mutableMapOf()

	/** Whether GEOMETRY tracks are listed. */
	var showGeometry: Boolean by mutableStateOf(true)

	/** Whether CHANNEL tracks (opacity, draw order, the colors, the flips) are listed. */
	var showChannels: Boolean by mutableStateOf(true)

	/** Whether BLEND-SHAPE tracks are listed. */
	var showBlendShapes: Boolean by mutableStateOf(true)

	/** Whether every track kind is shown - what the header's funnel glyph reports. */
	val isUnfiltered: Boolean get() = showGeometry && showChannels && showBlendShapes

	/**
	 * The keyform sheet's member of its area block.  The marquee arm, the drag preview, the held pointer, and
	 * the lane bounds are a gesture in flight and layout bookkeeping, so they are not written.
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