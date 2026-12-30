package org.umamo.ui.kit.container

/**
 * Sentinel [OverflowSlotSpec.minWidthPx] and measure bound meaning "no limit" - a slot that is measured at
 * whatever width it asks for, and collapses whole rather than compressing.
 */
internal const val OVERFLOW_WIDTH_UNBOUNDED = Int.MAX_VALUE

/**
 * What one declared slot is for the pure-geometry packer.
 */
internal enum class OverflowSlotKind {
	/** Collapses into the overflow dropdown when the strip runs out of room. */
	Collapsible,

	/** Always placed, even when that overflows the strip. */
	Pinned,

	/** A weighted gap that absorbs leftover width; never collapses and never carries spacing. */
	Flexible,
}

/**
 * One declared slot, stripped of its content.
 *
 * @property OverflowSlotKind kind       How the slot behaves when width runs short.
 * @property Float            weight     The share of leftover width, for [OverflowSlotKind.Flexible] only.
 * @property Int              minWidthPx For a Collapsible slot, the narrowest it may be squeezed to before
 *                                       it collapses instead; for a Flexible gap, the separation it never closes below.  0 means a control is
 *                                       placed at its natural width or not at all, and a gap may close completely.
 */
internal data class OverflowSlotSpec(
	val kind: OverflowSlotKind,
	val weight: Float = 0f,
	val minWidthPx: Int = 0,
)

/**
 * One slot that made it onto the strip, at its resolved position.
 *
 * @property Int slotIndex The slot's index in the declared list.
 * @property Int xPx       The slot's left edge, relative to the strip.
 * @property Int widthPx   The slot's resolved width; for a Flexible gap, its floor plus its share of the
 *                         leftover.
 */
internal data class OverflowPlacement(
	val slotIndex: Int,
	val xPx: Int,
	val widthPx: Int,
)

/**
 * The resolved strip: what is placed and where, what collapsed, and where the overflow chip goes.
 *
 * @property List placements           The placed slots in declaration order.
 * @property List collapsedSlotIndices The slots that did not fit, in declaration order.
 * @property Int? overflowButtonXPx    The chip's left edge, or null when nothing collapsed.
 * @property Int  contentWidthPx       The extent the strip actually occupies.
 */
internal data class OverflowRowPacking(
	val placements: List<OverflowPlacement>,
	val collapsedSlotIndices: List<Int>,
	val overflowButtonXPx: Int?,
	val contentWidthPx: Int,
)

/**
 * Decides which slots fit on the strip, at which x, and how wide each flexible gap resolves to.
 *
 * Widths are pulled lazily via [slotWidthPx] so collapsible slots past the collapse point are skipped.
 * Zero-width slots are dropped with no spacing and excluded from the dropdown.
 *
 * @param List     slots                   The declared slots, in declaration order.
 * @param Int      availableWidthPx        The strip's width; ignored for collapsing when [boundedWidth] is false.
 * @param Boolean  boundedWidth            When false, nothing collapses and flexible gaps stay at their floor.
 * @param Int      spacingPx               The gap between two adjacent placed slots.
 * @param Int      overflowButtonWidthPx   The measured width of the trailing overflow chip.
 * @param Set      preCollapsedSlotIndices Collapsible slots ruled out by a previous pass, skipped without measuring.
 * @param Function slotWidthPx             Reports one slot's repeatable, side-effect-free width at a given maximum.
 * @return OverflowRowPacking The resolved strip.
 */
internal fun packOverflowRow(
	slots: List<OverflowSlotSpec>,
	availableWidthPx: Int,
	boundedWidth: Boolean,
	spacingPx: Int,
	overflowButtonWidthPx: Int,
	preCollapsedSlotIndices: Set<Int> = emptySet(),
	slotWidthPx: (slotIndex: Int, maxWidthPx: Int) -> Int,
): OverflowRowPacking {
	// Measure pinned slots up front so earlier collapsible slots reserve space for them.
	val pinnedWidths = HashMap<Int, Int>(slots.size)
	slots.forEachIndexed { slotIndex, slot ->
		if (slot.kind == OverflowSlotKind.Pinned) {
			pinnedWidths[slotIndex] = slotWidthPx(slotIndex, OVERFLOW_WIDTH_UNBOUNDED)
		}
	}
	// Suffix width owed to later pinned slots (with one gap each) and flexible gap floors.
	val reservedWidthAfter = IntArray(slots.size + 1)

	for (slotIndex in slots.indices.reversed()) {
		val slot = slots[slotIndex]
		val pinnedWidth = pinnedWidths[slotIndex] ?: 0
		val ownReserve =
			when {
				slot.kind == OverflowSlotKind.Flexible -> slot.minWidthPx
				pinnedWidth > 0 -> pinnedWidth + spacingPx
				else -> 0
			}
		reservedWidthAfter[slotIndex] = reservedWidthAfter[slotIndex + 1] + ownReserve
	}

	// Walk without reserving chip width first; only re-walk with the chip reserve if something collapsed.
	val withoutChip = walkStrip(slots, availableWidthPx, boundedWidth, spacingPx, 0, preCollapsedSlotIndices, reservedWidthAfter, pinnedWidths, slotWidthPx)
	val walk =
		if (withoutChip.collapsedSlotIndices.isEmpty() || overflowButtonWidthPx == 0) {
			withoutChip
		} else {
			walkStrip(
				slots,
				availableWidthPx,
				boundedWidth,
				spacingPx,
				overflowButtonWidthPx,
				preCollapsedSlotIndices,
				reservedWidthAfter,
				pinnedWidths,
				slotWidthPx,
			)
		}

	val placedIndices = walk.placedIndices
	val placedWidths = walk.placedWidths
	val collapsedSlotIndices = walk.collapsedSlotIndices
	// The reserved chip width returns to the flexible gaps whenever nothing actually collapsed.
	val overflowReservePx =
		if (collapsedSlotIndices.isEmpty()) {
			0
		} else {
			overflowButtonWidthPx + spacingPx
		}
	val leftoverPx =
		if (boundedWidth) {
			(availableWidthPx - walk.usedPx - overflowReservePx).coerceAtLeast(0)
		} else {
			0
		}
	distributeFlexibleWidths(slots, placedIndices, placedWidths, leftoverPx)

	val placements = mutableListOf<OverflowPlacement>()
	var xPx = 0
	var previousPlacedWasFlexible = false
	placedIndices.forEachIndexed { placedIndex, slotIndex ->
		val isFlexible = slots[slotIndex].kind == OverflowSlotKind.Flexible

		if (placedIndex > 0 && !previousPlacedWasFlexible && !isFlexible) {
			xPx += spacingPx
		}

		placements.add(OverflowPlacement(slotIndex = slotIndex, xPx = xPx, widthPx = placedWidths[placedIndex]))
		xPx += placedWidths[placedIndex]
		previousPlacedWasFlexible = isFlexible
	}

	val overflowButtonXPx =
		if (collapsedSlotIndices.isEmpty()) {
			null
		} else {
			(availableWidthPx - overflowButtonWidthPx).coerceAtLeast(0)
		}
	val contentWidthPx = maxOf(xPx, overflowButtonXPx?.plus(overflowButtonWidthPx) ?: 0)

	return OverflowRowPacking(
		placements = placements,
		collapsedSlotIndices = collapsedSlotIndices,
		overflowButtonXPx = overflowButtonXPx,
		contentWidthPx = contentWidthPx,
	)
}

/**
 * One walk's outcome, before the flexible gaps are sized and the slots are positioned.
 *
 * @property MutableList placedIndices        The placed slots, in declaration order.
 * @property MutableList placedWidths         Each placed slot's width, parallel to [placedIndices].
 * @property MutableList collapsedSlotIndices The slots that did not fit.
 * @property Int         usedPx               The width the placed slots and their spacing consumed.
 */
private class StripWalk(
	val placedIndices: MutableList<Int>,
	val placedWidths: MutableList<Int>,
	val collapsedSlotIndices: MutableList<Int>,
	val usedPx: Int,
)

/**
 * Admits slots left to right against a budget, collapsing from the first one that does not fit; a slot
 * declaring [OverflowSlotSpec.minWidthPx] compresses toward that floor before it collapses.
 *
 * @param List     slots                   The declared slots, in declaration order.
 * @param Int      availableWidthPx        The strip's width.
 * @param Boolean  boundedWidth            False when the strip has no real width, so nothing collapses.
 * @param Int      spacingPx               The gap between two adjacent placed slots.
 * @param Int      reservedForChipPx       Width held back for the trailing overflow chip.
 * @param Set      preCollapsedSlotIndices Collapsible slots an earlier pass already ruled out.
 * @param IntArray reservedWidthAfter      Width already owed at or after each index - pinned slots' widths
 *                                         and flexible gaps' floors - so an earlier control cannot take room its successors have a claim on.
 * @param Map      pinnedWidths            The pinned slots' already-measured widths.
 * @param Function slotWidthPx             Measures one slot at a given maximum width.
 * @return StripWalk What was placed, what collapsed, and how much width it took.
 */
private fun walkStrip(
	slots: List<OverflowSlotSpec>,
	availableWidthPx: Int,
	boundedWidth: Boolean,
	spacingPx: Int,
	reservedForChipPx: Int,
	preCollapsedSlotIndices: Set<Int>,
	reservedWidthAfter: IntArray,
	pinnedWidths: Map<Int, Int>,
	slotWidthPx: (slotIndex: Int, maxWidthPx: Int) -> Int,
): StripWalk {
	val budgetPx = (availableWidthPx - reservedForChipPx).coerceAtLeast(0)
	val placedIndices = mutableListOf<Int>()
	val placedWidths = mutableListOf<Int>()
	val collapsedSlotIndices = mutableListOf<Int>()
	var usedPx = 0
	var previousWasFlexible = false
	var anythingPlaced = false
	var collapsing = false

	slots.forEachIndexed { slotIndex, slot ->
		if (slot.kind == OverflowSlotKind.Flexible) {
			// Reserve the gap's floor during the walk; leftover width is added afterwards.
			placedIndices.add(slotIndex)
			placedWidths.add(slot.minWidthPx)
			usedPx += slot.minWidthPx
			previousWasFlexible = true
			anythingPlaced = true

			return@forEachIndexed
		}

		// Skip measuring further collapsible slots past the collapse point; pinned slots still proceed.
		if (slot.kind == OverflowSlotKind.Collapsible && (collapsing || slotIndex in preCollapsedSlotIndices)) {
			collapsing = true
			collapsedSlotIndices.add(slotIndex)

			return@forEachIndexed
		}

		// A flexible gap IS the separation, so it suppresses spacing on both sides.
		val leadingSpacingPx =
			if (anythingPlaced && !previousWasFlexible) {
				spacingPx
			} else {
				0
			}
		val roomPx = budgetPx - usedPx - leadingSpacingPx - reservedWidthAfter[slotIndex + 1]
		val compressible = slot.kind == OverflowSlotKind.Collapsible && boundedWidth && slot.minWidthPx > 0

		if (compressible && roomPx < slot.minWidthPx) {
			collapsing = true
			collapsedSlotIndices.add(slotIndex)

			return@forEachIndexed
		}

		// Let compressible slots shrink to make room for trailing non-compressible controls, down to minWidthPx.
		val measureMaxPx =
			if (compressible) {
				maxOf(slot.minWidthPx, roomPx - collapsibleTailWidthPx(slots, slotIndex, spacingPx, preCollapsedSlotIndices, slotWidthPx))
			} else {
				OVERFLOW_WIDTH_UNBOUNDED
			}
		val width = pinnedWidths[slotIndex] ?: slotWidthPx(slotIndex, measureMaxPx)

		if (width == 0) {
			return@forEachIndexed
		}

		if (slot.kind == OverflowSlotKind.Collapsible && boundedWidth && !compressible && width > roomPx) {
			collapsing = true
			collapsedSlotIndices.add(slotIndex)

			return@forEachIndexed
		}

		placedIndices.add(slotIndex)
		placedWidths.add(width)
		usedPx += leadingSpacingPx + width
		previousWasFlexible = false
		anythingPlaced = true
	}

	return StripWalk(placedIndices, placedWidths, collapsedSlotIndices, usedPx)
}

/**
 * The width the collapsible controls declared AFTER [slotIndex] need, so a compressible slot can leave
 * room for them instead of taking its natural width and pushing them off the strip.
 *
 * Only non-compressible slots count: a second compressible slot could give up width of its own, so
 * charging its natural width here would make the first one yield more than it has to.
 *
 * @param List     slots                   The declared slots, in declaration order.
 * @param Int      slotIndex               The compressible slot the tail is being costed for.
 * @param Int      spacingPx               The gap between two adjacent placed slots.
 * @param Set      preCollapsedSlotIndices Slots an earlier pass already ruled out; they cost nothing.
 * @param Function slotWidthPx             Measures one slot at a given maximum width.
 * @return Int The tail's width including the gap in front of each entry.
 */
private fun collapsibleTailWidthPx(
	slots: List<OverflowSlotSpec>,
	slotIndex: Int,
	spacingPx: Int,
	preCollapsedSlotIndices: Set<Int>,
	slotWidthPx: (slotIndex: Int, maxWidthPx: Int) -> Int,
): Int {
	var tailPx = 0

	for (laterIndex in slotIndex + 1 until slots.size) {
		val later = slots[laterIndex]

		if (later.kind != OverflowSlotKind.Collapsible || later.minWidthPx > 0 || laterIndex in preCollapsedSlotIndices) {
			continue
		}

		val laterWidth = slotWidthPx(laterIndex, OVERFLOW_WIDTH_UNBOUNDED)

		if (laterWidth > 0) {
			tailPx += laterWidth + spacingPx
		}
	}

	return tailPx
}

/**
 * Shares [leftoverPx] out across the placed flexible gaps in proportion to their weights, writing the
 * results back into [placedWidths].  Largest-remainder rather than plain rounding, so the parts sum to
 * exactly the leftover and the strip's right edge lands where the caller expects it to.
 *
 * @param List        slots         The declared slots, for their kinds and weights.
 * @param List        placedIndices The slot index behind each entry of [placedWidths].
 * @param MutableList placedWidths  The resolved widths, mutated in place.
 * @param Int         leftoverPx    The width to share out.
 */
private fun distributeFlexibleWidths(
	slots: List<OverflowSlotSpec>,
	placedIndices: List<Int>,
	placedWidths: MutableList<Int>,
	leftoverPx: Int,
) {
	if (leftoverPx <= 0) {
		return
	}

	val flexiblePositions =
		placedIndices.indices.filter { position ->
			val slot = slots[placedIndices[position]]
			slot.kind == OverflowSlotKind.Flexible && slot.weight > 0f
		}

	if (flexiblePositions.isEmpty()) {
		return
	}

	val totalWeight = flexiblePositions.sumOf { position -> slots[placedIndices[position]].weight.toDouble() }
	var assignedPx = 0
	val fractions = DoubleArray(flexiblePositions.size)
	flexiblePositions.forEachIndexed { flexibleIndex, position ->
		val exact = leftoverPx * slots[placedIndices[position]].weight / totalWeight
		val whole = exact.toInt()
		// Add to the floor reserved during the walk; leftover is space beyond the floors.
		placedWidths[position] = placedWidths[position] + whole
		fractions[flexibleIndex] = exact - whole
		assignedPx += whole
	}
	// Hand the rounding remainder to the largest fractional parts, earliest gap first on a tie.
	val byLargestFraction = flexiblePositions.indices.sortedWith(compareByDescending<Int> { fractions[it] }.thenBy { it })
	var remainderPx = leftoverPx - assignedPx
	var cursor = 0

	while (remainderPx > 0 && byLargestFraction.isNotEmpty()) {
		val position = flexiblePositions[byLargestFraction[cursor % byLargestFraction.size]]
		placedWidths[position] = placedWidths[position] + 1
		remainderPx -= 1
		cursor += 1
	}
}