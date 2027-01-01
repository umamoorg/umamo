package org.umamo.edit

/**
 * How pointer events route to view navigation and floating chrome for a viewport or UV editor, given the active gesture
 * or armed tool.
 *
 * @property Boolean middleDragPans     Whether middle-drag pans the view.
 * @property Boolean wheelZooms         Whether the unmodified scroll wheel zooms the view.
 * @property Boolean shiftWheelZooms    Whether Shift+wheel zooms the view by its coarse step.
 * @property Boolean chromeTakesPointer Whether the toolbar, sidebar, and operation strip consume pointer events over
 *                                      them.  Otherwise events pass through to the active gesture.
 */
enum class AreaPointerUse(
	val middleDragPans: Boolean,
	val wheelZooms: Boolean,
	val shiftWheelZooms: Boolean,
	val chromeTakesPointer: Boolean,
) {
	/** No gesture is running and no tool is armed in this area. */
	Free(middleDragPans = true, wheelZooms = true, shiftWheelZooms = true, chromeTakesPointer = true),

	/** A brush is armed and consumes the scroll wheel to adjust its radius. */
	BrushArmed(middleDragPans = true, wheelZooms = false, shiftWheelZooms = true, chromeTakesPointer = true),

	/** Box or Circle select is armed with no active drag. */
	SelectToolArmed(middleDragPans = false, wheelZooms = false, shiftWheelZooms = true, chromeTakesPointer = true),

	/** A gesture is active and owns pointer events anywhere in the area until completion. */
	GestureRunning(middleDragPans = false, wheelZooms = false, shiftWheelZooms = false, chromeTakesPointer = false),
}

/**
 * Determines how pointer events route for [areaId].
 *
 * @param String  areaId                The target area id.
 * @param String? operatorAreaId        The area of the active modal operator, or null.
 * @param String? selectToolAreaId      The area of the armed select tool, or null.
 * @param Boolean viewportGestureActive Whether a drag gesture is active (unscoped to an area id, so it applies to all areas).
 * @param String? zoomRegionArmedAreaId The area where Zoom Region is armed, or null.
 * @param String? brushAreaId           The area where a brush is armed, or null.
 * @return AreaPointerUse The pointer routing policy for [areaId].
 */
fun areaPointerUse(
	areaId: String,
	operatorAreaId: String?,
	selectToolAreaId: String?,
	viewportGestureActive: Boolean,
	zoomRegionArmedAreaId: String?,
	brushAreaId: String?,
): AreaPointerUse =
	when {
		viewportGestureActive || operatorAreaId == areaId || zoomRegionArmedAreaId == areaId -> AreaPointerUse.GestureRunning

		selectToolAreaId == areaId -> AreaPointerUse.SelectToolArmed

		// A brush cannot paint while an operator or select tool is active in another area, so the wheel reverts to zoom.
		brushAreaId == areaId && operatorAreaId == null && selectToolAreaId == null -> AreaPointerUse.BrushArmed

		else -> AreaPointerUse.Free
	}

/**
 * Determines how pointer events route for [areaId] from the session's tool latches.
 *
 * @param String areaId The target area id.
 * @return AreaPointerUse The pointer routing policy for [areaId].
 */
fun SessionToolLatches.areaPointerUse(areaId: String): AreaPointerUse =
	areaPointerUse(
		areaId = areaId,
		operatorAreaId = activeOperator?.areaId,
		selectToolAreaId = activeSelectTool.value?.areaId,
		viewportGestureActive = viewportGestureActive.value,
		zoomRegionArmedAreaId = zoomRegionArmedArea.value,
		brushAreaId = armedBrush.value?.areaId,
	)