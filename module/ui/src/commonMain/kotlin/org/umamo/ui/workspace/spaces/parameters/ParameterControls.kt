package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.ParameterControl
import org.umamo.runtime.eval.wrapOrClamp
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.ui.kit.StackPosition
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.button.DisclosureChevron
import org.umamo.ui.kit.button.IconButton
import org.umamo.ui.kit.button.IconButtonAppearance
import org.umamo.ui.kit.field.Checkbox
import org.umamo.ui.kit.field.CommitTextField
import org.umamo.ui.kit.field.Dial
import org.umamo.ui.kit.field.FieldStack
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.Pad2D
import org.umamo.ui.kit.field.Slider
import org.umamo.ui.kit.field.SliderKeyMark
import org.umamo.ui.kit.field.SliderKeyShape
import org.umamo.ui.kit.field.numberFieldStepForSpan
import org.umamo.ui.kit.singleOrDoubleClick
import org.umamo.ui.kit.textentry.InlineRenameField
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.UmamoColors
import org.umamo.ui.theme.UmamoIcon
import kotlin.math.abs

/** A value within this of a parameter's default counts as "at default" - no reset glyph, no drift. */
private const val RESET_EPSILON = 1e-4f

/**
 * Wide sanity clamp for range-editor numeric fields.  Because min, default, and max are
 * interdependent, the session normalizes the triple rather than clamping each field tightly.
 */
private val RANGE_FIELD_LIMIT = -1_000_000f..1_000_000f

/** The diameter of the dial a row shows in place of its slider, and of each dial a pair shows in place of its pad. */
internal val PARAMETER_DIAL_DIAMETER: Dp = 120.dp

/** The space above and below a dial, between it and the value row over it. */
internal val PARAMETER_DIAL_SPACING: Dp = 6.dp

/** The drag that scrubs a parameter's value field from min to max, the same hand motion whatever the range. */
internal val PARAMETER_FIELD_SCRUB_TRAVEL: Dp = 200.dp

/** The fractional places a parameter's value field shows and commits. */
private const val PARAMETER_FIELD_DECIMALS = 2

/**
 * Inline rename state and callbacks for a parameter name.
 *
 * @param Boolean  renaming Whether this name is being edited in place.
 * @param Function onStart  Opens the rename field on double-click (also undoes the first click's toggle).
 * @param Function onCommit Called with the new name on commit.
 * @param Function onCancel Called when the rename is abandoned.
 */
@Immutable
internal data class ParameterRenameSlot(
	val renaming: Boolean,
	val onStart: () -> Unit,
	val onCommit: (String) -> Unit,
	val onCancel: () -> Unit,
)

/**
 * The link or unlink action shown on a row's trailing glyph.
 *
 * @param UmamoIcon icon               The glyph.
 * @param String    contentDescription The glyph's localized accessible label.
 * @param Function  onClick            Called when the glyph is clicked.
 */
@Immutable
internal data class ParameterLinkAction(
	val icon: UmamoIcon,
	val contentDescription: String,
	val onClick: () -> Unit,
)

/**
 * Rounded elevation island wrapping one parameter (slider or pad) and its optional range editor.
 *
 * @param Modifier  modifier The layout modifier (the caller supplies the row weight).
 * @param Boolean   selected Whether this island's parameter(s) are the current keyform-authoring target.
 * @param Function? onSelect Called when the island's own surface is clicked, or null to disable selection.
 * @param Function  content  The island's rows.
 */
@Composable
internal fun ParameterIsland(
	modifier: Modifier = Modifier,
	selected: Boolean = false,
	onSelect: (() -> Unit)? = null,
	content: @Composable ColumnScope.() -> Unit,
) {
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	Column(
		modifier =
			modifier
				.clip(shapes.medium)
				.let { base ->
					// Only fires on the island's own surface; child controls consume their presses so
					// scrubbing does not retarget or push selection undo steps.  Keep non-focusable so
					// deleting a focused row cannot drop keyboard focus from the shell root.
					if (onSelect != null) {
						base
							.focusProperties { canFocus = false }
							.clickable(indication = null, interactionSource = null, onClick = onSelect)
					} else {
						base
					}
				}
				.background(colors.headerBackground, shape = shapes.medium)
				.border(
					width = if (selected) 2.dp else 1.dp,
					color = if (selected) colors.accent else colors.panelBorder,
					shape = shapes.medium,
				)
				.padding(horizontal = 6.dp, vertical = 6.dp),
		content = content,
	)
}

/**
 * One labelled slider or dial control for a parameter, with a numeric field and an optional reset glyph.
 *
 * @param Parameter            parameter       The parameter to scrub.
 * @param ParameterControl     control         Whether to show a slider or a dial.
 * @param ParameterKeyMarks?   keyMarks        The parameter's grid / blend key marks, or null.
 * @param Float                value           The current value.
 * @param ParameterLabels      labels          The panel's localized chrome.
 * @param Boolean              rangeOpen       Whether this island's range editor is open.
 * @param Function             onToggleRange   Called when the name or chevron is clicked.
 * @param ParameterRenameSlot  rename          The inline rename slot for this parameter's name.
 * @param Function             onPreview       Called per drag frame with the new value (transient).
 * @param Function             onCancelPreview Called when a field scrub is cancelled.
 * @param Function             onCommitGesture Called on release to commit the gesture as one step.
 * @param Function             onCommitValue   Called by the numeric field or reset with a discrete value.
 * @param ParameterLinkAction? link            The link edit on the trailing glyph, or null.
 */
@Composable
internal fun ParameterSlider(
	parameter: Parameter,
	control: ParameterControl,
	keyMarks: ParameterKeyMarks?,
	value: Float,
	labels: ParameterLabels,
	rangeOpen: Boolean,
	onToggleRange: () -> Unit,
	rename: ParameterRenameSlot,
	onPreview: (Float) -> Unit,
	onCancelPreview: () -> Unit,
	onCommitGesture: () -> Unit,
	onCommitValue: (Float) -> Unit,
	link: ParameterLinkAction?,
) {
	ParameterValueRow(
		parameter = parameter,
		value = value,
		labels = labels,
		showRangeToggle = true,
		showLeadingSlot = true,
		rangeOpen = rangeOpen,
		onToggleRange = onToggleRange,
		rename = rename,
		onPreview = onPreview,
		onScrubCancel = onCancelPreview,
		onCommitValue = onCommitValue,
		link = link,
	)
	val sliderKeyMarks = remember(keyMarks) { sliderKeyMarksOf(keyMarks) }

	when (control) {
		ParameterControl.Dial -> {
			// Centered by its modifier, not in a box, so a drag frame runs no extra lambda.
			ParameterDial(
				parameter = parameter,
				value = value,
				keyMarks = sliderKeyMarks,
				onPreview = onPreview,
				onCommitGesture = onCommitGesture,
				modifier =
					Modifier
						.padding(vertical = PARAMETER_DIAL_SPACING)
						.fillMaxWidth()
						.wrapContentWidth()
						.size(PARAMETER_DIAL_DIAMETER),
			)
		}

		ParameterControl.Slider -> {
			Slider(
				value = value,
				onValueChange = onPreview,
				onValueChangeFinished = onCommitGesture,
				valueRange = parameter.min..parameter.max,
				keyMarks = sliderKeyMarks,
				thumbShape = thumbShapeOf(parameter),
				// A repeating value comes in at the other end once dragged past one, and the slider keeps it in range.
				wraps = parameter.repeat,
				accentColor = controlAccentOf(parameter.repeat, LocalUmamoColors.current),
				modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
			)
		}
	}
}

/**
 * The marks a parameter's slider or dial draws at its keys: a circle at each grid key and a square at each
 * blend-shape key.
 *
 * @param ParameterKeyMarks? keyMarks The parameter's grid / blend key values, or null with none.
 * @return List<SliderKeyMark> The marks, grid keys first.
 */
private fun sliderKeyMarksOf(keyMarks: ParameterKeyMarks?): List<SliderKeyMark> =
	buildList {
		keyMarks?.gridKeys?.forEach { keyValue -> add(SliderKeyMark(keyValue, SliderKeyShape.Circle)) }
		keyMarks?.blendKeys?.forEach { keyValue -> add(SliderKeyMark(keyValue, SliderKeyShape.Square)) }
	}

/**
 * The thumb a parameter's slider or dial takes, from the parameter's own kind, so a blend-shape parameter reads as
 * a square knob even before it has any keys.
 *
 * @param Parameter parameter The parameter the control drives.
 * @return SliderKeyShape Square for a blend-shape parameter, Circle otherwise.
 */
private fun thumbShapeOf(parameter: Parameter): SliderKeyShape =
	if (parameter.kind == ParameterKind.BLEND_SHAPE) {
		SliderKeyShape.Square
	} else {
		SliderKeyShape.Circle
	}

/**
 * The accent a parameter's control draws its fill in: the repeat accent when its value wraps, so it reads apart from a
 * control that clamps, and the plain accent otherwise.
 *
 * @param Boolean     repeats Whether the value the control drives wraps; for a pad, whether either axis does.
 * @param UmamoColors colors  The palette.
 * @return Color The accent.
 */
private fun controlAccentOf(repeats: Boolean, colors: UmamoColors): Color = if (repeats) colors.repeatAccent else colors.accent

/**
 * One 2D pad or pair of dials for a linked parameter pair, with a value row per axis.
 *
 * @param Parameter            horizontal         The X-axis parameter.
 * @param Parameter            vertical           The Y-axis parameter.
 * @param PairControl          control            Whether to show a pad or a dial per axis.
 * @param ParameterKeyMarks?   horizontalKeyMarks The X axis's key marks, or null.
 * @param ParameterKeyMarks?   verticalKeyMarks   The Y axis's key marks, or null.
 * @param Float                xValue             The current X value.
 * @param Float                yValue             The current Y value.
 * @param ParameterLabels      labels             The panel's localized chrome.
 * @param Boolean              rangeOpen          Whether this island's range editor is open.
 * @param Function             onToggleRange      Called when an axis name or chevron is clicked.
 * @param ParameterRenameSlot  horizontalRename   The inline rename slot for the X axis.
 * @param ParameterRenameSlot  verticalRename     The inline rename slot for the Y axis.
 * @param Function             onPreview          Called per drag frame with (id, value) (transient).
 * @param Function             onCancelPreview    Called with the axis whose field scrub was cancelled.
 * @param Function             onCommitGesture    Called on release to commit the gesture as one step.
 * @param Function             onCommitValue      Called by an axis field or reset with (id, value).
 * @param ParameterLinkAction? link               The unlink edit on the upper axis row, or null.
 */
@Composable
internal fun ParameterPad2D(
	horizontal: Parameter,
	vertical: Parameter,
	control: PairControl,
	horizontalKeyMarks: ParameterKeyMarks?,
	verticalKeyMarks: ParameterKeyMarks?,
	xValue: Float,
	yValue: Float,
	labels: ParameterLabels,
	rangeOpen: Boolean,
	onToggleRange: () -> Unit,
	horizontalRename: ParameterRenameSlot,
	verticalRename: ParameterRenameSlot,
	onPreview: (ParameterId, Float) -> Unit,
	onCancelPreview: (Parameter) -> Unit,
	onCommitGesture: (Set<ParameterId>) -> Unit,
	onCommitValue: (ParameterId, Float) -> Unit,
	link: ParameterLinkAction?,
) {
	val colors = LocalUmamoColors.current
	// Share one vertically centered chevron across both axis rows; IntrinsicSize.Min lets it span both names.
	Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
		Box(
			modifier =
				Modifier
					.fillMaxHeight()
					.width(24.dp)
					.focusProperties { canFocus = false }
					.clickable(onClick = onToggleRange),
			contentAlignment = Alignment.Center,
		) {
			// Named for what it discloses rather than the generic expand / collapse, and deliberately without a
			// tooltip: the axis names it opens sit immediately to its right.
			DisclosureChevron(expanded = rangeOpen, tint = colors.text, contentDescription = labels.rangeToggle)
		}
		// The two axis rows butt into one stacked field group (First / Last, hairline seam between) so a linked
		// pair reads as a single joined control, matching the Canvas dimension stack.
		FieldStack(
			modifier = Modifier.weight(1f),
			rows =
				listOf(
					{ position ->
						ParameterValueRow(
							parameter = horizontal,
							value = xValue,
							labels = labels,
							showRangeToggle = false,
							showLeadingSlot = false,
							rangeOpen = rangeOpen,
							onToggleRange = onToggleRange,
							rename = horizontalRename,
							onPreview = { newX -> onPreview(horizontal.id, newX) },
							onScrubCancel = { onCancelPreview(horizontal) },
							onCommitValue = { newX -> onCommitValue(horizontal.id, newX) },
							link = link,
							stackPosition = position,
						)
					},
					{ position ->
						ParameterValueRow(
							parameter = vertical,
							value = yValue,
							labels = labels,
							showRangeToggle = false,
							showLeadingSlot = false,
							rangeOpen = rangeOpen,
							onToggleRange = onToggleRange,
							rename = verticalRename,
							onPreview = { newY -> onPreview(vertical.id, newY) },
							onScrubCancel = { onCancelPreview(vertical) },
							onCommitValue = { newY -> onCommitValue(vertical.id, newY) },
							// The glyph sits on the upper row alone.
							link = null,
							stackPosition = position,
						)
					},
				),
		)
	}

	// The pad has one handle for both axes, so it takes the repeat accent when either of them wraps.
	val padAccentColor = controlAccentOf(horizontal.repeat || vertical.repeat, colors)

	when (control) {
		PairControl.Dials -> {
			Row(modifier = Modifier.fillMaxWidth().padding(vertical = PARAMETER_DIAL_SPACING)) {
				ParameterPairDial(horizontal, xValue, horizontalKeyMarks, onPreview, onCommitGesture, Modifier.weight(1f))
				ParameterPairDial(vertical, yValue, verticalKeyMarks, onPreview, onCommitGesture, Modifier.weight(1f))
			}
		}

		PairControl.Pad -> {
			val xKeyMarks = remember(horizontalKeyMarks) { sliderKeyMarksOf(horizontalKeyMarks) }
			val yKeyMarks = remember(verticalKeyMarks) { sliderKeyMarksOf(verticalKeyMarks) }
			Pad2D(
				xValue = xValue,
				yValue = yValue,
				onChange = { newX, newY ->
					onPreview(horizontal.id, newX)
					onPreview(vertical.id, newY)
				},
				onChangeFinished = { onCommitGesture(setOf(horizontal.id, vertical.id)) },
				xRange = horizontal.min..horizontal.max,
				yRange = vertical.min..vertical.max,
				xKeyMarks = xKeyMarks,
				yKeyMarks = yKeyMarks,
				xWraps = horizontal.repeat,
				yWraps = vertical.repeat,
				accentColor = padAccentColor,
				modifier = Modifier.padding(10.dp).fillMaxWidth(),
			)
		}
	}
}

/**
 * A parameter's dial, wherever one stands for it: in place of a row's slider, or as one axis of a pair.  Whatever the
 * dial takes from the parameter is read here, so the two cannot come to drive it differently.
 *
 * The dial reports laps past its seam and the parameter's own rule resolves them, so the pose stays in range: a
 * repeating parameter wraps, and one that does not stops at the seam until the pointer comes back across it.
 *
 * @param Parameter           parameter       The parameter the dial drives.
 * @param Float               value           The parameter's current value.
 * @param List<SliderKeyMark> keyMarks        The marks to draw at the parameter's keys.
 * @param Function            onPreview       Called per drag frame with the new value, already brought into range (transient).
 * @param Function            onCommitGesture Called on release to commit the gesture as one step.
 * @param Modifier            modifier        The layout modifier, which sizes and places the dial.
 */
@Composable
private fun ParameterDial(
	parameter: Parameter,
	value: Float,
	keyMarks: List<SliderKeyMark>,
	onPreview: (Float) -> Unit,
	onCommitGesture: () -> Unit,
	modifier: Modifier,
) {
	Dial(
		value = value,
		onValueChange = { raw -> onPreview(parameter.wrapOrClamp(raw)) },
		onValueChangeFinished = onCommitGesture,
		valueRange = parameter.min..parameter.max,
		keyMarks = keyMarks,
		thumbShape = thumbShapeOf(parameter),
		// A dial may be picked for a parameter that does not repeat, and that one stops at its seam.
		wraps = parameter.repeat,
		accentColor = controlAccentOf(parameter.repeat, LocalUmamoColors.current),
		modifier = modifier,
	)
}

/**
 * One axis's dial in a pair that shows dials in place of its pad, captioned with the axis's name so the two read
 * apart.  The name is user data, never localized.
 *
 * @param Parameter          parameter       The axis the dial drives.
 * @param Float              value           The axis's current value.
 * @param ParameterKeyMarks? keyMarks        The axis's key marks, or null with none.
 * @param Function           onPreview       Called per drag frame with (id, value) for this axis (transient).
 * @param Function           onCommitGesture Called on release with this axis alone, to commit it as one step.
 * @param Modifier           modifier        The layout modifier (the caller supplies the weight).
 */
@Composable
private fun ParameterPairDial(
	parameter: Parameter,
	value: Float,
	keyMarks: ParameterKeyMarks?,
	onPreview: (ParameterId, Float) -> Unit,
	onCommitGesture: (Set<ParameterId>) -> Unit,
	modifier: Modifier = Modifier,
) {
	val dialKeyMarks = remember(keyMarks) { sliderKeyMarksOf(keyMarks) }
	Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
		ParameterDial(
			parameter = parameter,
			value = value,
			keyMarks = dialKeyMarks,
			onPreview = { newValue -> onPreview(parameter.id, newValue) },
			onCommitGesture = { onCommitGesture(setOf(parameter.id)) },
			modifier = Modifier.size(PARAMETER_DIAL_DIAMETER),
		)
		Text(
			text = parameter.name,
			style = LocalUmamoTypography.current.labelSmall,
			color = LocalUmamoColors.current.textMuted,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp),
		)
	}
}

/**
 * Shared label row above a slider or pad axis containing a chevron, name, optional reset glyph, numeric
 * field, and trailing link slot.
 *
 * @param Parameter            parameter       The parameter shown.
 * @param Float                value           The current value.
 * @param ParameterLabels      labels          The panel's localized chrome.
 * @param Boolean              showRangeToggle Whether the leading slot draws the range chevron.
 * @param Boolean              showLeadingSlot Whether this row renders its own leading slot.
 * @param Boolean              rangeOpen       Whether the island's range editor is open.
 * @param Function             onToggleRange   Called when the name or chevron is clicked.
 * @param ParameterRenameSlot  rename          The inline rename slot for this row's name.
 * @param Function             onPreview       Called per scrub frame with the transient value.
 * @param Function             onScrubCancel   Called when a field scrub is cancelled.
 * @param Function             onCommitValue   Called to commit a discrete value or scrub release.
 * @param ParameterLinkAction? link            The link edit on the trailing glyph, or null.
 * @param StackPosition        stackPosition   This field's position in a vertical stack.
 */
@Composable
private fun ParameterValueRow(
	parameter: Parameter,
	value: Float,
	labels: ParameterLabels,
	showRangeToggle: Boolean,
	showLeadingSlot: Boolean,
	rangeOpen: Boolean,
	onToggleRange: () -> Unit,
	rename: ParameterRenameSlot,
	onPreview: (Float) -> Unit,
	onScrubCancel: () -> Unit,
	onCommitValue: (Float) -> Unit,
	link: ParameterLinkAction?,
	stackPosition: StackPosition = StackPosition.Single,
) {
	val colors = LocalUmamoColors.current
	Row(
		modifier = Modifier.fillMaxWidth(),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Row(
			// Consume presses so opening the range editor does not retarget the keyform sheet on the island.
			modifier =
				Modifier
					.weight(1f)
					.singleOrDoubleClick(onSingle = { onToggleRange() }, onDouble = rename.onStart, consumePress = true),
			verticalAlignment = Alignment.CenterVertically,
		) {
			if (showLeadingSlot) {
				if (showRangeToggle) {
					// Named for what it discloses, tooltip-free: the parameter name sits immediately to its right.
					DisclosureChevron(expanded = rangeOpen, tint = colors.text, contentDescription = labels.rangeToggle)
				} else {
					Spacer(modifier = Modifier.width(12.dp))
				}
			}

			if (rename.renaming) {
				InlineRenameField(
					initialName = parameter.name,
					textStyle = LocalUmamoTypography.current.labelSmall.copy(color = colors.text),
					cursorColor = colors.text,
					onCommit = rename.onCommit,
					onCancel = rename.onCancel,
					modifier = Modifier.weight(1f).padding(start = 4.dp),
				)
			} else {
				// One line, cut short: a name wrapped under itself in a narrow area grows the row by a line for every
				// letter that no longer fits.
				Text(
					text = parameter.name,
					style = LocalUmamoTypography.current.labelSmall,
					color = if (rangeOpen) colors.accent else colors.text,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.padding(start = 4.dp),
				)
			}
		}

		if (abs(value - parameter.default) > RESET_EPSILON) {
			IconButton(
				icon = LocalUmamoIcons.reset,
				onClick = { onCommitValue(parameter.default) },
				contentDescription = labels.reset,
				size = DpSize(20.dp, 20.dp),
				appearance = IconButtonAppearance.Filled(LocalUmamoShapes.current.small),
			)
			Spacer(modifier = Modifier.width(4.dp))
		}

		NumberField(
			value = value,
			onValueChange = onCommitValue,
			range = parameter.min..parameter.max,
			modifier = Modifier.width(64.dp),
			decimals = PARAMETER_FIELD_DECIMALS,
			step = numberFieldStepForSpan(parameter.max - parameter.min, PARAMETER_FIELD_DECIMALS),
			stackPosition = stackPosition,
			// The parameter's own rule, which the eval reads it through: a repeating value wraps, any other clamps.
			bringIntoRange = { raw -> parameter.wrapOrClamp(raw) },
			// A scrub drives the rig as it goes, as the slider does; its release still commits once, through onValueChange.
			onPreview = onPreview,
			onScrubCancel = onScrubCancel,
			// One travel crosses any range, so a 0..1 axis and a -30..30 one take the same hand motion.
			scrubTravel = PARAMETER_FIELD_SCRUB_TRAVEL,
		)
		// A fixed-width trailing slot whether or not this row offers a link edit, so the number
		// fields stay column-aligned across all rows.
		Spacer(modifier = Modifier.width(4.dp))
		Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
			if (link != null) {
				IconButton(
					icon = link.icon,
					onClick = link.onClick,
					contentDescription = link.contentDescription,
					size = DpSize(20.dp, 20.dp),
					appearance = IconButtonAppearance.Filled(LocalUmamoShapes.current.small),
					suppressFocus = true,
				)
			}
		}
	}
}

/**
 * The axis-name caption above a pad axis's range fields (user data, never localized).
 *
 * @param String name The axis parameter's display name.
 */
@Composable
internal fun RangeAxisLabel(name: String) {
	Text(
		text = name,
		style = LocalUmamoTypography.current.labelSmall,
		color = LocalUmamoColors.current.textMuted,
		modifier = Modifier.padding(start = 8.dp, top = 4.dp),
	)
}

/**
 * One parameter's extra fields editor.  Includes the minimum and maximum values, repeat, and notes.
 *
 * @param Parameter       parameter   The parameter the editor edits.
 * @param ParameterLabels labels      The panel's localized chrome.
 * @param Function        onSetRange  Called with (min, default, max) to commit a range edit.
 * @param Function        onSetRepeat Called with the new flag when the checkbox is clicked.
 * @param Function        onSetNote   Called with the typed note when an edit of it ends with a change.
 */
@Composable
internal fun ParameterExtraEditor(
	parameter: Parameter,
	labels: ParameterLabels,
	onSetRange: (Float, Float, Float) -> Unit,
	onSetRepeat: (Boolean) -> Unit,
	onSetNote: (String) -> Unit,
) {
	RangeFieldsRow(parameter, onSetRange)
	// The checkbox claims its own press, so a click on it never reaches the island and retargets the keyform sheet.
	Box(modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 2.dp)) {
		Checkbox(checked = parameter.repeat, onCheckedChange = onSetRepeat, label = labels.repeat)
	}
	Column(modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 6.dp)) {
		Text(
			text = labels.note,
			style = LocalUmamoTypography.current.labelSmall,
			color = LocalUmamoColors.current.textMuted,
			modifier = Modifier.padding(start = 2.dp, bottom = 2.dp),
		)
		// User entered data.  Whitespace is trimmed and newlines are replaced with spaces.
		CommitTextField(
			value = parameter.note,
			onCommit = onSetNote,
			placeholder = labels.notePlaceholder,
			modifier = Modifier.fillMaxWidth(),
		)
	}
}

/**
 * The min / default / max fields for one parameter's range, rendered inside its island while the range
 * editor is open.  Editing any field commits one undo step through the session (which normalizes
 * min <= max, clamps the default into the range, and brings the live pose back into it); the model then
 * refreshes the fields.  Any number of islands can hold an open range editor at once.
 *
 * @param Parameter parameter  The parameter whose range is edited.
 * @param Function  onSetRange Called with (min, default, max) to commit a range edit.
 */
@Composable
private fun RangeFieldsRow(parameter: Parameter, onSetRange: (Float, Float, Float) -> Unit) {
	Row(
		modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
		verticalAlignment = Alignment.Bottom,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		RangeField(
			label = stringResource(Res.string.parameter_range_min),
			value = parameter.min,
			modifier = Modifier.weight(1f),
			onCommit = { newMin -> onSetRange(newMin, parameter.default, parameter.max) },
		)
		RangeField(
			label = stringResource(Res.string.parameter_range_default),
			value = parameter.default,
			modifier = Modifier.weight(1f),
			onCommit = { newDefault -> onSetRange(parameter.min, newDefault, parameter.max) },
		)
		RangeField(
			label = stringResource(Res.string.parameter_range_max),
			value = parameter.max,
			modifier = Modifier.weight(1f),
			onCommit = { newMax -> onSetRange(parameter.min, parameter.default, newMax) },
		)
	}
}

/**
 * One labelled numeric field of the range editor (min / default / max).  The field clamps only to a wide
 * sanity bound; the session normalizes the resulting triple.
 *
 * @param String   label    The field's caption.
 * @param Float    value    The current value.
 * @param Modifier modifier The layout modifier (the caller supplies the row weight).
 * @param Function onCommit Called with the typed value when the field commits.
 */
@Composable
private fun RangeField(
	label: String,
	value: Float,
	modifier: Modifier = Modifier,
	onCommit: (Float) -> Unit,
) {
	Column(modifier = modifier) {
		Text(
			text = label,
			style = LocalUmamoTypography.current.labelSmall,
			color = LocalUmamoColors.current.textMuted,
			modifier = Modifier.padding(start = 2.dp, bottom = 2.dp),
		)
		NumberField(
			value = value,
			onValueChange = onCommit,
			range = RANGE_FIELD_LIMIT,
			modifier = Modifier.fillMaxWidth(),
			// The limit is a wide sanity clamp, not a display range, so the magnitude fill would be meaningless.
			showFill = false,
		)
	}
}