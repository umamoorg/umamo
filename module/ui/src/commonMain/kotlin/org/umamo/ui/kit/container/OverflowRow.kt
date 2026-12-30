package org.umamo.ui.kit.container

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.kit.chip.PopupChip
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons

/** The inset around one collapsed control inside the overflow panel. */
private val OVERFLOW_MENU_ROW_PADDING_HORIZONTAL = 8.dp

/** The gap between two stacked controls inside the overflow panel. */
private val OVERFLOW_MENU_ROW_PADDING_VERTICAL = 2.dp

/** Minimum separation kept by a flexible gap, matching the default spacing between controls. */
val FLEXIBLE_SPACE_MIN_WIDTH = 8.dp

/**
 * Declares controls for an [OverflowRow].  This is a non-composable builder (like LazyListScope) so the
 * row can retain each item body and compose only the subset placed in the strip or overflow panel.
 * Read CompositionLocals inside item bodies.
 */
interface OverflowRowScope {
	/**
	 * A control that collapses into the overflow dropdown from the end when width runs short.  When
	 * [minWidth] is specified, the control shrinks down to that floor before collapsing.
	 *
	 * @param Any?     key      Stable slot identity; defaults to declaration index.
	 * @param Dp       minWidth Minimum width before collapsing, or unspecified to never compress.
	 * @param Function content  The control.
	 */
	fun item(key: Any? = null, minWidth: Dp = Dp.Unspecified, content: @Composable () -> Unit)

	/**
	 * A control that is always placed on the strip, even if placing it overflows.
	 *
	 * @param Any?     key     Stable slot identity; see [item].
	 * @param Function content The control.
	 */
	fun pinnedItem(key: Any? = null, content: @Composable () -> Unit)

	/**
	 * A weighted gap that absorbs leftover width without adding spacing on either side.
	 *
	 * @param Float weight   This gap's share of leftover width.
	 * @param Dp    minWidth Minimum separation reserved before adjacent controls are admitted.
	 */
	fun flexibleSpace(weight: Float = 1f, minWidth: Dp = FLEXIBLE_SPACE_MIN_WIDTH)
}

/**
 * One declared slot: its identity, how it behaves when width runs short, and its body.
 *
 * @property Any              key      The slot's stable identity, also its subcomposition slot id.
 * @property OverflowSlotKind kind     How the slot behaves when width runs short.
 * @property Float            weight   The share of leftover width, for a Flexible slot.
 * @property Dp               minWidth A control's squeeze floor, or a gap's minimum separation.
 * @property Function?        content  The control, or null for a Flexible gap.
 */
private class OverflowSlot(
	val key: Any,
	val kind: OverflowSlotKind,
	val weight: Float,
	val minWidth: Dp,
	val content: (@Composable () -> Unit)?,
)

/** Subcomposition slot ids, wrapped so a caller's item key can never collide with the overflow chip's. */
private sealed interface OverflowSlotId {
	data class Item(val key: Any) : OverflowSlotId

	data object OverflowButton : OverflowSlotId
}

/** Collects the declared slots into a plain list; rebuilt on every recomposition, never remembered. */
private class OverflowRowCollector : OverflowRowScope {
	val slots = mutableListOf<OverflowSlot>()

	override fun item(key: Any?, minWidth: Dp, content: @Composable () -> Unit) {
		add(key, OverflowSlotKind.Collapsible, weight = 0f, minWidth = minWidth, content = content)
	}

	override fun pinnedItem(key: Any?, content: @Composable () -> Unit) {
		add(key, OverflowSlotKind.Pinned, weight = 0f, minWidth = Dp.Unspecified, content = content)
	}

	override fun flexibleSpace(weight: Float, minWidth: Dp) {
		add(key = null, kind = OverflowSlotKind.Flexible, weight = weight, minWidth = minWidth, content = null)
	}

	/**
	 * Appends one slot, defaulting its key to the declaration index and rejecting duplicates.
	 *
	 * @param Any?             key      The caller's key, or null to key by declaration index.
	 * @param OverflowSlotKind kind     How the slot behaves when width runs short.
	 * @param Float            weight   The share of leftover width, for a Flexible gap.
	 * @param Dp               minWidth The narrowest the control may be squeezed to, or unspecified.
	 * @param Function?        content  The control, or null for a Flexible gap.
	 */
	private fun add(key: Any?, kind: OverflowSlotKind, weight: Float, minWidth: Dp, content: (@Composable () -> Unit)?) {
		val slotKey = key ?: slots.size
		// Duplicate keys would merge subcompositions and swap slot state.
		require(slots.none { existing -> existing.key == slotKey }) { "duplicate OverflowRow slot key: $slotKey" }
		slots.add(OverflowSlot(key = slotKey, kind = kind, weight = weight, minWidth = minWidth, content = content))
	}
}

/**
 * A horizontal strip whose trailing controls collapse into an overflow dropdown when width runs short.
 * Uses [SubcomposeLayout] and reads each item's max intrinsic width, so items must be intrinsically
 * sized; zero-width items are skipped with no spacing.  Avoid placing inside parents that query
 * intrinsic sizes.
 *
 * @param Modifier  modifier                   The layout modifier.
 * @param Dp        horizontalSpacing          The gap between adjacent controls.
 * @param Alignment verticalAlignment          How controls align across the strip's height.
 * @param String    overflowContentDescription The overflow chip's accessible label and tooltip.
 * @param Function  content                    Declares the controls; see [OverflowRowScope].
 */
@Composable
fun OverflowRow(
	modifier: Modifier = Modifier,
	horizontalSpacing: Dp = 8.dp,
	verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
	overflowContentDescription: String = stringResource(Res.string.header_more),
	content: OverflowRowScope.() -> Unit,
) {
	val collector = OverflowRowCollector()
	collector.content()
	val slots = collector.slots
	var overflowExpanded by remember { mutableStateOf(false) }
	// Keys compare cheaply, whereas slot lambdas are new instances on every recomposition.
	val collapsedKeys = remember { mutableStateOf<List<Any>>(emptyList()) }
	// Reusing collapsedKeys while width and slot list match drops the slot that triggered the collapse
	// on the next pass, avoiding an unplaced composition lingering in the semantics tree.
	val lastPackKey = remember { mutableStateOf<Pair<Int, List<Any>>?>(null) }
	// Cache the chip width so its space stays reserved even when the chip is not composed.
	val overflowButtonWidthPx = remember { mutableStateOf(0) }

	SubcomposeLayout(modifier = modifier) { constraints ->
		val slotConstraints = Constraints(maxHeight = constraints.maxHeight)
		val spacingPx = horizontalSpacing.roundToPx()
		val slotKeys = slots.map { slot -> slot.key }
		val packKey = constraints.maxWidth to slotKeys
		// Re-evaluate from scratch when width or slot keys change so widened strips can re-admit items.
		val preCollapsed =
			if (lastPackKey.value == packKey) {
				slots.indices.filterTo(mutableSetOf()) { slotIndex -> slotKeys[slotIndex] in collapsedKeys.value }
			} else {
				emptySet()
			}

		// Query widths via intrinsics during packing so each placed slot is measured exactly once.
		val measurables = HashMap<Int, Measurable>(slots.size)
		val naturalWidthPx = HashMap<Int, Int>(slots.size)

		/**
		 * The measurable for an item slot, subcomposed on first use.
		 *
		 * @param Int slotIndex The slot's index.
		 * @return Measurable The item's one measurable.
		 */
		fun measurableFor(slotIndex: Int): Measurable =
			measurables.getOrPut(slotIndex) {
				val slot = slots[slotIndex]
				subcompose(OverflowSlotId.Item(slot.key)) {
					// Wrap in a Row so multi-control items stay indivisible and subcompose yields one measurable.
					Row(verticalAlignment = verticalAlignment, horizontalArrangement = Arrangement.spacedBy(horizontalSpacing)) {
						slot.content?.invoke()
					}
				}.first()
			}
		val packing =
			packOverflowRow(
				slots =
					slots.map { slot ->
						OverflowSlotSpec(
							kind = slot.kind,
							weight = slot.weight,
							minWidthPx = if (slot.minWidth == Dp.Unspecified) 0 else slot.minWidth.roundToPx(),
						)
					},
				availableWidthPx = constraints.maxWidth,
				boundedWidth = constraints.hasBoundedWidth,
				spacingPx = spacingPx,
				overflowButtonWidthPx = overflowButtonWidthPx.value,
				preCollapsedSlotIndices = preCollapsed,
			) { slotIndex, maxWidthPx ->
				val natural = naturalWidthPx.getOrPut(slotIndex) { measurableFor(slotIndex).maxIntrinsicWidth(constraints.maxHeight) }
				if (maxWidthPx == OVERFLOW_WIDTH_UNBOUNDED) natural else minOf(natural, maxWidthPx.coerceAtLeast(0))
			}
		val placeables = HashMap<Int, Placeable>(packing.placements.size)

		for (placement in packing.placements) {
			if (slots[placement.slotIndex].kind == OverflowSlotKind.Flexible) {
				continue
			}

			placeables[placement.slotIndex] = measurableFor(placement.slotIndex).measure(slotConstraints.copy(maxWidth = placement.widthPx))
		}

		val collapsed = packing.collapsedSlotIndices.map { slotIndex -> slotKeys[slotIndex] }

		if (collapsedKeys.value != collapsed) {
			collapsedKeys.value = collapsed
		}

		if (lastPackKey.value != packKey) {
			lastPackKey.value = packKey
		}

		val overflowPlaceable =
			if (collapsed.isEmpty()) {
				null
			} else {
				subcompose(OverflowSlotId.OverflowButton) {
					val collapsedSlots = slots.filter { slot -> slot.key in collapsed }
					PopupChip(
						contentDescription = overflowContentDescription,
						icon = LocalUmamoIcons.dots,
						expanded = overflowExpanded,
						onExpandedChange = { next -> overflowExpanded = next },
					) {
						collapsedSlots.forEach { slot ->
							key(slot.key) {
								OverflowMenuRow { slot.content?.invoke() }
							}
						}
					}
				}.first().measure(slotConstraints)
			}

		if (overflowPlaceable != null && overflowButtonWidthPx.value != overflowPlaceable.width) {
			// Record the real chip width after the first overflow so subsequent passes reserve it accurately.
			overflowButtonWidthPx.value = overflowPlaceable.width
		}

		// Close the overflow panel if the strip widened and hid the anchor chip.
		if (collapsed.isEmpty() && overflowExpanded) {
			overflowExpanded = false
		}

		// Include the overflow chip so it is not clipped when it is taller than the items.
		val contentHeight = maxOf(placeables.values.maxOfOrNull { it.height } ?: 0, overflowPlaceable?.height ?: 0)
		val height = constraints.constrainHeight(contentHeight)
		layout(constraints.constrainWidth(packing.contentWidthPx), height) {
			packing.placements.forEach { placement ->
				val placeable = placeables[placement.slotIndex] ?: return@forEach
				placeable.place(x = placement.xPx, y = verticalAlignment.align(placeable.height, height))
			}
			val buttonXPx = packing.overflowButtonXPx

			if (overflowPlaceable != null && buttonXPx != null) {
				overflowPlaceable.place(x = buttonXPx, y = verticalAlignment.align(overflowPlaceable.height, height))
			}
		}
	}
}

/**
 * One control's row inside the overflow panel.  Collapses to zero size when the control renders nothing.
 *
 * @param Function content The collapsed control.
 */
@Composable
private fun OverflowMenuRow(content: @Composable () -> Unit) {
	Layout(content = content) { measurables, constraints ->
		val horizontalPaddingPx = OVERFLOW_MENU_ROW_PADDING_HORIZONTAL.roundToPx()
		val verticalPaddingPx = OVERFLOW_MENU_ROW_PADDING_VERTICAL.roundToPx()
		val placeables = measurables.map { measurable -> measurable.measure(constraints) }
		val contentWidth = placeables.maxOfOrNull { placeable -> placeable.width } ?: 0

		if (contentWidth == 0) {
			return@Layout layout(0, 0) {}
		}

		val contentHeight = placeables.maxOf { placeable -> placeable.height }
		layout(contentWidth + horizontalPaddingPx * 2, contentHeight + verticalPaddingPx * 2) {
			placeables.forEach { placeable -> placeable.place(horizontalPaddingPx, verticalPaddingPx) }
		}
	}
}