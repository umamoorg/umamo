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
 * Supplies the [MenuBarController] a host shares with its [MenuBar].  Defaults to a standalone instance
 * so a bar used without a coordinating host still works: it falls back to its own focus-based Escape
 * handling and to pointer dismissal (outside click / selection).
 */
val LocalMenuBarController = staticCompositionLocalOf { MenuBarController() }

/**
 * A tiny coordination seam between a [MenuBar] and a host that runs its own keyboard dispatch.  While a
 * menu-bar menu is open the bar parks a close callback here; a host whose key handler would otherwise
 * claim Escape first (the editor shell's root onPreviewKeyEvent, where Escape is bound to a command)
 * pulls this and dismisses the menu before its own shortcut for that key fires.  Holds null whenever no
 * menu-bar menu is open.  Only a [MenuBar] should write it.
 *
 * @property Function closeOpenMenu Closes the currently open menu, or null when none is open.
 */
class MenuBarController {
	var closeOpenMenu: (() -> Unit)? by mutableStateOf(null)
}

/**
 * A horizontal strip of top-level menu labels (File, Help, …), each opening its [TopLevelMenu] as a
 * [Menu] dropped beneath it.  While any menu is open, hovering a different label switches to it, so a
 * user can sweep across the bar without re-clicking.  Built from kit [Menu]s - an in-window bar rather
 * than a host-OS menu strip, so it works on desktop and tablet alike.
 *
 * The dropdowns open non-focusable so the labels keep receiving hover for the sweep, which leaves the
 * keyboard dismiss to the bar itself; a host with its own key dispatch coordinates through
 * [LocalMenuBarController] instead.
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

	// Opening a menu pulls keyboard focus to the bar so Escape can dismiss it: the dropdowns are
	// non-focusable (keeping the window focused so the labels keep receiving hover for the sweep below),
	// which leaves the bar itself to own the keyboard dismiss.  Keyed on the open/closed transition, not
	// the index, so sweeping between menus does not re-request focus on every label change.
	LaunchedEffect(openIndex != null) {
		if (openIndex != null) {
			focusRequester.requestFocus()
		}
	}
	// While open, park the close callback on the shared controller so a host that dispatches keys ahead
	// of this bar (the editor shell claims Escape at its root before it ever reaches here) can dismiss
	// the menu first.  Cleared on close and on disposal so a stale closer never lingers.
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
			// Non-focusable so the host window keeps focus and the bar keeps receiving hover (the
			// sweep-to-switch above): a focusable popup would starve the labels of hover events.  The
			// keyboard dismiss is owned by the bar / its host instead; outside-click dismissal still
			// routes through onDismissRequest regardless of focusability.  The branch leaves the composition
			// when the menu closes, so each opening builds the entries afresh.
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