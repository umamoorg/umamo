package org.umamo.edit

/**
 * Returns whether a gesture owns this area's pointer, suppressing surface navigation and floating chrome
 * hit-testing so the gesture can finish anywhere in the area.
 *
 * @param String  areaId                The area asking.
 * @param String? operatorAreaId        The area of the running modal operator, or null.
 * @param String? selectToolAreaId      The area of the armed select tool, or null.
 * @param Boolean viewportGestureActive Whether an un-armed box drag is in flight (captured without an area id).
 * @param String? zoomRegionArmedAreaId The area Zoom Region is armed in, or null.
 * @return Boolean True when a gesture owns this area's pointer.
 */
fun gestureOwnsAreaPointer(
	areaId: String,
	operatorAreaId: String?,
	selectToolAreaId: String?,
	viewportGestureActive: Boolean,
	zoomRegionArmedAreaId: String?,
): Boolean =
	operatorAreaId == areaId ||
		selectToolAreaId == areaId ||
		viewportGestureActive ||
		zoomRegionArmedAreaId == areaId

/**
 * Returns whether a gesture currently owns [areaId]'s pointer, reading from the session's latches.
 *
 * @param String areaId The area asking.
 * @return Boolean True when a gesture owns this area's pointer.
 */
fun SessionToolLatches.gestureOwnsAreaPointer(areaId: String): Boolean =
	gestureOwnsAreaPointer(
		areaId = areaId,
		operatorAreaId = activeOperator?.areaId,
		selectToolAreaId = activeSelectTool.value?.areaId,
		viewportGestureActive = viewportGestureActive.value,
		zoomRegionArmedAreaId = zoomRegionArmedArea.value,
	)