package org.umamo.ui.kit.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.BelowAnchorPositionProvider
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.popupAnchorClickable
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography

/**
 * Supplies the [MenuBarController] shared with a [MenuBar].  Defaults to a standalone instance for bars
 * without a coordinating host.
 */
val LocalMenuBarController = staticCompositionLocalOf { MenuBarController() }

/**
 * Coordination seam between a [MenuBar] and a host with its own keyboard dispatch.  While a menu is
 * open, the bar stores a close callback here so the host can dismiss it on Escape before running
 * shortcuts.  Only [MenuBar] should write it.
 *
 * @property Function closeOpenMenu Closes the currently open menu, or null when none is open.
 */
class MenuBarController {
	var closeOpenMenu: (() -> Unit)? by mutableStateOf(null)
}

/**
 * An in-window horizontal strip of top-level menus (File, Help, …) built from kit [Menu]s.  While a
 * menu is open, hovering another label switches to it without re-clicking.  Dropdowns are non-focusable
 * so labels keep receiving hover; Escape dismissal runs through the bar or [LocalMenuBarController].
 *
 * @param List     menus    The top-level menus in bar order.
 * @param Modifier modifier The layout modifier.
 */
@Composable
fun MenuBar(menus: List<TopLevelMenu>, modifier: Modifier = Modifier) {
	var openIndex by remember { mutableStateOf<Int?>(null) }
	val focusRequester = remember { FocusRequester() }
	val closeMenu = remember { { openIndex = null } }
	val controller = LocalMenuBarController.current

	// Focus the bar on open/close transitions so Escape works while dropdowns stay non-focusable for hover sweep.
	LaunchedEffect(openIndex != null) {
		if (openIndex != null) {
			focusRequester.requestFocus()
		}
	}
	// Register closeMenu on the shared controller so hosts intercepting Escape dismiss the menu first.
	DisposableEffect(openIndex, controller) {
		controller.closeOpenMenu = if (openIndex == null) null else closeMenu
		onDispose { controller.closeOpenMenu = null }
	}

	Row(
		modifier =
			modifier
				.focusRequester(focusRequester)
				.focusable()
				.onPreviewKeyEvent { keyEvent ->
					if (openIndex != null && keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
						closeMenu()
						true
					} else {
						false
					}
				},
		verticalAlignment = Alignment.CenterVertically,
	) {
		menus.forEachIndexed { index, menu ->
			MenuBarLabel(
				menu = menu,
				menuOpen = openIndex == index,
				anyMenuOpen = openIndex != null,
				onToggle = { openIndex = if (openIndex == index) null else index },
				onHoverSwitch = { openIndex = index },
				onDismiss = closeMenu,
			)
		}
	}
}

/**
 * One menu-bar label and the [Menu] it anchors.  The popup is a child of this label's [Box], so Compose
 * hands the label's bounds to the below-anchor position provider and the menu drops under the label with
 * no manual coordinate capture.
 *
 * @param TopLevelMenu menu          The menu this label opens.
 * @param Boolean      menuOpen      Whether this label's menu is currently open.
 * @param Boolean      anyMenuOpen   Whether some label on the bar is open (enables hover-to-switch).
 * @param Function     onToggle      Toggles this label's menu open/closed on click.  See [popupAnchorClickable].
 * @param Function     onHoverSwitch Switches the open menu to this label (on hover while another is open).
 * @param Function     onDismiss     Closes the open menu (outside click / Esc / selection).
 */
@Composable
private fun MenuBarLabel(
	menu: TopLevelMenu,
	menuOpen: Boolean,
	anyMenuOpen: Boolean,
	onToggle: () -> Unit,
	onHoverSwitch: () -> Unit,
	onDismiss: () -> Unit,
) {
	val colors = LocalUmamoColors.current
	val interaction = remember { MutableInteractionSource() }
	val hovered by interaction.collectIsHoveredAsState()
	// Sweeping the bar: once one menu is open, moving the pointer over another label opens that one.
	LaunchedEffect(hovered) {
		if (hovered && anyMenuOpen && !menuOpen) {
			onHoverSwitch()
		}
	}
	Box {
		Row(
			modifier =
				Modifier
					.popupAnchorClickable(expanded = menuOpen, interactionSource = interaction, indication = null, onClick = onToggle)
					.background(
						color = if (menuOpen || hovered) colors.accent else Color.Transparent,
						shape = LocalUmamoShapes.current.medium,
					)
					.padding(horizontal = 10.dp, vertical = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = menu.label,
				style = LocalUmamoTypography.current.labelMedium,
				color = if (menuOpen || hovered) colors.accentText else colors.text,
			)
		}

		if (menuOpen) {
			// Keep non-focusable so labels keep receiving hover events for sweep-to-switch; rebuild items per open.
			val items = remember { menu.items() }
			Menu(
				items = items,
				onDismissRequest = onDismiss,
				positionProvider = BelowAnchorPositionProvider,
				focusable = false,
			)
		}
	}
}