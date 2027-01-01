package org.umamo.ui.workspace.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandIconButton
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.ObserveForCommands
import org.umamo.ui.kit.PointerShield
import org.umamo.ui.kit.button.IconButtonAppearance
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.rememberEditedOwners
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.workspace.ChromeVisibility
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.LocalViewportChrome
import org.umamo.ui.workspace.SpaceKind

/** The square size of one toolbar button (generous for pen and touch). */
private val TOOLBAR_BUTTON_SIZE = 28.dp

/** The glyph size inside a toolbar button. */
private val TOOLBAR_GLYPH_SIZE = 18.dp

/** Margin between the toolbar and the area's left edge, left interactive for the underlying surface. */
private val TOOLBAR_EDGE_MARGIN = 6.dp

/**
 * A work surface's floating tool toolbar with one button per [CommandFamily.Tool] command.  Draws nothing while hidden.
 *
 * Each button targets this toolbar's area, appears active while its tool is armed or running there, and is disabled
 * when unavailable for that surface.
 *
 * @param String           areaId             The area hosting this toolbar.
 * @param SpaceKind        space              The work surface shown in the area.
 * @param ChromeVisibility visibility         Visibility state for this area's toolbar.
 * @param Boolean          passPointerThrough Whether pointer events pass through to the underlying surface (true
 *                                            while an active gesture in this area tracks the pointer across the strip).
 * @param Modifier         modifier           Layout modifier (the caller aligns it to the area's left edge).
 */
@Composable
internal fun WorkSurfaceToolbar(
	areaId: String,
	space: SpaceKind,
	visibility: ChromeVisibility,
	passPointerThrough: Boolean,
	modifier: Modifier = Modifier,
) {
	if (!visibility.isShown(LocalViewportChrome.current.showToolbar)) {
		return
	}

	// Clipped to the strip's outline after the margin, so only the strip itself keeps the pointer.
	PointerShield(
		passPointerThrough = passPointerThrough,
		modifier = modifier.padding(start = TOOLBAR_EDGE_MARGIN).clip(LocalUmamoShapes.current.small),
	) {
		ToolStrip(HoveredSurface(areaId, space))
	}
}

/**
 * The toolbar's column of tool buttons.
 *
 * @param HoveredSurface surface The surface the buttons act on.
 */
@Composable
private fun ToolStrip(surface: HoveredSurface) {
	val commands = LocalCommands.current
	val session = LocalEditorSession.current
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	// Recompose when tool, mode, or edited-owner state changes so active highlights and availability refresh.
	ObserveForCommands(
		session?.activeSelectTool?.collectAsState()?.value,
		session?.activeMeshOperator?.collectAsState()?.value,
		session?.activeObjectOperator?.collectAsState()?.value,
		session?.activeUvOperator?.collectAsState()?.value,
		session?.armedBrush?.collectAsState()?.value,
		session?.mode?.collectAsState()?.value,
		rememberEditedOwners(session),
	)
	Column(
		modifier =
			Modifier
				.background(colors.panelBackground, shapes.small)
				.border(width = 1.dp, color = colors.panelBorder, shape = shapes.small)
				.padding(3.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.spacedBy(2.dp),
	) {
		for (tool in commands.inGroup(CommandFamily.Tool)) {
			CommandIconButton(
				command = tool,
				appearance = IconButtonAppearance.Filled(shapes.small),
				size = DpSize(TOOLBAR_BUTTON_SIZE, TOOLBAR_BUTTON_SIZE),
				glyphSize = TOOLBAR_GLYPH_SIZE,
				surface = surface,
			)
		}
	}
}