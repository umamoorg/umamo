package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession

/**
 * Returns the brush displayed by [areaId] (cursor ring and HUD badge), or null if another tool currently owns the pointer.
 *
 * @param EditorSession session The session holding the armed brush.
 * @param String        areaId  The viewport area id.
 * @return BrushKind? The visible brush, or null when hidden or unarmed.
 */
@Composable
internal fun rememberShownBrush(session: EditorSession, areaId: String): BrushKind? {
	val armedBrush by session.armedBrush.collectAsState()
	val meshOperator by session.activeMeshOperator.collectAsState()
	val uvOperator by session.activeUvOperator.collectAsState()
	val selectTool by session.activeSelectTool.collectAsState()
	val zoomRegionArea by session.zoomRegionArmedArea.collectAsState()

	return armedBrush
		?.takeIf { armed -> armed.areaId == areaId && meshOperator == null && uvOperator == null && selectTool == null && zoomRegionArea != areaId }
		?.brush
}