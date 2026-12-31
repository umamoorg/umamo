package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession

/**
 * The brush a viewport shows, as its ring and in the badge at the top: the one armed there, or none while another tool
 * has the pointer, under which the brush stays armed.
 *
 * @param EditorSession session The session the brush is armed in.
 * @param String        areaId  The viewport.
 * @return BrushKind? The brush, or null when none is shown.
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