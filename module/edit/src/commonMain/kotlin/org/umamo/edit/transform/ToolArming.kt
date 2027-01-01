package org.umamo.edit.transform

import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.AreaPointerUse
import org.umamo.edit.ArmedBrush
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.NoticePlacement
import org.umamo.edit.TopologyEdit
import org.umamo.edit.areaPointerUse
import org.umamo.edit.atlas.placementDragTileIds
import org.umamo.edit.atlas.placementSelectedTileIds
import org.umamo.edit.editsElements
import org.umamo.edit.eligibleTransformTargets
import org.umamo.edit.posedBoneTargets
import org.umamo.edit.selectsObjects
import org.umamo.edit.shownPending
import org.umamo.edit.takesBrush
import org.umamo.runtime.eval.poseValueLookup

/*
 * Guards between a command and a tool latch, providing entry points for modal mesh, object, and UV operators, the
 * Box / Circle select tools, and sculpting brushes.  Each checks mode, selection, and (for Object-mode transforms) pose
 * state before latching, emitting a near-cursor notice on user-facing refusals.
 */

/**
 * Latches a modal mesh operator so the initiating viewport's overlay begins the gesture.  No-ops unless an
 * element-editing mode ([editsElements]) is active with a valid selection for [kind], and while a brush is armed in
 * that viewport.
 *
 * @param MeshOperatorKind kind                 The operator to begin.
 * @param String           areaId               The initiating viewport's area id (only its overlay drives the gesture).
 * @param Boolean          suppressProportional True to ignore proportional editing for this gesture (used by the
 *                                              rip auto-grab; treated like Vertex Slide at every proportional gate).
 * @param Boolean          placesNewVertices    True when the selected vertices were just made and this gesture puts them
 *                                              in place (the duplicate auto-grab): their default form goes with them, and proportional editing is ignored.
 */
fun EditorSession.beginMeshOperator(kind: MeshOperatorKind, areaId: String, suppressProportional: Boolean = false, placesNewVertices: Boolean = false) {
	if (!mode.value.editsElements || brushArmedIn(areaId)) {
		return
	}

	val selection = meshSelection.value

	if (selection.owners.isEmpty() || selection.isEmpty) {
		return
	}

	if (kind == MeshOperatorKind.VertexSlide && !selection.allows(TopologyEdit.VertexSlide)) {
		return
	}

	if (kind.scalesEnvelope && !selection.allows(TopologyEdit.ScaleEnvelope)) {
		return
	}

	// A bone still waiting on the move that gives it a length is a single point: a turn or a scale about itself
	// would move nothing, and the gesture would end as a cancel.  Only a Grab carries that move on.
	if (latches.meshOperatorAwaitsMove && kind != MeshOperatorKind.Grab) {
		return
	}

	latches.latchMeshOperator(
		kind,
		areaId,
		suppressProportional || selection.editsBones,
		rotatesInDepth = mode.value == EditorMode.Pose,
		placesNewVertices = placesNewVertices,
	)
}

/**
 * Begins a modal transform (Grab / Scale / Rotate) of whole objects in Object mode, or poses selected bones
 * in Pose mode.  Refuses with a near-cursor notice if nothing is eligible or the selection sits under a
 * deformed or unkeyed pose.
 *
 * @param MeshOperatorKind kind   The operator to begin (Grab / Scale / Rotate).
 * @param String           areaId The initiating viewport's area id (only its overlay drives the gesture).
 */
fun EditorSession.beginObjectOperator(kind: MeshOperatorKind, areaId: String) {
	if (mode.value == EditorMode.Pose && selectsObjects) {
		val puppet = model.value

		if (posedBoneTargets(selection.value, puppet, puppet.poseValueLookup(shownPose), kind, pivotMode.value).isEmpty()) {
			// No selected bone is drawn by this pose (nothing selected, only other kinds, or bones keyed off).
			emitNotice("notice.pose.noBone", NoticePlacement.NearCursor)

			return
		}

		latches.latchObjectOperator(kind, areaId)

		return
	}

	if (mode.value != EditorMode.Object) {
		return
	}

	val targets = eligibleTransformTargets(selection.value, model.value, kind, pivotMode.value)

	if (targets == null) {
		// Nothing transformable at all (empty, or only parts, mesh-less drawables, and deformers the default pose
		// hides).
		emitNotice("notice.transform.onlyDrawables", NoticePlacement.NearCursor)

		return
	}

	if (!isPoseNeutral(model.value, pose.value)) {
		// Transforming rest geometry while the displayed pose is deformed would write garbage through
		// the deformer inverse, so refuse and tell the user to reset the parameters first.
		emitNotice("notice.transform.deformed", NoticePlacement.NearCursor)

		return
	}

	if (targets.sitUnderHeldPose(model.value, mode.value.shownPending(pendingDeformerForms.value))) {
		// An unkeyed pose above an item deforms it as a parameter would, and the write back through the inverse is as wrong.
		emitNotice("notice.transform.underUnkeyedPose", NoticePlacement.NearCursor)

		return
	}

	latches.latchObjectOperator(kind, areaId)
}

/**
 * Latches a modal UV operator for the initiating UV editor's overlay.  Edit mode transforms selected texture
 * coordinates and Object mode transforms selected drawables' atlas placements; invalid requests refuse with a
 * near-cursor notice.  The overlay drops the latch if its active surface cannot serve the gesture.  No-ops while a brush
 * is armed in that UV editor.
 *
 * @param MeshOperatorKind kind   The operator to begin (Grab / Scale / Rotate).
 * @param String           areaId The initiating UV editor's area id (only its overlay drives the gesture).
 */
fun EditorSession.beginUvOperator(kind: MeshOperatorKind, areaId: String) {
	// Vertex Slide is rest-geometry math, with no meaning over texture coordinates, and an envelope has none there either.
	if (kind == MeshOperatorKind.VertexSlide || kind.scalesEnvelope || brushArmedIn(areaId)) {
		return
	}

	val model = model.value

	when (mode.value) {
		EditorMode.Object -> {
			if (!model.atlas.storedUvsAddressPages) {
				emitNotice("notice.uv.placement.layerAddressed", NoticePlacement.NearCursor)

				return
			}

			if (model.placementDragTileIds(selection.value).isEmpty()) {
				// Placed art under the selection that still cannot move is pinned art.
				val messageKey =
					if (model.placementSelectedTileIds(selection.value).isEmpty()) {
						"notice.uv.placement.noPlacedArt"
					} else {
						"notice.uv.placement.pinned"
					}
				emitNotice(messageKey, NoticePlacement.NearCursor)

				return
			}
		}

		EditorMode.Edit -> {
			val selection = meshSelection.value

			if (selection.owners.isEmpty() || selection.isEmpty) {
				return
			}

			if (editableUvCoverage(selection, model, shownDrawableIds = null).isEmpty()) {
				emitNotice("notice.uv.noUvs", NoticePlacement.NearCursor)

				return
			}
		}

		// The UV editor is view-only in Pose mode because posing does not change the texture.
		EditorMode.Pose -> {
			return
		}
	}

	latches.latchUvOperator(kind, areaId)
}

/**
 * Arms the Box-select tool for the next drag in [areaId], covering elements or objects depending on the mode.
 * No-ops in Edit mode when the session has no owner.
 *
 * @param String areaId The arming viewport's area id (only its overlay drives the drag).
 */
fun EditorSession.beginBoxSelect(areaId: String) {
	if (!selectsObjects && meshSelection.value.owners.isEmpty()) {
		return
	}

	latches.armBoxSelect(areaId)
}

/**
 * Arms the Circle-select tool in [areaId].  No-ops in Edit mode when the session
 * has no owner.
 *
 * @param String areaId The arming viewport's area id (only its overlay drives the brush).
 */
fun EditorSession.beginCircleSelect(areaId: String) {
	if (!selectsObjects && meshSelection.value.owners.isEmpty()) {
		return
	}

	latches.armCircleSelect(areaId)
}

/**
 * Arms Box select in [areaId], or disarms it if already armed there.
 *
 * @param String areaId The viewport or UV editor area the pointer is over.
 */
fun EditorSession.toggleBoxSelect(areaId: String) {
	if (activeSelectTool.value == ActiveSelectTool.BoxArmed(areaId)) {
		putDownSelectTool()
	} else {
		beginBoxSelect(areaId)
	}
}

/**
 * Arms Circle select in [areaId], or disarms it if already armed there.
 *
 * @param String areaId The viewport or UV editor area the pointer is over.
 */
fun EditorSession.toggleCircleSelect(areaId: String) {
	val tool = activeSelectTool.value

	if (tool is ActiveSelectTool.Circle && tool.areaId == areaId) {
		putDownSelectTool()
	} else {
		beginCircleSelect(areaId)
	}
}

/**
 * Disarms the Box or Circle select tool, cancelling any active drag first so pointer release cannot commit it.
 */
fun EditorSession.putDownSelectTool() {
	requestMeshGestureCancel()
	clearSelectTool()
}

/**
 * Arms [brush] in [areaId], replacing any previously armed brush.  No-ops when the current selection does not support
 * brushes there ([takesBrush]).
 *
 * @param BrushKind brush    The brush to arm.
 * @param String    areaId   The arming area's id (only its overlay paints).
 * @param Boolean   editsUvs Whether the area is a UV editor.
 */
fun EditorSession.beginBrush(brush: BrushKind, areaId: String, editsUvs: Boolean = false) {
	if (!mode.value.takesBrush(meshSelection.value, editsUvs)) {
		return
	}

	latches.armBrush(ArmedBrush(brush, areaId, editsUvs))
}

/**
 * Arms [brush] in [areaId], or disarms it if it is the tool in use there.
 *
 * @param BrushKind brush    The brush.
 * @param String    areaId   The viewport or UV editor area the pointer is over.
 * @param Boolean   editsUvs Whether the area is a UV editor.
 */
fun EditorSession.toggleBrush(brush: BrushKind, areaId: String, editsUvs: Boolean = false) {
	if (armedBrush.value == ArmedBrush(brush, areaId, editsUvs) && areaPointerUse(areaId) == AreaPointerUse.BrushArmed) {
		clearBrush()
	} else {
		beginBrush(brush, areaId, editsUvs)
	}
}

/**
 * Whether a brush is armed in [areaId], suppressing transform operators and edits that start one in that area.
 *
 * @param String areaId The viewport or UV editor area.
 * @return Boolean True when a brush is armed there.
 */
fun EditorSession.brushArmedIn(areaId: String): Boolean = armedBrush.value?.areaId == areaId