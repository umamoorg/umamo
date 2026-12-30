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
 *                             because its parameter is not targeted or the filters hide its track, is in none.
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
 * Opens the sections and groups that [found] is in, and pans a zoomed sheet to the keys.  During a search they are
 * open already, and their folds are left alone.
 *
 * @param List<KeysInSection> found Where the keys are, in one section or more.
 */
internal fun KeyformSheetViewState.openTo(found: List<KeysInSection>) {
	val fractions = found.flatMap { section -> section.fractions }

	if (!searching) {
		collapsedParameters = collapsedParameters - found.map { section -> section.parameterId }.toSet()
		expandedKeys = expandedKeys + found.flatMap { section -> section.groupRowKeys }
	}

	window = window.pannedToShow(fractions.min(), fractions.max())
}

/**
 * Returns the vertical rect covering a section's key tracks (including the first group header if it fits).
 *
 * @param KeysInSection section        Section and its keys.
 * @param Set<String>   expandedKeys   Expanded group row keys.
 * @param Int           viewportHeight Visible sheet height in pixels.
 * @return Rect Target rect in pixels relative to the section ruler.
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
 * Returns a callback that expands, pans to, and scrolls to the given keys once the sheet reflects
 * the current session model.
 *
 * @param EditorSession?        session     Editing session, or null.
 * @param KeyformSheetViewState viewState   Area view state.
 * @param List                  projections Targeted parameters and their projections.
 * @param ScrollState           scrollState Sheet vertical scroll state.
 * @param Map                   sections    Per-section [BringIntoViewRequester] map.
 * @return Function Callback revealing the given keys.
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
			// Wait until the sheet composes with the session's latest model snapshot.
			snapshotFlow { currentPuppet.value }.first { puppet -> puppet === session?.model?.value }
			val found = keysBySection(keys, currentProjections.value)
			val section = found.firstOrNull() ?: return@collectLatest
			viewState.openTo(found)
			// Wait two frames so newly expanded rows compose and receive layout bounds.
			withFrameNanos {}
			withFrameNanos {}

			val tracks = currentDensity.value.partToShow(section, viewState.openGroupsIn(listOf(section.projection)), scrollState.viewportSize)
			sections[section.parameterId]?.bringIntoView(tracks)
		}
	}

	return remember(requests) { { keys -> requests.tryEmit(keys) } }
}