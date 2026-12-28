package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import org.umamo.edit.EditorSession
import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.tracks.TrackAxis
import org.umamo.ui.tracks.flattenTrackRows
import org.umamo.ui.tracks.trackLineTop

/**
 * Where one section shows some of the keys to be shown.
 *
 * @property ParameterId            parameterId  The section's parameter.
 * @property KeyformSheetProjection projection   The section's tracks.
 * @property Set<String>            groupRowKeys The group rows the keys are under, in the order they are listed.
 * @property Set<String>            trackRowKeys The track rows the keys are on, in the order they are listed.
 * @property List<Float>            fractions    How far along the parameter's range each key is.
 */
internal class KeysInSection(
	val parameterId: ParameterId,
	val projection: KeyformSheetProjection,
	val groupRowKeys: Set<String>,
	val trackRowKeys: Set<String>,
	val fractions: List<Float>,
)

/**
 * Finds [keys] in the sheet.
 *
 * @param Set<TrackKeyRef> keys        The keys.
 * @param List             projections Each targeted parameter and its tracks.
 * @return List<KeysInSection> The sections that list any of them, in the order they are shown.  A key that no section lists,
 *   because its parameter is not targeted or the filters hide its track, is in none.
 */
internal fun keysBySection(keys: Set<TrackKeyRef>, projections: List<Pair<Parameter, KeyformSheetProjection>>): List<KeysInSection> =
	projections.mapNotNull { (parameter, projection) ->
		val (domainStart, domainEnd) = parameterDomain(parameter)
		val domain = TrackAxis(domainStart, domainEnd)
		val groupRowKeys = LinkedHashSet<String>()
		val trackRowKeys = LinkedHashSet<String>()
		val fractions = ArrayList<Float>()

		for (group in projection.rows) {
			for (track in group.children) {
				for ((keyIndex, position) in track.marks) {
					if (TrackKeyRef(parameter.id, track.key, keyIndex) in keys) {
						groupRowKeys.add(group.key)
						trackRowKeys.add(track.key)
						fractions.add(domain.fractionOf(position))
					}
				}
			}
		}

		if (trackRowKeys.isEmpty()) null else KeysInSection(parameter.id, projection, groupRowKeys, trackRowKeys, fractions)
	}

/**
 * Opens the sections and groups that [found] is in, and pans a zoomed sheet to the keys.
 *
 * @param List<KeysInSection> found Where the keys are, in one section or more.
 */
internal fun KeyformSheetViewState.openTo(found: List<KeysInSection>) {
	val fractions = found.flatMap { section -> section.fractions }
	collapsedParameters = collapsedParameters - found.map { section -> section.parameterId }.toSet()
	expandedKeys = expandedKeys + found.flatMap { section -> section.groupRowKeys }
	window = window.pannedToShow(fractions.min(), fractions.max())
}

/**
 * The part of a section to scroll to: the tracks its keys are on, from the first to the last, with the name of the first
 * one's object above them if there is room.  When there is no room for all the tracks, it is as many as fit from the first one on.
 *
 * @param KeysInSection section        The section and its keys.
 * @param Set<String>   expandedKeys   The open group rows.
 * @param Int           viewportHeight How much of the sheet can be seen at once, in pixels.
 * @return Rect The part, in pixels from the top of the section's ruler.
 */
private fun Density.partToShow(section: KeysInSection, expandedKeys: Set<String>, viewportHeight: Int): Rect {
	val rowKeys = flattenTrackRows(section.projection.rows, expandedKeys).map { line -> line.row.key }
	val nameTop = trackLineTop(rowKeys.indexOf(section.groupRowKeys.first()))
	val firstTrackTop = trackLineTop(rowKeys.indexOf(section.trackRowKeys.first()))
	val lastTrackBottom = trackLineTop(rowKeys.indexOf(section.trackRowKeys.last()) + 1)
	val top = if (lastTrackBottom - nameTop <= viewportHeight) nameTop else firstTrackTop

	return Rect(left = 0f, top = top.toFloat(), right = 1f, bottom = minOf(lastTrackBottom, top + viewportHeight).toFloat())
}

/**
 * What shows keys in the sheet: it opens the sections and groups they are in, pans a zoomed sheet to them, and scrolls to
 * the tracks of the first section that has any.  It scrolls no further than it takes to show those tracks under the name of
 * their object, or as many of them as fit, from the first one on.
 *
 * It can be handed the keys of an edit that was only just made, which reach the sheet some frames later.
 *
 * @param EditorSession?        session     The editing session, or null with none, which shows nothing.
 * @param KeyformSheetViewState viewState   The area's view state.
 * @param List                  projections Each targeted parameter and its tracks.
 * @param ScrollState           scrollState The sheet's vertical scroll.
 * @param Map                   sections    What scrolls to a part of each section's tracks.
 * @return Function Shows the keys it is given.
 */
@Composable
internal fun rememberKeyReveal(
	session: EditorSession?,
	viewState: KeyformSheetViewState,
	projections: List<Pair<Parameter, KeyformSheetProjection>>,
	scrollState: ScrollState,
	sections: Map<ParameterId, BringIntoViewRequester>,
): (Set<TrackKeyRef>) -> Unit {
	val requests = remember { MutableSharedFlow<Set<TrackKeyRef>>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }
	val currentPuppet = rememberUpdatedState(LocalPuppet.current)
	val currentProjections = rememberUpdatedState(projections)
	val currentDensity = rememberUpdatedState(LocalDensity.current)

	LaunchedEffect(session, viewState) {
		requests.collectLatest { keys ->
			// Until the sheet has composed with the model the keys are in, its rows are the ones from before the edit.
			snapshotFlow { currentPuppet.value }.first { puppet -> puppet === session?.model?.value }
			val found = keysBySection(keys, currentProjections.value)
			val section = found.firstOrNull() ?: return@collectLatest
			viewState.openTo(found)
			// The rows opened just now are composed in the next frame, and have their place by the one after it.
			withFrameNanos {}
			withFrameNanos {}

			val tracks = currentDensity.value.partToShow(section, viewState.expandedKeys, scrollState.viewportSize)
			sections[section.parameterId]?.bringIntoView(tracks)
		}
	}

	return remember(requests) { { keys -> requests.tryEmit(keys) } }
}