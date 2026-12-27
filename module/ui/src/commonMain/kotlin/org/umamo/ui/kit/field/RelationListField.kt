package org.umamo.ui.kit.field

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.VerticalScrollbarOverlay
import org.umamo.ui.kit.button.IconButton
import org.umamo.ui.kit.dragResizes
import org.umamo.ui.kit.menu.ContextMenuArea
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.kit.scrollbarGutter
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.theme.drawIcon

/** Edge length of a bound row's type glyph, matching [RelationField]'s. */
private val RELATION_ROW_GLYPH_SIZE = 14.dp

/** The bound-list height a relation list opens at. */
private val RELATION_LIST_DEFAULT_HEIGHT = 76.dp

/** The shortest the bound list may be dragged (about two rows). */
private val RELATION_LIST_MIN_HEIGHT = 44.dp

/** The tallest the bound list may be dragged. */
private val RELATION_LIST_MAX_HEIGHT = 320.dp

/** The grab handle's strip height at the bottom of the bound list. */
private val RELATION_GRIP_HEIGHT = 10.dp

/** The room between the bound list's frame and its rows. */
private val RELATION_LIST_PADDING = 2.dp

/** The box of a bound row's remove button, which a row's own control matches. */
val RELATION_ROW_BUTTON_SIZE = DpSize(16.dp, 16.dp)

/**
 * The multi-value sibling of [RelationField]: a scrollable list of bound entities, each row carrying its
 * type glyph, its name, and a remove button, over an add field that searches the remaining candidates and
 * offers the same eyedropper.  A grab handle under the list drags its height, so a long list can be given
 * room without the whole panel growing.
 *
 * The bound list is a set, not a sequence - for clip masks the order does not affect coverage - so rows are
 * not reorderable.
 *
 * Optionally tracks an active row (scrolling it into view), marks rows non-removable, and places a per-row
 * control before the remove button and one for the whole list beside the add field.
 *
 * @param T The bound entity type.
 * @param List      entries           The currently bound entities, in display order.
 * @param List      candidates        The entities the add field offers (the caller excludes those already bound).
 * @param Function  label             The display name of an entity (also what the add field's search matches).
 * @param Function  keyOf             The entity's STABLE identity, used to key its row.  Not the label: a display name
 *   comes from the source art and is not unique (a PSD routinely holds several "Layer 1"), so keying on it
 *   would let two rows share one key and reuse each other's per-row state.
 * @param Function  icon              The type glyph of an entity.
 * @param Function  onAdd             Binds an entity.
 * @param Function  onRemove          Unbinds an entity.
 * @param Modifier  modifier          The layout modifier.
 * @param Function? onPick            Arms an eyedropper pick, or null to omit the eyedropper.
 * @param Boolean   picking           Whether a pick armed by THIS field is in flight.
 * @param String    addPlaceholder    The muted text shown in the empty add field.
 * @param String    emptyLabel        The muted text shown when nothing is bound.
 * @param String    removeDescription The accessible label of a row's remove button.
 * @param String    pickDescription   The accessible label of the add field's eyedropper.
 * @param Dp?       height            The list's height when the caller holds it, or null for the list to hold its own.  The list
 *   leaves the composition whenever its row does (a tab change, a folded section, another selection), so only a
 *   caller-held height survives that.
 * @param Function? onHeightChange    Receives each dragged height, for a caller that holds it.
 * @param Function? entryMenu         A bound row's context menu, as the builder to call when it opens, or null for rows with
 *   none.
 * @param Any?      activeKey         The [keyOf] of the active row, or null for none.
 * @param Function? onActivate        Makes a clicked row active, or null to disable row activation.
 * @param Function  removable         Whether a row can be removed; non-removable rows reserve the button's space for alignment.
 * @param Function? entryControl      A control of the row's own, drawn before its remove button, or null for none.
 * @param Function? addFieldAction    A control for the whole list, drawn after the add field and as tall as it, or null for none.
 */
@Composable
fun <T> RelationListField(
	entries: List<T>,
	candidates: List<T>,
	label: (T) -> String,
	keyOf: (T) -> Any,
	icon: (T) -> UmamoIcon,
	onAdd: (T) -> Unit,
	onRemove: (T) -> Unit,
	modifier: Modifier = Modifier,
	onPick: (() -> Unit)? = null,
	picking: Boolean = false,
	addPlaceholder: String = "",
	emptyLabel: String = "",
	removeDescription: String = "",
	pickDescription: String = "",
	height: Dp? = null,
	onHeightChange: ((Dp) -> Unit)? = null,
	entryMenu: (@Composable (T) -> (() -> List<MenuItem>))? = null,
	activeKey: Any? = null,
	onActivate: ((T) -> Unit)? = null,
	removable: (T) -> Boolean = { true },
	entryControl: (@Composable (T) -> Unit)? = null,
	addFieldAction: (@Composable () -> Unit)? = null,
) {
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	val typography = LocalUmamoTypography.current
	val scrollState = rememberScrollState()
	var ownHeight by remember { mutableStateOf(RELATION_LIST_DEFAULT_HEIGHT) }
	val listHeight = (height ?: ownHeight).coerceIn(RELATION_LIST_MIN_HEIGHT, RELATION_LIST_MAX_HEIGHT)
	var viewportHeight by remember { mutableIntStateOf(0) }
	// Where the active row sits among the rows, top to bottom, in pixels from the first row's top.
	var activeRowSpan by remember { mutableStateOf<IntRange?>(null) }
	val listPadding = with(LocalDensity.current) { RELATION_LIST_PADDING.roundToPx() }

	// Scroll a newly activated row into view.
	LaunchedEffect(activeKey, activeRowSpan) {
		val span = activeRowSpan ?: return@LaunchedEffect

		// Keep the list's padding around the scrolled-to row.
		if (span.first - listPadding < scrollState.value) {
			scrollState.scrollTo(span.first - listPadding)
		} else if (viewportHeight > 0 && span.last + listPadding > scrollState.value + viewportHeight) {
			scrollState.scrollTo(span.last + listPadding - viewportHeight)
		}
	}

	Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
		Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
			RelationField(
				selected = null,
				candidates = candidates,
				label = label,
				icon = icon,
				onSelect = { candidate -> candidate?.let(onAdd) },
				modifier = Modifier.weight(1f),
				onPick = onPick,
				picking = picking,
				placeholder = addPlaceholder,
				pickDescription = pickDescription,
			)
			addFieldAction?.invoke()
		}
		Box(
			modifier =
				Modifier
					.fillMaxWidth()
					.height(listHeight)
					.onSizeChanged { size -> viewportHeight = size.height }
					.clip(shapes.small)
					.background(colors.tabBackground)
					.border(1.dp, colors.controlBorder, shapes.small),
		) {
			Column(
				modifier =
					Modifier
						.fillMaxWidth()
						.verticalScroll(scrollState)
						.padding(start = RELATION_LIST_PADDING, top = RELATION_LIST_PADDING, end = RELATION_LIST_PADDING + scrollbarGutter(scrollState), bottom = RELATION_LIST_PADDING),
			) {
				if (entries.isEmpty()) {
					Text(
						text = emptyLabel,
						style = typography.bodySmall,
						color = colors.textDisabled,
						maxLines = 1,
						modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
					)
				} else {
					for (entry in entries) {
						val entryKey = keyOf(entry)

						key(entryKey) {
							val active = activeKey != null && entryKey == activeKey
							val row: @Composable () -> Unit = {
								RelationBoundRow(
									label = label(entry),
									icon = icon(entry),
									removeDescription = removeDescription,
									onRemove = if (removable(entry)) ({ onRemove(entry) }) else null,
									active = active,
									onActivate = onActivate?.let { activate -> { activate(entry) } },
									control = entryControl?.let { control -> { control(entry) } },
								)
							}
							val placed =
								if (active) {
									Modifier.onGloballyPositioned { coordinates ->
										val top = coordinates.positionInParent().y.toInt()
										activeRowSpan = top..top + coordinates.size.height
									}
								} else {
									Modifier
								}

							Box(modifier = Modifier.fillMaxWidth().then(placed)) {
								if (entryMenu != null) {
									ContextMenuArea(itemsOnOpen = entryMenu(entry), modifier = Modifier.fillMaxWidth(), content = row)
								} else {
									row()
								}
							}
						}
					}
				}
			}
			VerticalScrollbarOverlay(scrollState)
		}
		// The resize grab handle: Blender puts it under the list, centered.
		Box(
			modifier =
				Modifier
					.fillMaxWidth()
					.height(RELATION_GRIP_HEIGHT)
					// The grip drags the list's own height; the panel around it is untouched (this is not an area
					// splitter).
					.dragResizes(
						size = { listHeight },
						min = RELATION_LIST_MIN_HEIGHT,
						max = RELATION_LIST_MAX_HEIGHT,
						orientation = Orientation.Vertical,
						hoverIcon = PointerIcon.Hand,
						onResize = { dragged ->
							ownHeight = dragged
							onHeightChange?.invoke(dragged)
						},
					),
			contentAlignment = Alignment.Center,
		) {
			Canvas(modifier = Modifier.size(RELATION_ROW_GLYPH_SIZE)) {
				drawIcon(LocalUmamoIcons.gripHorizontal, colors.textMuted)
			}
		}
	}
}

/**
 * One bound row inside a [RelationListField]: the entity's type glyph and name, then the row's own control and its
 * remove button.  When [onActivate] is set, clicking activates the row and highlights the active one.
 *
 * @param String    label             The entity's display name.
 * @param UmamoIcon icon              The entity's type glyph.
 * @param String    removeDescription The accessible label of the remove button.
 * @param Function? onRemove          Unbinds this entity, or null for a row that cannot be removed.
 * @param Boolean   active            Whether this is the list's active row.
 * @param Function? onActivate        Makes this row active, or null when row clicking is disabled.
 * @param Function? control           The row's own control, drawn before the remove button, or null for none.
 */
@Composable
private fun RelationBoundRow(
	label: String,
	icon: UmamoIcon,
	removeDescription: String,
	onRemove: (() -> Unit)?,
	active: Boolean,
	onActivate: (() -> Unit)?,
	control: (@Composable () -> Unit)?,
) {
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	val interaction = remember { MutableInteractionSource() }
	val hovered by interaction.collectIsHoveredAsState()
	// The Outliner's selected row: at full strength the fill is as bright as the row's muted glyphs, and in the dark
	// theme it is the very color of a lit one.
	val background =
		when {
			active -> colors.selection.copy(alpha = 0.75f)
			hovered && onActivate != null -> colors.rowHover
			else -> Color.Transparent
		}
	val borderColor = if (active) colors.selection else Color.Transparent
	var rowModifier = Modifier.fillMaxWidth().background(background, shapes.small).border(1.dp, borderColor, shapes.small)

	if (onActivate != null) {
		rowModifier =
			rowModifier
				.semantics { selected = active }
				// Not focusable: a click here must leave the keyboard with the shell root.
				.focusProperties { canFocus = false }
				.clickable(interactionSource = interaction, indication = null, onClick = onActivate)
	}

	Row(
		modifier = rowModifier.padding(horizontal = 2.dp, vertical = 1.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Canvas(modifier = Modifier.size(RELATION_ROW_GLYPH_SIZE)) {
			drawIcon(icon, if (active) colors.selectionText else colors.textMuted)
		}
		Spacer(modifier = Modifier.width(6.dp))
		Text(
			text = label,
			style = LocalUmamoTypography.current.bodySmall,
			color = if (active) colors.selectionText else colors.text,
			maxLines = 1,
			modifier = Modifier.weight(1f),
		)
		control?.invoke()

		if (onRemove != null) {
			IconButton(
				icon = LocalUmamoIcons.close,
				onClick = onRemove,
				contentDescription = removeDescription,
				size = RELATION_ROW_BUTTON_SIZE,
				glyphSize = 12.dp,
			)
		} else {
			Spacer(modifier = Modifier.size(RELATION_ROW_BUTTON_SIZE))
		}
	}
}