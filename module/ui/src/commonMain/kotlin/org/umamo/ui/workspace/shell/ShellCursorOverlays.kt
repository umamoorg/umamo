package org.umamo.ui.workspace.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.KeyformAction
import org.umamo.edit.NoticePlacement
import org.umamo.edit.SelectionTarget
import org.umamo.edit.keyform.resolveParameterChoice
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.kit.AtPointPositionProvider
import org.umamo.ui.kit.TooltipCard
import org.umamo.ui.kit.menu.Menu
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.kit.menu.PieMenuOverlay
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.keyform_choose_parameter_insert
import org.umamo.ui.resources.keyform_choose_parameter_remove
import org.umamo.ui.resources.pick_hover_deformer
import org.umamo.ui.resources.pick_hover_drawable
import org.umamo.ui.resources.pick_hover_part
import org.umamo.ui.settings.rememberPieMenuNumbering
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.drawCursor
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.commands.pieMenuEntriesFor
import org.umamo.ui.workspace.commands.pieMenuTitleFor
import org.umamo.ui.workspace.noticeText
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/** How long (ms) a near-cursor notice stays visible before it auto-dismisses. */
private const val SHELL_NOTICE_VISIBLE_MS = 3000L

/** Gap (dp) between the pointer and the notice badge, so the badge never sits under the cursor. */
private val SHELL_POINTER_GAP = 14.dp

/**
 * Observes pointer events in the Initial pass without consuming them, reporting each event's latest
 * position in shell-root pixels.
 *
 * Installed on the shell root so tracking continues even when a descendant overlay swallows input.
 *
 * @param Function onPress   Called on each press before descendants see it.
 * @param Function onPointer Receives each event's latest position in shell-root pixels.
 */
internal suspend fun PointerInputScope.observeWindowPointer(onPress: () -> Unit, onPointer: (Offset) -> Unit) {
	awaitPointerEventScope {
		while (true) {
			val event = awaitPointerEvent(PointerEventPass.Initial)
			event.changes.lastOrNull()?.let { change -> onPointer(change.position) }

			if (event.type == PointerEventType.Press) {
				onPress()
			}
		}
	}
}

/**
 * Renders the shell-level cursor overlays in stacking order above the area tree and below modals.
 *
 * Reading [pointerPosition] inside this composable limits recomposition on pointer moves to this
 * overlay stack.
 *
 * @param Function pointerPosition Reads the last pointer position in shell-root pixels, or null before any event.
 */
@Composable
internal fun ShellCursorOverlayStack(pointerPosition: () -> Offset?) {
	val position = pointerPosition()
	ShellNearCursorNotice(pointerPosition = position)
	ShellPieMenuHost(pointerPosition = position)
	ShellRelationPickOverlay(pointerPosition = position)
	ShellParameterChoiceMenu(pointerPosition = position)
}

/**
 * Renders the open radial pie menu anchored at the pointer position frozen when it opened.
 *
 * Mounted above the area tree so the ring can extend past area bounds without duplicating per viewport.
 *
 * @param Offset?  pointerPosition The last pointer position in shell-root pixels, or null before any event.
 * @param Modifier modifier        The layout modifier.
 */
@Composable
internal fun ShellPieMenuHost(pointerPosition: Offset?, modifier: Modifier = Modifier) {
	val session = LocalEditorSession.current ?: return
	val activePie by session.activePieMenu.collectAsState()
	val kind = activePie ?: return
	val entries = pieMenuEntriesFor(kind, LocalCommands.current)

	if (entries.isEmpty()) {
		return
	}

	BoxWithConstraints(modifier = modifier.fillMaxSize()) {
		// Freeze the anchor on open (keyed on pie kind) so moving the pointer selects a slice instead
		// of dragging the ring along with it.
		val fallbackCenter = Offset(constraints.maxWidth / 2f, constraints.maxHeight / 2f)
		val frozenCenter = remember(kind) { pointerPosition ?: fallbackCenter }
		PieMenuOverlay(
			entries = entries,
			center = frozenCenter,
			onDismiss = { session.closePieMenu() },
			title = pieMenuTitleFor(kind),
			numbering = rememberPieMenuNumbering(),
		)
	}
}

/**
 * Displays transient [NoticePlacement.NearCursor] notices beside the pointer and auto-dismisses them
 * after [SHELL_NOTICE_VISIBLE_MS].
 *
 * @param Offset?  pointerPosition The last pointer position in shell-root pixels, or null before any event.
 * @param Modifier modifier        The layout modifier.
 */
@Composable
internal fun ShellNearCursorNotice(pointerPosition: Offset?, modifier: Modifier = Modifier) {
	val session = LocalEditorSession.current ?: return
	val notice by session.notice.collectAsState()
	val current = notice ?: return

	if (current.placement != NoticePlacement.NearCursor && current.placement != NoticePlacement.StatusBarAndNearCursor) {
		return
	}

	// Key on serial so a repeated notice restarts the timer without clearing a newer notice.
	LaunchedEffect(current.serial) {
		delay(SHELL_NOTICE_VISIBLE_MS.milliseconds)
		session.clearNotice(current.serial)
	}
	BoxWithConstraints(modifier = modifier.fillMaxSize()) {
		// Fall back to lower center when a keyboard-triggered notice arrives before any pointer event.
		val anchor = pointerPosition ?: Offset(constraints.maxWidth / 2f, constraints.maxHeight * 0.75f)
		TooltipCard(
			text = noticeText(current.messageKey, current.arguments),
			modifier = Modifier.nearPointer(anchor, SHELL_POINTER_GAP),
		)
	}
}

/**
 * Prompts the user to pick a target parameter at the pointer when a keyform edit is ambiguous (for
 * example, from a linked pad) and replays the pending edit on the chosen axis.
 *
 * @param Offset?  pointerPosition The last pointer position in shell-root pixels, or null before any event.
 * @param Modifier modifier        The layout modifier.
 */
@Composable
internal fun ShellParameterChoiceMenu(pointerPosition: Offset?, modifier: Modifier = Modifier) {
	val session = LocalEditorSession.current ?: return
	val puppet = LocalPuppet.current
	val request by session.pendingParameterChoice.collectAsState()
	val pending = request ?: return
	val title =
		stringResource(
			when (pending.action) {
				KeyformAction.Capture -> Res.string.keyform_choose_parameter_insert
				KeyformAction.Remove -> Res.string.keyform_choose_parameter_remove
			},
		)
	BoxWithConstraints(modifier = modifier.fillMaxSize()) {
		val anchor = pointerPosition ?: Offset(constraints.maxWidth / 2f, constraints.maxHeight / 2f)
		val items =
			// Disabled row plus separator serves as the menu header; parameter names are user data.
			listOf<MenuItem>(MenuItem.Action(label = title, onSelect = {}, enabled = false), MenuItem.Separator) +
				pending.candidates.map { candidateId ->
					val name =
						puppet?.parameters?.firstOrNull { parameter -> parameter.id == candidateId }
							?.name?.ifBlank { candidateId.raw } ?: candidateId.raw
					MenuItem.Action(label = name, onSelect = { session.resolveParameterChoice(candidateId) })
				}
		Menu(
			items = items,
			onDismissRequest = { session.cancelParameterChoice() },
			positionProvider = AtPointPositionProvider(IntOffset(anchor.x.roundToInt(), anchor.y.roundToInt())),
		)
	}
}

/**
 * Places this node below-right of [anchor] offset by [gap], clamped inside the parent bounds.
 *
 * @param Offset anchor The pointer position in shell-root pixels.
 * @param Dp     gap    The offset from the pointer.
 * @return Modifier The positioning modifier.
 */
private fun Modifier.nearPointer(anchor: Offset, gap: Dp): Modifier =
	layout { measurable, constraints ->
		val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
		layout(constraints.maxWidth, constraints.maxHeight) {
			val gapPx = gap.toPx()
			val clampedX = (anchor.x + gapPx).roundToInt().coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0))
			val clampedY = (anchor.y + gapPx).roundToInt().coerceIn(0, (constraints.maxHeight - placeable.height).coerceAtLeast(0))
			placeable.place(clampedX, clampedY)
		}
	}

/**
 * Draws the eyedropper cursor and hovered-target badge while a Properties relation pick is armed.
 *
 * Mounted above the area tree so the cursor and badge stay visible across panels without intercepting
 * pointer input.
 *
 * @param Offset?  pointerPosition The last pointer position in shell-root pixels, or null before any event.
 * @param Modifier modifier        The layout modifier.
 */
@Composable
internal fun ShellRelationPickOverlay(pointerPosition: Offset?, modifier: Modifier = Modifier) {
	val picker = LocalRelationPick.current
	picker.request ?: return
	val anchor = pointerPosition ?: return

	BoxWithConstraints(modifier = modifier.fillMaxSize()) {
		Canvas(modifier = Modifier.fillMaxSize()) {
			drawCursor(LocalUmamoCursors.eyedropper, anchor)
		}

		// Reuse TooltipCard so the badge stays styled identically to other tooltips.
		if (picker.hoveredTarget != null) {
			TooltipCard(
				text = relationPickLabel(picker.hoveredTarget),
				modifier = Modifier.nearPointer(anchor, SHELL_POINTER_GAP),
			)
		}
	}
}

/**
 * Returns the badge label for [target], falling back to the raw id when the entity has no name.
 *
 * @param SelectionTarget? target The entity under the pointer, or null.
 * @return String The localized badge label.
 */
@Composable
private fun relationPickLabel(target: SelectionTarget?): String {
	val puppet = LocalPuppet.current

	if (target == null || puppet == null) {
		return ""
	}

	return when (target) {
		is SelectionTarget.Drawable -> {
			stringResource(
				Res.string.pick_hover_drawable,
				puppet.drawables.firstOrNull { it.id == target.id }?.name?.ifBlank { target.id.raw } ?: target.id.raw,
			)
		}

		is SelectionTarget.Part -> {
			stringResource(
				Res.string.pick_hover_part,
				puppet.parts.firstOrNull { it.id == target.id }?.name?.ifBlank { target.id.raw } ?: target.id.raw,
			)
		}

		is SelectionTarget.Deformer -> {
			stringResource(
				Res.string.pick_hover_deformer,
				puppet.deformers.firstOrNull { it.id == target.id }?.name?.ifBlank { target.id.raw } ?: target.id.raw,
			)
		}
	}
}