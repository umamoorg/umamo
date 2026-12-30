package org.umamo.ui.kit.chip

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.kit.button.accentControlFill
import org.umamo.ui.kit.popupAnchorClickable
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.theme.drawIcon

/*
 * The kit's chips: the one chip anatomy with its dropdown slot (this file), the chip over a stay-open
 * panel (PopupChip.kt), and the funnel preset for filters (FilterPopupChip.kt).  A chip leaves what drops
 * down to its caller, so nothing here imports the menus.
 */

/**
 * A toggle riding on a [DropdownChip]'s glyph, splitting the chip into a lit/unlit toggle button
 * and a dropdown chevron that act independently.
 *
 * @property Boolean  active             Whether the toggle is lit.
 * @property Function onToggle           Invoked when the glyph half is clicked.
 * @property String   contentDescription The glyph half's accessible label and tooltip.
 */
@Immutable
class ChipToggle(
	val active: Boolean,
	val onToggle: () -> Unit,
	val contentDescription: String,
)

/**
 * The roles a [DropdownChip] plays: a [Header] chrome chip at its content width, a form [Field] that fills
 * its column beside the other form controls, or a [Compact] header chip sized for a 22.dp list row.
 * Sanctioned variations of the one chip rather than forks, so every role shares the anatomy.
 */
enum class DropdownChipStyle {
	Header,
	Field,
	Compact,
}

/**
 * Header dropdown chip with an optional leading glyph, label, value glyph, and chevron.  The face
 * uses explicit parameters to keep anatomy consistent across chips, while [dropdown] is a slot so
 * callers can supply either a menu or a stay-open popup.
 *
 * @param Boolean           expanded           Whether the chip's dropdown is open (drives the accent state).
 * @param Function          onExpandRequest    Invoked on click to open the dropdown.  See [popupAnchorClickable].
 * @param String            contentDescription The accessible label (the face may be icon-only).
 * @param Modifier          modifier           The layout modifier.
 * @param UmamoIcon         icon               Optional leading 16.dp glyph.
 * @param String            label              Optional labelMedium text between the icon and the chevron.
 * @param Boolean           enabled            When false the content dims to the disabled tint and clicks are inert.
 * @param DropdownChipStyle style              Which role the chip plays; see [DropdownChipStyle].
 * @param Color?            iconTint           A status color for the glyph at rest, or null for the chip's content color.
 * @param ChipToggle?       iconToggle         Optional toggle splitting the glyph half into its own button (needs [icon], Header and Compact only).
 * @param UmamoIcon?        valueIcon          Optional glyph beside the chevron showing the dropdown's current value.
 * @param Color?            valueIconTint      A status color for the value glyph at rest, or null for the chip's content color.
 * @param Boolean           outlined           Whether a border frames the chip at rest (always drawn on hover, open, or with a toggle).
 * @param Function          dropdown           The popup content, rendered while expanded.
 */
@Composable
fun DropdownChip(
	expanded: Boolean,
	onExpandRequest: () -> Unit,
	contentDescription: String,
	modifier: Modifier = Modifier,
	icon: UmamoIcon? = null,
	label: String? = null,
	enabled: Boolean = true,
	style: DropdownChipStyle = DropdownChipStyle.Header,
	iconTint: Color? = null,
	iconToggle: ChipToggle? = null,
	valueIcon: UmamoIcon? = null,
	valueIconTint: Color? = null,
	outlined: Boolean = true,
	dropdown: @Composable () -> Unit,
) {
	// The popup is a child of this Box rather than of the padded chip Row: the position provider is
	// handed the anchor's bounds, and the Row's inner box excludes its own padding and background, which
	// would shift the menu off the chip's painted corner (same pattern as MenuBarLabel).
	Box(modifier = modifier) {
		// A toggle on the glyph splits the face into two halves (a Field's label fills its column, which a
		// split face has no room for); the plain face is one clickable.  Each face owns its own interaction
		// state and colors, so the one not shown costs nothing.
		val toggle = iconToggle?.takeIf { icon != null && style != DropdownChipStyle.Field }

		if (toggle != null && icon != null) {
			SplitChipFace(
				expanded = expanded,
				onExpandRequest = onExpandRequest,
				contentDescription = contentDescription,
				icon = icon,
				toggle = toggle,
				label = label,
				enabled = enabled,
				style = style,
				iconTint = iconTint,
				valueIcon = valueIcon,
				valueIconTint = valueIconTint,
			)
		} else {
			PlainChipFace(
				expanded = expanded,
				onExpandRequest = onExpandRequest,
				contentDescription = contentDescription,
				icon = icon,
				label = label,
				enabled = enabled,
				style = style,
				iconTint = iconTint,
				valueIcon = valueIcon,
				valueIconTint = valueIconTint,
				outlined = outlined,
			)
		}

		if (expanded) {
			dropdown()
		}
	}
}

/**
 * The one-clickable face of a chip without a toggle: the glyph, the label, the value glyph, and the chevron
 * on one painted border and fill that follow the open and hover states together.
 *
 * @param Boolean           expanded           Whether the dropdown is open (drives the accent state).
 * @param Function          onExpandRequest    Invoked on click to open the dropdown.
 * @param String            contentDescription The accessible label and tooltip.
 * @param UmamoIcon?        icon               Optional leading glyph.
 * @param String?           label              Optional labelMedium text between the icon and the chevron.
 * @param Boolean           enabled            When false the content dims and clicks are inert.
 * @param DropdownChipStyle style              Which role the chip plays; see [DropdownChipStyle].
 * @param Color?            iconTint           A status color for the glyph at rest, or null for the content color.
 * @param UmamoIcon?        valueIcon          Optional glyph beside the chevron showing the dropdown's value.
 * @param Color?            valueIconTint      A status color for the value glyph at rest, or null for the content color.
 * @param Boolean           outlined           Whether a border frames the chip at rest.
 */
@Composable
private fun PlainChipFace(
	expanded: Boolean,
	onExpandRequest: () -> Unit,
	contentDescription: String,
	icon: UmamoIcon?,
	label: String?,
	enabled: Boolean,
	style: DropdownChipStyle,
	iconTint: Color?,
	valueIcon: UmamoIcon?,
	valueIconTint: Color?,
	outlined: Boolean,
) {
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	val interaction = remember { MutableInteractionSource() }
	val hoveredLive by interaction.collectIsHoveredAsState()
	// A disabled chip shows no hover feedback (the border and fill stay at rest).
	val hovered = hoveredLive && enabled
	val isField = style == DropdownChipStyle.Field
	// A Compact chip keeps the Header anatomy at list-row scale: the glyph matches the row's own 14.dp
	// icons and the padding halves, so the 18.dp face sits inside a 22.dp row instead of overflowing it.
	val isCompact = style == DropdownChipStyle.Compact
	val facePadding = if (isCompact) 2.dp else 4.dp
	val glyphSize = if (isCompact) 14.dp else 16.dp
	val chevronSize = if (isCompact) 10.dp else 12.dp
	val borderColor =
		when {
			expanded -> colors.accent
			hovered -> colors.panelBorderHover
			outlined -> colors.panelBorder
			else -> colors.tabBackground
		}
	val backgroundColor =
		when {
			expanded -> colors.accent
			hovered -> colors.panelBackground
			else -> colors.tabBackground
		}
	val chipContentColor =
		when {
			!enabled -> colors.textDisabled
			expanded -> colors.accentText
			else -> colors.text
		}
	// The tooltip wraps the chip face only; the popup is a sibling in the chip's box, so it is never wrapped
	// and its anchor bounds stay the chip's bounds.
	Tooltip(text = contentDescription) {
		// Header chips hold their intrinsic width so starved parents clip rather than collapsing glyphs.
		val faceWidth =
			if (isField) {
				Modifier.fillMaxWidth()
			} else {
				Modifier.requiredWidth(IntrinsicSize.Max)
			}
		Row(
			modifier =
				faceWidth
					.clip(shapes.small)
					// NOT focusable, like SectionHeader and Checkbox: the popup owns its own focus while open,
					// and on close the keyboard must return to the shell root, not to a chip that transient
					// chrome (the operation settings strip) may dispose on the next edit.
					.focusProperties { canFocus = false }
					.popupAnchorClickable(expanded = expanded, interactionSource = interaction, indication = null, enabled = enabled, onClick = onExpandRequest)
					.border(width = 1.dp, color = borderColor, shape = shapes.small)
					.background(backgroundColor, shape = shapes.small)
					.padding(facePadding)
					.semantics { this.contentDescription = contentDescription },
			verticalAlignment = Alignment.CenterVertically,
		) {
			if (icon != null) {
				// requiredSize keeps glyphs full-size under tight constraints instead of collapsing to zero.
				// A status tint colors the glyph at rest only; the open and disabled faces keep their own contrast.
				val glyphColor = if (iconTint != null && enabled && !expanded) iconTint else chipContentColor
				Canvas(modifier = Modifier.requiredSize(glyphSize)) {
					drawIcon(icon, glyphColor)
				}
			}

			if (label != null) {
				// A Field weights its label so it fills the chip (ellipsizing when long) and pushes the
				// chevron to the trailing edge; a Header keeps the label content-width, which the Row's own
				// intrinsic sizing already guarantees room for.
				val labelModifier =
					if (isField) {
						Modifier.weight(1f).padding(horizontal = 4.dp)
					} else {
						Modifier.padding(horizontal = 4.dp)
					}
				Text(
					text = label,
					style = LocalUmamoTypography.current.labelMedium,
					color = chipContentColor,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = labelModifier,
				)
			}

			if (valueIcon != null) {
				ChipValueGlyph(valueIcon, valueIconTint, chipContentColor, glyphSize, enabled = enabled, expanded = expanded)
			}

			val chevron =
				when {
					expanded -> LocalUmamoIcons.chevronDown
					else -> LocalUmamoIcons.chevronRight
				}
			Canvas(modifier = Modifier.requiredSize(chevronSize)) {
				drawIcon(chevron, chipContentColor)
			}
		}
	}
}

/**
 * The split face of a chip carrying a [ChipToggle]: the glyph is a lit / unlit button of its own and the
 * chevron (with the label and the value glyph, if any) opens the dropdown, the two halves sharing one border
 * with a seam between them.  The toggle half's lit fill is the IconButton family's accent ramp, so it reads
 * like the header's other filled toggles.
 *
 * @param Boolean           expanded           Whether the dropdown is open.
 * @param Function          onExpandRequest    Invoked by the chevron half to open the dropdown.
 * @param String            contentDescription The chevron half's accessible label and tooltip.
 * @param UmamoIcon         icon               The glyph the toggle half draws.
 * @param ChipToggle        toggle             The toggle half's state, action, and label.
 * @param String?           label              Optional labelMedium text ahead of the chevron.
 * @param Boolean           enabled            When false both halves dim and clicks are inert.
 * @param DropdownChipStyle style              Header or Compact sizing.
 * @param Color?            iconTint           A status color for the glyph while unlit, or null for the text color.
 * @param UmamoIcon?        valueIcon          Optional glyph ahead of the chevron showing the dropdown's value.
 * @param Color?            valueIconTint      A status color for the value glyph at rest, or null for the content color.
 */
@Composable
private fun SplitChipFace(
	expanded: Boolean,
	onExpandRequest: () -> Unit,
	contentDescription: String,
	icon: UmamoIcon,
	toggle: ChipToggle,
	label: String?,
	enabled: Boolean,
	style: DropdownChipStyle,
	iconTint: Color?,
	valueIcon: UmamoIcon?,
	valueIconTint: Color?,
) {
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	val toggleInteraction = remember { MutableInteractionSource() }
	val expandInteraction = remember { MutableInteractionSource() }
	val toggleHoveredLive by toggleInteraction.collectIsHoveredAsState()
	val togglePressedLive by toggleInteraction.collectIsPressedAsState()
	val expandHoveredLive by expandInteraction.collectIsHoveredAsState()
	// A disabled chip shows no hover or press feedback, as the plain face does not.
	val toggleHovered = toggleHoveredLive && enabled
	val togglePressed = togglePressedLive && enabled
	val expandHovered = expandHoveredLive && enabled
	val isCompact = style == DropdownChipStyle.Compact
	val facePadding = if (isCompact) 2.dp else 4.dp
	val glyphSize = if (isCompact) 14.dp else 16.dp
	val chevronSize = if (isCompact) 10.dp else 12.dp
	val borderColor =
		when {
			expanded -> colors.accent
			toggleHovered || expandHovered -> colors.panelBorderHover
			else -> colors.panelBorder
		}
	val lit = toggle.active && enabled
	val toggleFill =
		when {
			lit -> accentControlFill(colors, selected = true, hovered = toggleHovered, pressed = togglePressed)
			toggleHovered -> colors.panelBackground
			else -> colors.tabBackground
		}
	// A status tint colors the glyph at rest only, as on the plain face: the lit and disabled halves keep
	// their own contrast.
	val toggleGlyphColor =
		when {
			!enabled -> colors.textDisabled
			lit -> colors.accentText
			iconTint != null -> iconTint
			else -> colors.text
		}
	val expandFill =
		when {
			expanded -> colors.accent
			expandHovered -> colors.panelBackground
			else -> colors.tabBackground
		}
	val expandContentColor =
		when {
			!enabled -> colors.textDisabled
			expanded -> colors.accentText
			else -> colors.text
		}
	// Intrinsic width like the plain Header face, and the halves fill the taller half's height so the seam
	// and both fills run the full face.
	Row(
		modifier =
			Modifier
				.requiredWidth(IntrinsicSize.Max)
				.height(IntrinsicSize.Min)
				.clip(shapes.small)
				.focusProperties { canFocus = false }
				.border(width = 1.dp, color = borderColor, shape = shapes.small),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Tooltip(text = toggle.contentDescription, modifier = Modifier.fillMaxHeight()) {
			Box(
				modifier =
					Modifier
						.fillMaxHeight()
						.background(toggleFill)
						.clickable(interactionSource = toggleInteraction, indication = null, enabled = enabled, onClick = toggle.onToggle)
						.padding(facePadding)
						.semantics { this.contentDescription = toggle.contentDescription },
				contentAlignment = Alignment.Center,
			) {
				Canvas(modifier = Modifier.requiredSize(glyphSize)) {
					drawIcon(icon, toggleGlyphColor)
				}
			}
		}
		// The seam between the halves, in the border's color so it reads as part of the one outline.
		Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(borderColor))
		Tooltip(text = contentDescription, modifier = Modifier.fillMaxHeight()) {
			Row(
				modifier =
					Modifier
						.fillMaxHeight()
						.background(expandFill)
						.popupAnchorClickable(expanded = expanded, interactionSource = expandInteraction, indication = null, enabled = enabled, onClick = onExpandRequest)
						.padding(facePadding)
						.semantics { this.contentDescription = contentDescription },
				verticalAlignment = Alignment.CenterVertically,
			) {
				if (label != null) {
					Text(
						text = label,
						style = LocalUmamoTypography.current.labelMedium,
						color = expandContentColor,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.padding(horizontal = 4.dp),
					)
				}

				if (valueIcon != null) {
					ChipValueGlyph(valueIcon, valueIconTint, expandContentColor, glyphSize, enabled = enabled, expanded = expanded)
				}

				val chevron =
					when {
						expanded -> LocalUmamoIcons.chevronDown
						else -> LocalUmamoIcons.chevronRight
					}
				Canvas(modifier = Modifier.requiredSize(chevronSize)) {
					drawIcon(chevron, expandContentColor)
				}
			}
		}
	}
}

/**
 * The value glyph beside a chip's chevron, at the leading glyph's size.  A status tint colors it at rest only,
 * as the leading glyph's does: the open and disabled faces keep their own contrast.
 *
 * @param UmamoIcon icon         The glyph showing the dropdown's current value.
 * @param Color?    tint         The status color at rest, or null for the content color.
 * @param Color     contentColor The face's content color in its current state.
 * @param Dp        size         The glyph's edge length.
 * @param Boolean   enabled      Whether the chip takes input.
 * @param Boolean   expanded     Whether the dropdown is open.
 */
@Composable
private fun ChipValueGlyph(icon: UmamoIcon, tint: Color?, contentColor: Color, size: Dp, enabled: Boolean, expanded: Boolean) {
	val glyphColor = if (tint != null && enabled && !expanded) tint else contentColor
	// requiredSize, like the face's other glyphs: a starved parent pushes the chip off its edge rather than
	// measuring the glyph at zero.
	Canvas(modifier = Modifier.requiredSize(size)) {
		drawIcon(icon, glyphColor)
	}
}