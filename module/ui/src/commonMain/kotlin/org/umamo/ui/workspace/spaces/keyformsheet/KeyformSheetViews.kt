package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter

/**
 * The shell's keyform-sheet registry, or null outside an editor shell (previews, tests).
 *
 * Static because the holder instance never changes for a shell's lifetime; only its contents do.
 */
internal val LocalKeyformSheetViews = staticCompositionLocalOf<KeyformSheetViews?> { null }

/**
 * Command-surface callbacks exposed by one open keyform sheet area.
 *
 * @property Function selectedTracks Selection resolved against the current projection.
 * @property Function hasSelection   Whether any selected key is visible in this sheet.
 * @property Function frameAll       Resets the zoom window to the full domain.
 * @property Function armBoxSelect   Arms the box-select marquee.
 */
internal class KeyformSheetSurface(
	val selectedTracks: () -> List<Triple<KeyformTrackRef, Parameter, Int>>,
	val hasSelection: () -> Boolean,
	val frameAll: () -> Unit,
	val armBoxSelect: () -> Unit,
	/**
	 * Reports whether this sheet's box-select marquee is armed (used by the Escape ladder).
	 */
	val boxSelectArmed: () -> Boolean,
	val disarmBoxSelect: () -> Unit,
	/**
	 * Nudges the sheet's key selection by a fraction of each parameter's range and reconciles key indices.
	 */
	val nudgeSelection: (Float) -> Unit,
	/**
	 * Reports whether a pointer gesture is active on this sheet.
	 */
	val pointerHeld: () -> Boolean,
	/** Scrolls this sheet to reveal the given keys. */
	val reveal: (Set<TrackKeyRef>) -> Unit,
)

/**
 * Shell-wide registry of open keyform sheet areas, keyed by area id.
 * Commands register once at shell level and resolve the target sheet here at dispatch time.
 */
internal class KeyformSheetViews {
	private val surfacesByAreaId = LinkedHashMap<String, KeyformSheetSurface>()

	/**
	 * The one sheet with an armed box-select marquee, or null when none has one.
	 *
	 * Arming is a per-area affair but Escape is a shell-level key, so the ladder asks here rather than
	 * reaching into a space's private view state.  First match wins: two sheets can only both be armed if
	 * the user armed one, moved to the other and armed that too, and cancelling either is a fine answer.
	 *
	 * @return KeyformSheetSurface? The armed sheet, or null.
	 */
	fun armedBoxSelect(): KeyformSheetSurface? = surfacesByAreaId.values.firstOrNull { surface -> surface.boxSelectArmed() }

	/**
	 * Whether the pointer is held down on any sheet ([KeyformSheetSurface.pointerHeld]).
	 *
	 * @return Boolean True while it is.
	 */
	fun pointerHeld(): Boolean = surfacesByAreaId.values.any { surface -> surface.pointerHeld() }

	/**
	 * Scrolls to keys that a command made: in the sheet it was run over, or in every open sheet when it was run elsewhere.
	 *
	 * @param String?          areaId The area of the sheet the command was run over, or null.
	 * @param Set<TrackKeyRef> keys   The keys.
	 */
	fun reveal(areaId: String?, keys: Set<TrackKeyRef>) {
		val surfaces = surfacesByAreaId[areaId]?.let { surface -> listOf(surface) } ?: surfacesByAreaId.values.toList()
		surfaces.forEach { surface -> surface.reveal(keys) }
	}

	/**
	 * Registers [surface] as area [areaId]'s sheet.
	 *
	 * @param String              areaId  The hosting leaf's area id.
	 * @param KeyformSheetSurface surface The area's command surface.
	 */
	fun register(areaId: String, surface: KeyformSheetSurface) {
		surfacesByAreaId[areaId] = surface
	}

	/**
	 * Removes [surface] from [areaId], by identity - a replacement registered by a newer composition of
	 * the same area must not be torn down by the older one's dispose.
	 *
	 * @param String              areaId  The hosting leaf's area id.
	 * @param KeyformSheetSurface surface The surface the caller registered.
	 */
	fun unregister(areaId: String, surface: KeyformSheetSurface) {
		if (surfacesByAreaId[areaId] === surface) {
			surfacesByAreaId.remove(areaId)
		}
	}

	/**
	 * The sheet a VIEW command (frame all) acts on: the hovered sheet area when there is one, else the
	 * only open sheet.  Two sheets with neither hovered is genuinely ambiguous, so it resolves nothing.
	 *
	 * @param String? hoveredAreaId The last-touched keyform-sheet area, or null.
	 * @return KeyformSheetSurface? The acting sheet, or null.
	 */
	fun resolve(hoveredAreaId: String?): KeyformSheetSurface? =
		surfacesByAreaId[hoveredAreaId] ?: surfacesByAreaId.values.singleOrNull()

	/**
	 * The sheet a SELECTION command (delete, nudge) acts on: [resolve]'s answer, else the unique sheet
	 * that actually has keys selected - a selection is itself a statement about which sheet is meant.
	 *
	 * @param String? hoveredAreaId The last-touched keyform-sheet area, or null.
	 * @return KeyformSheetSurface? The acting sheet, or null.
	 */
	fun resolveForSelection(hoveredAreaId: String?): KeyformSheetSurface? =
		resolve(hoveredAreaId) ?: surfacesByAreaId.values.singleOrNull { surface -> surface.hasSelection() }
}