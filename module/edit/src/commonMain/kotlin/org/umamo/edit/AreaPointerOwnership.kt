package org.umamo.edit

/**
 * What the pointer still does for the view and the chrome of one viewport or UV editor, given the gesture that runs or
 * the tool that is armed there.
 *
 * @property Boolean middleDragPans     Whether a middle drag pans the view.
 * @property Boolean wheelZooms         Whether the wheel alone zooms the view.
 * @property Boolean shiftWheelZooms    Whether the wheel with Shift held zooms the view by its coarse step.
 * @property Boolean chromeTakesPointer Whether the toolbar, the sidebar, and the operation strip take the pointer over
 *                                      them.  Otherwise it goes through to the gesture beneath.
 */
enum class AreaPointerUse(
	val middleDragPans: Boolean,
	val wheelZooms: Boolean,
	val shiftWheelZooms: Boolean,
	val chromeTakesPointer: Boolean,
) {
	/** Nothing runs or is armed in the area. */
	Free(middleDragPans = true, wheelZooms = true, shiftWheelZooms = true, chromeTakesPointer = true),

	/** A brush is armed, which takes the wheel for its size. */
	BrushArmed(middleDragPans = true, wheelZooms = false, shiftWheelZooms = true, chromeTakesPointer = true),

	/** Box or Circle select is armed with no drag held. */
	SelectToolArmed(middleDragPans = false, wheelZooms = false, shiftWheelZooms = true, chromeTakesPointer = true),

	/** A gesture runs, and can go on and finish anywhere in the area. */
	GestureRunning(middleDragPans = false, wheelZooms = false, shiftWheelZooms = false, chromeTakesPointer = false),
}

/**
 * Decides what the pointer still does for the view and the chrome of [areaId].
 *
 * @param String  areaId                The area asking.
 * @param String? operatorAreaId        The area of the running modal operator, or null.
 * @param String? selectToolAreaId      The area of the armed select tool, or null.
 * @param Boolean viewportGestureActive Whether a drag is held, which names no area and so counts in all of them.
 * @param String? zoomRegionArmedAreaId The area Zoom Region is armed in, or null.
 * @param String? brushAreaId           The area of the armed brush, or null.
 * @return AreaPointerUse What the pointer still does there.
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

		// A brush cannot paint while an operator or a select tool is up in another area, so its wheel zooms again.
		brushAreaId == areaId && operatorAreaId == null && selectToolAreaId == null -> AreaPointerUse.BrushArmed

		else -> AreaPointerUse.Free
	}

/**
 * Reads what the pointer still does for the view and the chrome of [areaId] from the session's latches.
 *
 * @param String areaId The area asking.
 * @return AreaPointerUse What the pointer still does there.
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