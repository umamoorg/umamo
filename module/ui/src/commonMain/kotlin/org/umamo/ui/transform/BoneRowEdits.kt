package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.property.setBoneEnvelopes
import org.umamo.edit.property.setBoneLength
import org.umamo.edit.property.setDeformerBaseAngle
import org.umamo.edit.property.withBoneLength
import org.umamo.edit.property.withDeformerBaseAngle
import org.umamo.edit.property.withLength
import org.umamo.edit.transform.IndividualOriginScope
import org.umamo.edit.transform.ModalTransformCapture
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.buildModalTransformCapture
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.DeformerPlacement
import org.umamo.render.eval.bonePoseAt
import org.umamo.render.eval.deformerPlacement
import org.umamo.runtime.eval.defaultValueLookup
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel

/*
 * Planning and committing bone Transform and Envelope property row edits across Pose, Edit, and Object modes.
 * Shares landing paths with viewport gestures and lives in :ui because parent mapping needs :render's evaluator.
 */

/** One number of a bone's Transform rows. */
internal enum class BoneRowField {
	/** The head, where the bone's pivot is shown. */
	Head,

	/** The tail, where the bone's other end is shown. */
	Tail,

	/** The bone's length, in its own space. */
	Length,

	/** The bone's own angle, combining its base angle with what its keys and blend shapes add. */
	Angle,

	/** The bone's own scale. */
	Scale,

	/** The bone's base angle. */
	BaseAngle,

	/** The sizes of the bone's envelope, in its own space. */
	Envelope,
}

/** One value typed or scrubbed into a bone's Transform or Envelope rows. */
internal sealed interface BoneRowValue {
	/** The number the value is for. */
	val field: BoneRowField

	/**
	 * The head at a world position.
	 *
	 * @property Float worldX The head's world x.
	 * @property Float worldZ The head's world z (up).
	 */
	class Head(val worldX: Float, val worldZ: Float) : BoneRowValue {
		override val field: BoneRowField = BoneRowField.Head
	}

	/**
	 * The tail at a world position.
	 *
	 * @property Float worldX The tail's world x.
	 * @property Float worldZ The tail's world z (up).
	 */
	class Tail(val worldX: Float, val worldZ: Float) : BoneRowValue {
		override val field: BoneRowField = BoneRowField.Tail
	}

	/**
	 * The bone's length.
	 *
	 * @property Float length The length, in the bone's own space.
	 */
	class Length(val length: Float) : BoneRowValue {
		override val field: BoneRowField = BoneRowField.Length
	}

	/**
	 * The bone's own angle.
	 *
	 * @property Float degrees The angle the row should read, in degrees.
	 */
	class Angle(val degrees: Float) : BoneRowValue {
		override val field: BoneRowField = BoneRowField.Angle
	}

	/**
	 * The bone's own scale.
	 *
	 * @property Float scale The scale the row should read.
	 */
	class Scale(val scale: Float) : BoneRowValue {
		override val field: BoneRowField = BoneRowField.Scale
	}

	/**
	 * The bone's base angle.
	 *
	 * @property Float degrees The base angle, in degrees.
	 */
	class BaseAngle(val degrees: Float) : BoneRowValue {
		override val field: BoneRowField = BoneRowField.BaseAngle
	}

	/**
	 * The bone's envelope, with the one size a row changes changed.
	 *
	 * @property BoneEnvelope sizes The sizes, in the bone's own space.
	 */
	class Envelope(val sizes: BoneEnvelope) : BoneRowValue {
		override val field: BoneRowField = BoneRowField.Envelope
	}
}

/**
 * Whether a bone's Transform rows write [field] in [mode], with the rig shown at [shown]: the one table of which
 * numbers each mode's gesture owns.
 *
 * @param PuppetModel       model         The document model.
 * @param ShownPlacement    shown         Where the rig is shown.
 * @param EditorMode        mode          The editor mode.
 * @param Deformer.Rotation bone          The bone.
 * @param BoneRowField      field         The number.
 * @param Boolean           inEditSession Whether the element session holds the bone, its head and tail the session's points.
 * @return Boolean True when a value typed into the field is written.
 */
internal fun boneRowWrites(
	model: PuppetModel,
	shown: ShownPlacement,
	mode: EditorMode,
	bone: Deformer.Rotation,
	field: BoneRowField,
	inEditSession: Boolean,
): Boolean =
	when (mode) {
		// The pivot a key stores.
		EditorMode.Pose -> {
			field == BoneRowField.Head || field == BoneRowField.Angle || field == BoneRowField.Scale
		}

		// The rest, of a bone the session edits: those are the bones Edit mode's gestures move and its cage draws, each
		// one drawn at the default pose.  Any other bone has no rest on screen for a write to show on.
		EditorMode.Edit -> {
			inEditSession && field != BoneRowField.Angle && field != BoneRowField.Scale
		}

		EditorMode.Object -> {
			when (field) {
				// Numbers the bone stores, set as they are at any pose.
				BoneRowField.Length, BoneRowField.BaseAngle, BoneRowField.Envelope -> true

				// Every key moves through the bone's parent at rest, so these write where a whole-object transform does.
				BoneRowField.Head, BoneRowField.Scale -> writesWholeObjects(model, shown, mode, bone.parent)

				BoneRowField.Tail, BoneRowField.Angle -> false
			}
		}
	}

/** One planned write of a bone's Transform rows: what a scrub previews and what its release commits. */
internal sealed interface BoneRowPlan {
	/**
	 * Pose mode: the bone's pivot at the pose, to hold unkeyed.
	 *
	 * @property DeformerFormOverrides   forms  The pivot, for the bone alone.
	 * @property DeformerChange.PoseBone change The history descriptor.
	 */
	class Pose(val forms: DeformerFormOverrides, val change: DeformerChange.PoseBone) : BoneRowPlan

	/**
	 * Edit mode: the bone's rest, with what is under it kept in place.
	 *
	 * @property BoneRestEdit                edit The edited model.
	 * @property ElementEditKind             kind What the edit did to the bone's points, for the history label.
	 * @property Map<DeformerId, FloatArray> cage The bone's head, then tail, in world space as the edit rests it,
	 *                                            which is all a preview of it shows: the art does not move.
	 */
	class Rest(val edit: BoneRestEdit, val kind: ElementEditKind, val cage: Map<DeformerId, FloatArray>) : BoneRowPlan

	/**
	 * Object mode: whole bone move or scale across all keys.
	 *
	 * @property ModalTransformCapture      transform  The bone captured by its head.
	 * @property TransformGestureParameters parameters The gesture parameters.
	 * @property Map<DeformerId, BonePose>  poses      The bone at the default pose.
	 * @property Map<DeformerId, BoneMove>  moves      The planned bone move.
	 * @property DeformerFormOverrides      preview    Default-pose pivot and base angle shown during scrubs.
	 */
	class Object(
		val transform: ModalTransformCapture,
		val parameters: TransformGestureParameters,
		val poses: Map<DeformerId, BonePose>,
		val moves: Map<DeformerId, BoneMove>,
		val preview: DeformerFormOverrides,
	) : BoneRowPlan

	/**
	 * Object mode: a number the bone stores as it is, its length or its base angle.
	 *
	 * @property PuppetModel landed The model with the number set.
	 */
	class Stored(val landed: PuppetModel) : BoneRowPlan

	/**
	 * Object or Edit mode: the sizes of the bone's envelope, which move no art.
	 *
	 * @property DeformerId   boneId The bone.
	 * @property BoneEnvelope sizes  The sizes.
	 */
	class Envelope(val boneId: DeformerId, val sizes: BoneEnvelope) : BoneRowPlan
}

/**
 * Plans writing [value] into bone [boneId]'s Transform rows against the current [shownPlacement] without mutating
 * state.  Envelopes still plan when unchanged so the outline stays visible during scrubs.
 *
 * @param DeformerId   boneId The bone.
 * @param BoneRowValue value  The value.
 * @return BoneRowPlan? The plan, or null when disallowed ([boneRowWrites]), not drawn, or unchanged.
 */
internal fun EditorSession.planBoneRow(boneId: DeformerId, value: BoneRowValue): BoneRowPlan? {
	val currentModel = model.value
	val shown = shownPlacement()
	val editorMode = mode.value
	val bone = currentModel.deformerById[boneId] as? Deformer.Rotation ?: return null

	if (!boneRowWrites(currentModel, shown, editorMode, bone, value.field, boneId in meshSelection.value.boneIds)) {
		return null
	}

	return when (editorMode) {
		EditorMode.Pose -> posedRow(currentModel, shown, bone, value)
		EditorMode.Edit -> restRow(currentModel, bone, value)
		EditorMode.Object -> objectRow(currentModel, bone, value)
	}
}

/**
 * Writes [value] into bone [boneId]'s Transform rows as one undo step ([planBoneRow]).  An Object-mode move or scale
 * registers the operation strip in [areaId], as the viewport's G and S do.
 *
 * @param DeformerId   boneId The bone.
 * @param BoneRowValue value  The value.
 * @param String?      areaId The area the strip should show in, or null for nowhere.
 * @return Boolean True when a step was recorded.
 */
internal fun EditorSession.commitBoneRow(boneId: DeformerId, value: BoneRowValue, areaId: String?): Boolean {
	val plan = planBoneRow(boneId, value) ?: return false
	val modelBefore = model.value
	val pendingBefore = pendingDeformerForms.value

	when (plan) {
		is BoneRowPlan.Pose -> {
			commitPendingDeformerForms(plan.change, plan.forms)
		}

		is BoneRowPlan.Rest -> {
			commitBoneRestEdit(plan.edit, plan.kind)
		}

		is BoneRowPlan.Object -> {
			commitObjectMove(emptyList(), emptyMap(), emptyMap(), plan.moves, plan.transform.operatorKind)

			if (model.value !== modelBefore) {
				registerObjectTransformAdjustment(this, areaId, plan.transform, emptyMap(), plan.parameters, plan.poses)
			}
		}

		is BoneRowPlan.Stored -> {
			when (value) {
				is BoneRowValue.Length -> {
					setBoneLength(boneId, value.length)
				}

				is BoneRowValue.BaseAngle -> {
					setDeformerBaseAngle(boneId, value.degrees)
				}

				is BoneRowValue.Head, is BoneRowValue.Tail, is BoneRowValue.Angle, is BoneRowValue.Scale, is BoneRowValue.Envelope -> {}
			}
		}

		is BoneRowPlan.Envelope -> {
			setBoneEnvelopes(mapOf(boneId to plan.sizes))
		}
	}

	return model.value !== modelBefore || pendingDeformerForms.value != pendingBefore
}

/**
 * Plans a Pose-mode write setting the pivot that draws [bone] with [value], through the landing a Pose-mode G, R, or S uses
 * ([BonePose.posedAt]).  The Angle and the Scale are the bone's own, which its base angle and its blend shapes add
 * to, so each is landed as the turn or the factor that takes the shown number to the typed one.
 *
 * @param PuppetModel       model The document model.
 * @param ShownPlacement    shown Where the session shows the rig.
 * @param Deformer.Rotation bone  The bone.
 * @param BoneRowValue      value The value.
 * @return BoneRowPlan.Pose? The plan, or null when the pose does not draw the bone or nothing changes.
 */
private fun posedRow(model: PuppetModel, shown: ShownPlacement, bone: Deformer.Rotation, value: BoneRowValue): BoneRowPlan.Pose? {
	val pose = bonePoseAt(model, shown.pose, bone.id, shown.heldForms) ?: return null
	val placement = deformerPlacement(model, shown.pose, bone.id, shown.heldForms) as? DeformerPlacement.Rotation ?: return null
	val headX = pose.headWorldX
	val headZ = pose.headWorldZ
	val kind: MeshOperatorKind
	val pivot =
		when (value) {
			is BoneRowValue.Head -> {
				kind = MeshOperatorKind.Grab
				pose.posedAt(value.worldX, value.worldZ, 0f, 1f)
			}

			is BoneRowValue.Angle -> {
				kind = MeshOperatorKind.Rotate
				// A turn counter-clockwise on screen takes that much off the stored angle.
				pose.posedAt(headX, headZ, placement.angleDegrees - value.degrees, 1f)
			}

			is BoneRowValue.Scale -> {
				kind = MeshOperatorKind.Scale

				// A scale of none has no factor that reaches another: it is posed in the viewport, not typed.
				if (placement.scale == 0f) {
					return null
				}

				pose.posedAt(headX, headZ, 0f, value.scale / placement.scale)
			}

			is BoneRowValue.Tail, is BoneRowValue.Length, is BoneRowValue.BaseAngle, is BoneRowValue.Envelope -> {
				return null
			}
		}
			?: return null

	val held = pose.gridPivot

	// Compare field by field because PivotForm has no structural equality here.
	if (pivot.originX == held.originX && pivot.originY == held.originY && pivot.angle == held.angle && pivot.scale == held.scale) {
		return null
	}

	return BoneRowPlan.Pose(DeformerFormOverrides(pivots = mapOf(bone.id to pivot)), DeformerChange.PoseBone(listOf(bone.id), kind))
}

/**
 * An Edit-mode write: [bone]'s rest with [value], through the landing an Edit-mode drag of its points uses
 * ([boneRestOf]) for the head and the tail, and with the number exactly as typed for the length and the base angle
 * ([boneRestWith]).  What is under the bone rests where it rested either way.  An envelope is set as it is.
 *
 * @param PuppetModel       model The document model.
 * @param Deformer.Rotation bone  The bone.
 * @param BoneRowValue      value The value.
 * @return BoneRowPlan? The plan, or null when the default pose does not draw the bone or nothing changes.
 */
private fun restRow(model: PuppetModel, bone: Deformer.Rotation, value: BoneRowValue): BoneRowPlan? {
	val rest = bonePoseAt(model, emptyMap(), bone.id) ?: return null
	val kind: ElementEditKind
	val edit =
		when (value) {
			is BoneRowValue.Head -> {
				kind = ElementEditKind.Grab
				boneRestOf(model, mapOf(bone.id to floatArrayOf(value.worldX, value.worldZ, rest.tailWorldX, rest.tailWorldZ)))
			}

			is BoneRowValue.Tail -> {
				kind = ElementEditKind.Grab
				boneRestOf(model, mapOf(bone.id to floatArrayOf(rest.headWorldX, rest.headWorldZ, value.worldX, value.worldZ)))
			}

			is BoneRowValue.Length -> {
				kind = ElementEditKind.Scale
				boneRestWith(model, bone.id, movesSpace = false) { held -> held.withLength(value.length) }
			}

			is BoneRowValue.BaseAngle -> {
				kind = ElementEditKind.Rotate
				boneRestWith(model, bone.id, movesSpace = true) { held -> held.copy(baseAngle = value.degrees) }
			}

			is BoneRowValue.Envelope -> {
				return BoneRowPlan.Envelope(bone.id, value.sizes)
			}

			is BoneRowValue.Angle, is BoneRowValue.Scale -> {
				return null
			}
		}

	if (edit.model === model) {
		return null
	}

	val landed = captureBonePoses(edit.model, listOf(bone.id))[bone.id] ?: return null

	return BoneRowPlan.Rest(edit, kind, mapOf(bone.id to floatArrayOf(landed.headWorldX, landed.headWorldZ, landed.tailWorldX, landed.tailWorldZ)))
}

/**
 * An Object-mode write.  The Head and the Scale move the whole [bone] as the viewport's G and S do: the bone captured
 * by its head at the default pose, the gesture's numbers, and the drive's own move ([boneMovesOf], [landedBone]).
 * The Length, the Base Angle, and the envelope are numbers the bone stores, set as they are.
 *
 * @param PuppetModel       model The document model.
 * @param Deformer.Rotation bone  The bone.
 * @param BoneRowValue      value The value.
 * @return BoneRowPlan? The plan, or null when the default pose does not draw the bone or nothing changes.
 */
private fun objectRow(model: PuppetModel, bone: Deformer.Rotation, value: BoneRowValue): BoneRowPlan? {
	val kind: MeshOperatorKind
	val parametersOf: (BonePose) -> TransformGestureParameters?

	when (value) {
		is BoneRowValue.Length -> {
			return model.withBoneLength(bone.id, value.length).takeIf { landed -> landed !== model }?.let { landed -> BoneRowPlan.Stored(landed) }
		}

		is BoneRowValue.BaseAngle -> {
			return model.withDeformerBaseAngle(bone.id, value.degrees).takeIf { landed -> landed !== model }?.let { landed -> BoneRowPlan.Stored(landed) }
		}

		is BoneRowValue.Head -> {
			kind = MeshOperatorKind.Grab
			parametersOf = { rest -> TransformGestureParameters(value.worldX - rest.headWorldX, value.worldZ - rest.headWorldZ, 1f, 1f, 0f) }
		}

		is BoneRowValue.Scale -> {
			kind = MeshOperatorKind.Scale
			parametersOf = { _ ->
				val scale = (deformerPlacement(model, emptyMap(), bone.id) as? DeformerPlacement.Rotation)?.scale

				// A scale of none has no factor that reaches another.
				if (scale == null || scale == 0f) null else TransformGestureParameters(0f, 0f, value.scale / scale, value.scale / scale, 0f)
			}
		}

		is BoneRowValue.Envelope -> {
			return BoneRowPlan.Envelope(bone.id, value.sizes)
		}

		is BoneRowValue.Tail, is BoneRowValue.Angle -> {
			return null
		}
	}

	// Measure against keyed default pose (any unkeyed pose is dropped when an Object-mode move lands).
	val rest = bonePoseAt(model, emptyMap(), bone.id) ?: return null
	val parameters = parametersOf(rest) ?: return null
	val poses = mapOf(bone.id to rest)
	val transform =
		buildModalTransformCapture(
			sources = boneHeadSources(poses),
			pivotMode = TransformPivotMode.Cursor,
			individualOriginScope = IndividualOriginScope.WholeMesh,
			operatorKind = kind,
			activeAnchor = null,
			cursorAnchor = rest.headWorldX to rest.headWorldZ,
		) ?: return null
	val moves = boneMovesOf(transform, kind, parameters, poses)
	val landed = moves[bone.id]?.let { move -> landedBone(bone, move) }

	// A move that leaves the bone as it is hands the bone back.
	if (landed == null || landed === bone) {
		return null
	}

	val preview = bonePreviewOf(model.defaultValueLookup(), landed) ?: return null

	return BoneRowPlan.Object(transform, parameters, poses, moves, preview)
}