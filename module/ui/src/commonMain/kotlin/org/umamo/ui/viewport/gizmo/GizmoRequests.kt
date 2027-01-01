package org.umamo.ui.viewport.gizmo

import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.transform.brushArmedIn

/**
 * Returns [geometries], or emits [messageKey] and returns null when empty.
 *
 * @param EditorSession   session    The session to emit the notice on.
 * @param List<TGeometry> geometries The geometry the asking area can edit.
 * @param String          messageKey The notice to emit when there is none.
 * @return List<TGeometry>? The geometry, or null when it is empty.
 */
internal fun <TGeometry> editableGeometryOrNotice(session: EditorSession, geometries: List<TGeometry>, messageKey: String): List<TGeometry>? {
	if (geometries.isEmpty()) {
		session.emitNotice(messageKey, NoticePlacement.NearCursor)

		return null
	}

	return geometries
}

/**
 * Clears any transform, select tool, or brush latched in [areaId] and emits [messageKey]; no-op if none is active.
 * Used when an overlay has no editable geometry, because the handlers that normally resolve these latches are not
 * mounted and leaving them active would block pan and zoom until Escape.
 *
 * @param String        areaId     The overlay's area id.
 * @param EditorSession session    The session owning the latches.
 * @param String        messageKey Notice key to emit when a latch is cleared.
 */
internal fun dropLatchesWithNothingToEdit(areaId: String, session: EditorSession, messageKey: String) {
	val operatorHere = session.activeOperator?.areaId == areaId
	val toolHere = session.activeSelectTool.value?.areaId == areaId
	val brushHere = session.brushArmedIn(areaId)

	if (!operatorHere && !toolHere && !brushHere) {
		return
	}

	if (operatorHere) {
		session.clearActiveOperator()
	}

	if (toolHere) {
		session.clearSelectTool()
	}

	if (brushHere) {
		session.clearBrush()
	}

	session.emitNotice(messageKey, NoticePlacement.NearCursor)
}