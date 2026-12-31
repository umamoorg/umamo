package org.umamo.ui.sidebar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.ActiveSelectTool
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.titleInEffect
import org.umamo.ui.kit.Text
import org.umamo.ui.properties.MutedNote
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.viewport.labelResource

/**
 * Renders the Tool tab's Active Tool panel for the active transform or armed tool in this
 * sidebar's area, including brush settings when a brush is armed, or a hint when idle.
 *
 * @param SidebarContext context The sidebar's context.
 */
@Composable
internal fun ActiveToolPanel(context: SidebarContext) {
	val session = context.session
	val selectTool = session?.activeSelectTool?.collectAsState()?.value
	val meshOperator = session?.activeMeshOperator?.collectAsState()?.value
	val uvOperator = session?.activeUvOperator?.collectAsState()?.value
	val objectOperator = session?.activeObjectOperator?.collectAsState()?.value
	val zoomRegionArea = session?.zoomRegionArmedArea?.collectAsState()?.value
	val circleHere = selectTool is ActiveSelectTool.Circle && selectTool.areaId == context.areaId
	val armedHere = session?.armedBrush?.collectAsState()?.value?.takeIf { armed -> armed.areaId == context.areaId }
	val toolName =
		when {
			meshOperator != null && meshOperator.areaId == context.areaId -> stringResource(meshOperator.kind.labelResource())
			uvOperator != null && uvOperator.areaId == context.areaId -> stringResource(uvOperator.kind.labelResource())
			objectOperator != null && objectOperator.areaId == context.areaId -> stringResource(objectOperator.kind.labelResource())
			selectTool is ActiveSelectTool.BoxArmed && selectTool.areaId == context.areaId -> stringResource(Res.string.cmd_mesh_box_select)
			circleHere -> stringResource(Res.string.cmd_mesh_circle_select)
			zoomRegionArea == context.areaId -> stringResource(Res.string.cmd_view_zoom_region)
			else -> null
		}

	if (toolName != null) {
		ToolName(toolName)

		if (circleHere) {
			CircleSelectSettingsRows()
		}

		return
	}

	// An armed brush persists beneath temporary tools and reclaims the panel once they finish.
	if (armedHere == null) {
		MutedNote(Res.string.sidebar_tool_settings_hint)

		return
	}

	LocalCommands.current.titleInEffect(CommandFamily.Brush)?.let { brushName -> ToolName(brushName) }

	// Keyed by brush so a partially typed field value does not leak across brush switches.
	key(armedHere.brush) {
		BrushSettingsRows(armedHere.brush)
	}
}

/**
 * Displays the heading for the active tool.
 *
 * @param String name The localized tool name.
 */
@Composable
private fun ToolName(name: String) {
	Text(text = name, style = LocalUmamoTypography.current.labelMedium, color = LocalUmamoColors.current.text)
}