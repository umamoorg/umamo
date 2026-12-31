package org.umamo.ui.viewport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import org.umamo.edit.AreaPointerUse
import org.umamo.edit.EditorSession
import org.umamo.edit.areaPointerUse

/**
 * Returns the current [AreaPointerUse] for [areaId] as composition state so chrome recomposes when
 * a gesture starts or ends.
 *
 * @param EditorSession? session The session whose tool latches are read, or null with no document open.
 * @param String         areaId  The queried area id.
 * @return AreaPointerUse Pointer availability in [areaId], or [AreaPointerUse.Free] with no session.
 */
@Composable
internal fun rememberAreaPointerUse(session: EditorSession?, areaId: String): AreaPointerUse {
	if (session == null) {
		return AreaPointerUse.Free
	}

	val meshOperator = session.activeMeshOperator.collectAsState().value
	val objectOperator = session.activeObjectOperator.collectAsState().value
	val uvOperator = session.activeUvOperator.collectAsState().value
	val selectTool = session.activeSelectTool.collectAsState().value
	val viewportGestureActive = session.viewportGestureActive.collectAsState().value
	val zoomRegionArmedArea = session.zoomRegionArmedArea.collectAsState().value
	val armedBrush = session.armedBrush.collectAsState().value

	return areaPointerUse(
		areaId = areaId,
		// The same precedence as the session's activeOperator; at most one of the three runs at a time.
		operatorAreaId = (meshOperator ?: objectOperator ?: uvOperator)?.areaId,
		selectToolAreaId = selectTool?.areaId,
		viewportGestureActive = viewportGestureActive,
		zoomRegionArmedAreaId = zoomRegionArmedArea,
		brushAreaId = armedBrush?.areaId,
	)
}

/**
 * Whether any gesture is live anywhere in the window.  Context menus stay closed while true so a right press
 * belongs to the active gesture.  An armed brush with no active stroke does not count, leaving
 * right-click free for the context menu.
 *
 * @param EditorSession? session The session whose latches are read, or null with no document open.
 * @return Boolean True when a gesture is live; false with no session.
 */
@Composable
internal fun rememberAnyGestureLive(session: EditorSession?): Boolean {
	if (session == null) {
		return false
	}

	val meshOperator = session.activeMeshOperator.collectAsState().value
	val objectOperator = session.activeObjectOperator.collectAsState().value
	val uvOperator = session.activeUvOperator.collectAsState().value
	val selectTool = session.activeSelectTool.collectAsState().value
	val viewportGestureActive = session.viewportGestureActive.collectAsState().value
	val zoomRegionArmedArea = session.zoomRegionArmedArea.collectAsState().value
	val pieMenu = session.activePieMenu.collectAsState().value
	val parameterChoice = session.pendingParameterChoice.collectAsState().value

	return meshOperator != null ||
		objectOperator != null ||
		uvOperator != null ||
		selectTool != null ||
		viewportGestureActive ||
		zoomRegionArmedArea != null ||
		pieMenu != null ||
		parameterChoice != null
}