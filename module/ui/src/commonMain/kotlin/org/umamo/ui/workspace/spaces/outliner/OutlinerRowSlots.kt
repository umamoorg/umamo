package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.button.IconSlot
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.drawIcon

/*
 * The slots a row is built from: the disclosure chevron, the type icon, the visibility eye, and the
 * selectable pointer.  The three that take a press consume it, so the row's whole-row selection handler
 * skips them and a slot only does its own job.
 */

/**
 * Consumes every press on the slot and hands it to [onPress] with whether Shift was held, so the row's
 * whole-row selection handler skips it.  The pointer loop is long-lived and never restarts, so it reads
 * the latest callback through rememberUpdatedState.
 *
 * @param Function onPress Runs on each press; the argument reports whether Shift was held.
 * @return Modifier This modifier with the press handler attached.
 */
@Composable
private fun Modifier.consumingPress(onPress: (shiftHeld: Boolean) -> Unit): Modifier {
	val currentOnPress by rememberUpdatedState(onPress)

	return this.pointerInput(Unit) {
		awaitPointerEventScope {
			while (true) {
				val event = awaitPointerEvent()

				if (event.type == PointerEventType.Press) {
					event.changes.forEach { change -> change.consume() }
					currentOnPress(event.keyboardModifiers.isShiftPressed)
				}
			}
		}
	}
}

/**
 * The disclosure chevron slot, keeping fixed width when hidden so leaf and parent rows align.
 *
 * @param Boolean        visible  Whether to draw the chevron.
 * @param Boolean        expanded Whether the node is expanded.
 * @param OutlinerLabels labels   The chrome supplying the accessible name.
 * @param Function       onToggle Toggle callback.
 * @param Color          tint     The chevron color.
 */
@Composable
internal fun ChevronSlot(visible: Boolean, expanded: Boolean, labels: OutlinerLabels, onToggle: () -> Unit, tint: Color) {
	val base = Modifier.size(OUTLINER_CHEVRON_WIDTH)
	val slot =
		if (visible) {
			val toggleLabel = if (expanded) labels.collapse else labels.expand
			base
				.consumingPress { onToggle() }
				.semantics { contentDescription = toggleLabel }
		} else {
			base
		}
	Box(modifier = slot, contentAlignment = Alignment.Center) {
		if (visible) {
			Canvas(modifier = Modifier.size(9.dp)) {
				val chevron = Path()

				if (expanded) {
					chevron.moveTo(size.width * 0.15f, size.height * 0.35f)
					chevron.lineTo(size.width * 0.85f, size.height * 0.35f)
					chevron.lineTo(size.width * 0.50f, size.height * 0.72f)
				} else {
					chevron.moveTo(size.width * 0.35f, size.height * 0.15f)
					chevron.lineTo(size.width * 0.72f, size.height * 0.50f)
					chevron.lineTo(size.width * 0.35f, size.height * 0.85f)
				}

				chevron.close()
				drawPath(chevron, color = tint)
			}
		}
	}
}

/**
 * The type-icon slot: a fixed-width box drawing the themed icon for [OutlinerIcon], tinted by node family
 * ([UmamoColors.outlinerObjectTint] / [UmamoColors.outlinerDeformTint]).  Only this function maps an
 * [OutlinerIcon] to its art, so the row layout never changes when an icon does.
 *
 * @param OutlinerIcon icon   The icon kind.
 * @param Boolean      dimmed Whether the row is muted (the glyph fades to match).
 */
@Composable
internal fun OutlinerIconSlot(icon: OutlinerIcon, dimmed: Boolean) {
	val colors = LocalUmamoColors.current
	val tint =
		when (icon) {
			OutlinerIcon.PuppetRoot, OutlinerIcon.Part, OutlinerIcon.Drawable -> {
				if (dimmed) colors.outlinerObjectTintDimmed else colors.outlinerObjectTint
			}

			OutlinerIcon.Deformers, OutlinerIcon.WarpDeformer, OutlinerIcon.Bone -> {
				if (dimmed) colors.outlinerDeformTintDimmed else colors.outlinerDeformTint
			}
		}
	Box(modifier = Modifier.size(OUTLINER_ICON_WIDTH), contentAlignment = Alignment.Center) {
		Canvas(modifier = Modifier.size(20.dp)) {
			when (icon) {
				OutlinerIcon.PuppetRoot -> drawIcon(LocalUmamoIcons.puppetRoot, tint)
				OutlinerIcon.Deformers -> drawIcon(LocalUmamoIcons.deformers, tint)
				OutlinerIcon.Part -> drawIcon(LocalUmamoIcons.part, tint)
				OutlinerIcon.Drawable -> drawIcon(LocalUmamoIcons.mesh, tint)
				OutlinerIcon.WarpDeformer -> drawIcon(LocalUmamoIcons.warpDeformer, tint)
				OutlinerIcon.Bone -> drawIcon(LocalUmamoIcons.bone, tint)
			}
		}
	}
}

/**
 * The clickable visibility eye toggle; consumes its press so the row selection handler skips it.
 *
 * @param Boolean  hidden   Whether the row is dimmed (hidden or sketch).
 * @param String   label    The accessible name and tooltip.
 * @param Color    tint     The indicator color.
 * @param Function onToggle Flips visibility; the argument reports whether Shift was held (subtree).
 */
@Composable
internal fun VisibilityIndicator(hidden: Boolean, label: String, tint: Color, onToggle: (shiftHeld: Boolean) -> Unit) {
	IconSlot(
		icon = if (hidden) LocalUmamoIcons.eyeHidden else LocalUmamoIcons.eyeVisible,
		contentDescription = label,
		tint = tint,
		modifier = Modifier.consumingPress(onToggle),
		slotSize = DpSize(OUTLINER_RESTRICTION_SLOT_WIDTH, OUTLINER_RESTRICTION_SLOT_WIDTH),
		glyphSize = 16.dp,
	)
}

/**
 * The trailing viewport-selectable toggle; consumes its press so the row selection handler skips it.
 *
 * @param Boolean  selectable Whether the entity is viewport-selectable.
 * @param String   label      The accessible name and tooltip.
 * @param Color    tint       The base glyph color.
 * @param Function onToggle   Flips selectability; the argument reports whether Shift was held (subtree).
 */
@Composable
internal fun SelectableIndicator(selectable: Boolean, label: String, tint: Color, onToggle: (shiftHeld: Boolean) -> Unit) {
	IconSlot(
		icon = if (selectable) LocalUmamoIcons.selectable else LocalUmamoIcons.unselectable,
		contentDescription = label,
		tint = tint,
		modifier = Modifier.consumingPress(onToggle),
		slotSize = DpSize(OUTLINER_RESTRICTION_SLOT_WIDTH, OUTLINER_RESTRICTION_SLOT_WIDTH),
		glyphSize = 16.dp,
	)
}