package org.umamo.ui.kit

import androidx.compose.ui.geometry.Offset

/**
 * Cursor-wrap bookkeeping for a gesture that warps the OS cursor: tracks the accumulated wrap offset, guards
 * against stale pre-warp events, and folds the actual landed position.
 *
 * @param Function warp Warps the OS cursor to an absolute screen position and returns where it landed, or null
 *                      when unsupported; defaults to [warpCursor].
 */
internal class CursorWrapState(
	private val warp: (Float, Float) -> Offset? = ::warpCursor,
) {
	/**
	 * The sum of every cursor-wrap teleport in the current gesture.  The gesture is driven by a "virtual" pointer
	 * (raw position + this offset) that keeps moving as if the cursor had never wrapped.
	 */
	var wrapOffset: Offset = Offset.Zero
		private set

	// Where the last warp landed (gesture-local), or null when no warp is pending confirmation.
	private var pendingWarpLanding: Offset? = null

	// What the pending warp added to the wrap offset, so a landing that never holds can be taken back out.
	private var pendingWarpJump: Offset = Offset.Zero

	/** Whether a warp has landed and no fresh event has confirmed it yet. */
	val warpPending: Boolean
		get() = pendingWarpLanding != null

	/**
	 * The wrap-continuous ("virtual") pointer for [rawPosition], which travels past the edge freely.
	 *
	 * @param Offset rawPosition The physical pointer position in gesture-local pixels.
	 * @return Offset The virtual pointer position.
	 */
	fun virtualPointer(rawPosition: Offset): Offset = rawPosition + wrapOffset

	/**
	 * Filters an arriving position against a pending warp; positions farther than [reach] from the landing are
	 * treated as stale pre-warp events.
	 *
	 * @param Offset position The arriving pointer position in gesture-local pixels.
	 * @param Float  reach    Maximum distance from the landing for a fresh event, in pixels.
	 * @return Offset? The landing to clamp to when stale, or null when the event is fresh.
	 */
	fun resolveArrival(position: Offset, reach: Float): Offset? {
		val expectedLanding = pendingWarpLanding

		if (expectedLanding != null && (position - expectedLanding).getDistance() > reach) {
			return expectedLanding
		}

		pendingWarpLanding = null
		pendingWarpJump = Offset.Zero

		return null
	}

	/**
	 * Teleports the cursor to [target], folding the jump into [wrapOffset] so the virtual pointer stays continuous.
	 *
	 * @param Offset  position The current pointer position in gesture-local pixels.
	 * @param Offset  target   Where the cursor should land, in the same pixels.
	 * @param Offset? origin   The gesture surface's top-left in absolute screen pixels, or null before first layout (no
	 *                         warp can happen without it).
	 * @return Offset? The landed gesture-local position (the caller's new pointer), or null when no warp happened.
	 */
	fun warpTo(position: Offset, target: Offset, origin: Offset?): Offset? {
		val screenOrigin = origin ?: return null
		val landedScreen = warp(screenOrigin.x + target.x, screenOrigin.y + target.y) ?: return null
		val landed = Offset(landedScreen.x - screenOrigin.x, landedScreen.y - screenOrigin.y)
		// Fold the OS-reported landing rather than the requested target so rounding/clamping does not drift.
		val jump = position - landed
		wrapOffset += jump
		pendingWarpLanding = landed
		pendingWarpJump = jump

		return landed
	}

	/**
	 * Reverts the pending warp from [wrapOffset] when the landing did not hold.
	 */
	fun abandonPendingWarp() {
		if (pendingWarpLanding == null) {
			return
		}

		wrapOffset -= pendingWarpJump
		pendingWarpLanding = null
		pendingWarpJump = Offset.Zero
	}

	/** Resets the gesture bookkeeping; called when a gesture starts and when it tears down. */
	fun reset() {
		wrapOffset = Offset.Zero
		pendingWarpLanding = null
		pendingWarpJump = Offset.Zero
	}
}