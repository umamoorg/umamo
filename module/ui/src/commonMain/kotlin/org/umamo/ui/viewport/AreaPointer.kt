package org.umamo.ui.viewport

import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Records the pointer's last local pixel position into [pointer] using a non-consuming Initial-pass observer.
 * Kept on the viewport host so pointer-addressed requests work even when overlays are unmounted.
 *
 * @param String               areaId  The hosting area.
 * @param MutableState<Offset> pointer The record to write.
 * @return Modifier This modifier with the observer attached.
 */
internal fun Modifier.tracksAreaPointer(areaId: String, pointer: MutableState<Offset>): Modifier =
	pointerInput(areaId, pointer) {
		awaitPointerEventScope {
			while (true) {
				val event = awaitPointerEvent(PointerEventPass.Initial)
				event.changes.firstOrNull()?.let { change -> pointer.value = change.position }
			}
		}
	}