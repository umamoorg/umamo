package org.umamo.ui.properties

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.render.eval.DeformerPlacement
import org.umamo.render.eval.deformerPlacement
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.envelopeOrDefault
import org.umamo.ui.kit.StackPosition
import org.umamo.ui.kit.field.FieldStack
import org.umamo.ui.kit.field.KeyedFieldState
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.rememberShownPlacement
import org.umamo.ui.resources.*
import org.umamo.ui.transform.BoneRowField
import org.umamo.ui.transform.BoneRowPlan
import org.umamo.ui.transform.BoneRowValue
import org.umamo.ui.transform.boneRowWrites
import org.umamo.ui.transform.commitBoneRow
import org.umamo.ui.transform.moved
import org.umamo.ui.transform.planBoneRow
import org.umamo.ui.viewport.LocalLiveMeshPreview
import org.umamo.ui.workspace.operationstrip.LocalOperationStripArea

/*
 * The Transform rows of a bone: its Head and Tail where the viewport shows them, its Length, its own Angle and
 * Scale, and its Base Angle.  The rows follow the mode, each writing what its gesture writes there
 * (BoneRowEdits.kt): in Pose mode the Head, the Angle, and the Scale pose the bone unkeyed; in Edit mode the Head,
 * the Tail, the Length, and the Base Angle edit the rest of a bone the session edits, with the art held in place; in
 * Object mode the Head and the Scale move the whole bone and the Length and the Base Angle are set as they are.  A
 * row that does not write in the mode shows its number dimmed.
 *
 * The Head, the Angle, and the Scale are the pivot a key stores, so outside Edit mode those fields wear the pivot's
 * keyed tint and their rows carry the key menu and the hover a key command aims at.
 *
 * The Data tab's Envelope rows are here as well, since they write as the Length does.
 */

/** How small and how large a bone's Scale may be typed, as the operation strip's Scale rows take it. */
private val BONE_SCALE_RANGE = 0.01f..100f

/** How long a bone, or a size of its envelope, may be typed: any from none up. */
private val BONE_LENGTH_RANGE = 0f..Float.MAX_VALUE

/** Which of a bone's Transform rows a [BoneTransformRows] call draws. */
internal enum class BoneTransformRow {
	/** The Head pair: where the viewport shows the bone's pivot. */
	Head,

	/** The Tail pair: where the viewport shows the bone's other end. */
	Tail,

	/** The bone's stored length, which no pose changes. */
	Length,

	/** The bone's own Angle and Scale as the viewport shows it. */
	AngleAndScale,
}

/**
 * Whether [session]'s element session holds bone [boneId], collected so a switch of the session's owners recomposes
 * the caller, and only then: a change of the points selected on them does not.
 *
 * @param EditorSession? session The editing session, or null with none.
 * @param DeformerId     boneId  The bone.
 * @return Boolean True when the bone's head and tail are the session's points.
 */
@Composable
private fun rememberInEditSession(session: EditorSession?, boneId: DeformerId): Boolean {
	if (session == null) {
		return false
	}

	val held = remember(session, boneId) { session.meshSelection.map { selection -> boneId in selection.boneIds }.distinctUntilChanged() }

	return held.collectAsState(boneId in session.meshSelection.value.boneIds).value
}

/**
 * Previews [plan] as a scrub's current frame, through whichever of the renderer's seams shows it: the bone's pivot
 * in place of its keys for an Object-mode move and for a Pose-mode write, the changed model for a number the bone
 * stores, the Edit cage's points for a rest edit, which moves no art, and the outline alone for an envelope.  No
 * plan, a value the rows would not write, puts back what is committed.
 *
 * @param BoneRowPlan? plan The planned write, or null for none.
 */
private fun FieldScrubPreview.previewBoneRow(plan: BoneRowPlan?) {
	when (plan) {
		null -> end()
		is BoneRowPlan.Object -> previewPose(plan.preview)
		is BoneRowPlan.Stored -> preview(plan.landed)
		is BoneRowPlan.Pose -> previewPose(plan.forms)
		is BoneRowPlan.Rest -> previewBones(plan.cage)
		is BoneRowPlan.Envelope -> previewEnvelope(plan.boneId, plan.sizes)
	}
}

/**
 * One of a bone's Transform rows: its Head pair, its Tail pair, its Length, or its own Angle and Scale.  The Head
 * and Tail are where the viewport draws them, so a keyed scale moves the Tail while the Length, the model's own
 * number, stays.  When the pose does not draw the bone there is nothing to show: the Head row shows one note for the
 * run.
 *
 * @param PropertyContext  context    The row's context (its session supplies what is shown and the mode).
 * @param DeformerId       deformerId The shown bone.
 * @param BoneTransformRow row        Which row to draw.
 */
@Composable
internal fun BoneTransformRows(context: PropertyContext, deformerId: DeformerId, row: BoneTransformRow) {
	val shown = rememberShownPlacement(context.session, context.puppet)
	val mode = rememberRowMode(context)
	val puppet = context.puppet
	val bone = puppet.deformerById[deformerId] as? Deformer.Rotation ?: return
	val placement =
		remember(puppet, shown, deformerId) {
			deformerPlacement(puppet, shown.pose, deformerId, shown.forms) as? DeformerPlacement.Rotation
		}

	if (placement == null) {
		// One note for the whole run of rows, not one each.
		if (row == BoneTransformRow.Head) {
			MutedNote(Res.string.properties_transform_unavailable)
		}

		return
	}

	val session = context.session
	val inEditSession = rememberInEditSession(session, deformerId)
	val writes =
		remember(puppet, shown, mode, bone, session, inEditSession) {
			BoneRowField.entries.filter { field -> session != null && boneRowWrites(puppet, shown, mode, bone, field, inEditSession) }.toSet()
		}
	// Edit mode shows the rest, which no key holds.
	val keyState = if (mode == EditorMode.Edit) KeyedFieldState.None else keyedPivotStateOf(bone)
	val track = KeyformTrackRef.Geometry(KeyformOwner.Deformer(deformerId))
	// Read here, called in the commit: the answer is the pointer's state as the release lands.
	val stripArea = LocalOperationStripArea.current

	when (row) {
		BoneTransformRow.Head -> {
			val scrub = rememberFieldScrubPreview(BoneRowField.Head in writes)
			KeyablePropertyRow(track) {
				WorldPositionFields(
					puppet = puppet,
					worldX = placement.worldPivotX,
					worldZ = placement.worldPivotZ,
					xDescription = Res.string.properties_bone_head_x_description,
					zDescription = Res.string.properties_bone_head_z_description,
					enabled = BoneRowField.Head in writes,
					onCommit = { axis, worldValue ->
						val (headX, headZ) = axis.moved(worldValue, placement.worldPivotX, placement.worldPivotZ)
						scrub.commit { session?.commitBoneRow(deformerId, BoneRowValue.Head(headX, headZ), stripArea()) }
					},
					onPreview = { axis, worldValue ->
						val (headX, headZ) = axis.moved(worldValue, placement.worldPivotX, placement.worldPivotZ)
						scrub.previewBoneRow(session?.planBoneRow(deformerId, BoneRowValue.Head(headX, headZ)))
					},
					onScrubCancel = { scrub.end() },
					xLabel = Res.string.properties_field_head_x,
					zLabel = Res.string.properties_field_head_z,
					keyState = keyState,
				)
			}
		}

		BoneTransformRow.Tail -> {
			val scrub = rememberFieldScrubPreview(BoneRowField.Tail in writes)
			WorldPositionFields(
				puppet = puppet,
				worldX = placement.worldTailX,
				worldZ = placement.worldTailZ,
				xDescription = Res.string.properties_bone_tail_x_description,
				zDescription = Res.string.properties_bone_tail_z_description,
				enabled = BoneRowField.Tail in writes,
				onCommit = { axis, worldValue ->
					val (tailX, tailZ) = axis.moved(worldValue, placement.worldTailX, placement.worldTailZ)
					scrub.commit { session?.commitBoneRow(deformerId, BoneRowValue.Tail(tailX, tailZ), stripArea()) }
				},
				onPreview = { axis, worldValue ->
					val (tailX, tailZ) = axis.moved(worldValue, placement.worldTailX, placement.worldTailZ)
					scrub.previewBoneRow(session?.planBoneRow(deformerId, BoneRowValue.Tail(tailX, tailZ)))
				},
				onScrubCancel = { scrub.end() },
				xLabel = Res.string.properties_field_tail_x,
				zLabel = Res.string.properties_field_tail_z,
			)
		}

		BoneTransformRow.Length -> {
			BoneNumberRows(
				session,
				deformerId,
				BoneNumberRow(Res.string.properties_field_length, Res.string.properties_bone_length_description, bone.length, BONE_LENGTH_RANGE, BoneRowField.Length in writes) { length ->
					BoneRowValue.Length(length)
				},
			)
		}

		BoneTransformRow.AngleAndScale -> {
			KeyablePropertyRow(track) {
				BoneNumberRows(
					session,
					deformerId,
					BoneNumberRow(
						Res.string.properties_field_angle,
						Res.string.properties_field_angle_description,
						placement.angleDegrees,
						UNBOUNDED_RANGE,
						BoneRowField.Angle in writes,
						unitSuffix = Res.string.unit_degrees,
						keyState = keyState,
					) { degrees -> BoneRowValue.Angle(degrees) },
					BoneNumberRow(
						Res.string.properties_field_scale,
						Res.string.properties_field_scale_description,
						placement.scale,
						BONE_SCALE_RANGE,
						BoneRowField.Scale in writes,
						decimals = 2,
						keyState = keyState,
					) { scale -> BoneRowValue.Scale(scale) },
				)
			}
		}
	}
}

/**
 * A bone's Base Angle field, shared by Object > Transform and the Data tab's deformer section so the two cannot
 * drift apart.  In Object mode it sets the number, and the bone and its art turn with it; in Edit mode it turns the
 * rest of a bone the session edits and holds the art in place; in Pose mode it only shows.
 *
 * @param Deformer.Rotation deformer The deformer the field edits.
 * @param EditorSession?    session  The editing session, or null with none (the field then edits nothing).
 */
@Composable
internal fun DeformerBaseAngleField(deformer: Deformer.Rotation, session: EditorSession?) {
	val enabled = rememberBoneRowWrites(deformer, session, BoneRowField.BaseAngle)

	BoneNumberRows(
		session,
		deformer.id,
		BoneNumberRow(
			Res.string.properties_field_base_angle,
			Res.string.properties_field_base_angle_description,
			deformer.baseAngle,
			UNBOUNDED_RANGE,
			enabled,
			unitSuffix = Res.string.unit_degrees,
		) { degrees -> BoneRowValue.BaseAngle(degrees) },
	)
}

/**
 * A bone's Head Radius, Tail Radius, and Falloff fields.  In Object mode, and in Edit mode for a bone the session
 * edits, they set the sizes; elsewhere they only show them.  The viewport draws the envelope while one is scrubbed,
 * and the fields follow one that is dragged there.
 *
 * @param Deformer.Rotation bone    The bone the fields edit.
 * @param EditorSession?    session The editing session, or null with none (the fields then edit nothing).
 */
@Composable
internal fun BoneEnvelopeFields(bone: Deformer.Rotation, session: EditorSession?) {
	val enabled = rememberBoneRowWrites(bone, session, BoneRowField.Envelope)
	val sizes = rememberShownEnvelope(bone)

	BoneNumberRows(
		session,
		bone.id,
		BoneNumberRow(Res.string.properties_field_head_radius, Res.string.properties_bone_head_radius_description, sizes.headRadius, BONE_LENGTH_RANGE, enabled) { radius ->
			BoneRowValue.Envelope(sizes.copy(headRadius = radius))
		},
		BoneNumberRow(Res.string.properties_field_tail_radius, Res.string.properties_bone_tail_radius_description, sizes.tailRadius, BONE_LENGTH_RANGE, enabled) { radius ->
			BoneRowValue.Envelope(sizes.copy(tailRadius = radius))
		},
		BoneNumberRow(Res.string.properties_field_falloff, Res.string.properties_bone_falloff_description, sizes.falloff, BONE_LENGTH_RANGE, enabled) { falloff ->
			BoneRowValue.Envelope(sizes.copy(falloff = falloff))
		},
	)
}

/**
 * The sizes the viewport shows [bone]'s envelope at: the ones a drag or a scrub is previewing, else the bone's own.
 * A preview of another bone's does not recompose the caller.
 *
 * @param Deformer.Rotation bone The bone.
 * @return BoneEnvelope The sizes, in the bone's own space.
 */
@Composable
private fun rememberShownEnvelope(bone: Deformer.Rotation): BoneEnvelope {
	val livePreview = LocalLiveMeshPreview.current
	val previewed by remember(livePreview, bone.id) { derivedStateOf { livePreview?.envelopeByBone?.get(bone.id) } }

	return previewed ?: bone.envelopeOrDefault
}

/**
 * Whether a field outside the Transform section writes [field] of [bone] now, by the rule the Transform rows follow
 * ([boneRowWrites]).
 *
 * @param Deformer.Rotation bone    The bone.
 * @param EditorSession?    session The editing session, or null with none.
 * @param BoneRowField      field   The number.
 * @return Boolean True when a value typed into the field is written.
 */
@Composable
private fun rememberBoneRowWrites(bone: Deformer.Rotation, session: EditorSession?, field: BoneRowField): Boolean {
	val puppet = LocalPuppet.current
	val shown = puppet?.let { model -> rememberShownPlacement(session, model) }
	val mode = session?.mode?.collectAsState()?.value ?: EditorMode.Object
	val inEditSession = rememberInEditSession(session, bone.id)

	return remember(puppet, shown, mode, bone, session, inEditSession, field) {
		session != null && puppet != null && shown != null && boneRowWrites(puppet, shown, mode, bone, field, inEditSession)
	}
}

/**
 * One number a bone's rows show in a field of its own.
 *
 * @property StringResource                  label       The field's label.
 * @property StringResource                  description The field's description.
 * @property Float                           value       The value shown.
 * @property ClosedFloatingPointRange<Float> range       What the field accepts.
 * @property Boolean                         enabled     Whether the field writes in the mode; dimmed, it only shows the number.
 * @property Int                             decimals    The decimals shown.
 * @property StringResource?                 unitSuffix  The unit after the value, or null with none.
 * @property KeyedFieldState                 keyState    The keyed state the field wears.
 * @property Function                        valueOf     The row value for a typed number.
 */
private class BoneNumberRow(
	val label: StringResource,
	val description: StringResource,
	val value: Float,
	val range: ClosedFloatingPointRange<Float>,
	val enabled: Boolean,
	val decimals: Int = 1,
	val unitSuffix: StringResource? = null,
	val keyState: KeyedFieldState = KeyedFieldState.None,
	val valueOf: (Float) -> BoneRowValue,
)

/**
 * A joined stack of a bone's number fields, each writing through the bone's row writes: a scrub previews each frame
 * and the release commits once.
 *
 * @param EditorSession? session    The editing session, or null with none.
 * @param DeformerId     deformerId The bone.
 * @param BoneNumberRow  rows       The fields, top to bottom.
 */
@Composable
private fun BoneNumberRows(session: EditorSession?, deformerId: DeformerId, vararg rows: BoneNumberRow) {
	val scrub = rememberFieldScrubPreview(rows.any { row -> row.enabled })
	// Read here, called in the commit: the answer is the pointer's state as the release lands.
	val stripArea = LocalOperationStripArea.current

	FieldStack(
		rows.map<BoneNumberRow, @Composable (StackPosition) -> Unit> { row ->
			{ position ->
				PropertyFieldRow(stringResource(row.label), description = stringResource(row.description)) {
					NumberField(
						value = row.value,
						onValueChange = { typed -> scrub.commit { session?.commitBoneRow(deformerId, row.valueOf(typed), stripArea()) } },
						onPreview = { typed -> scrub.previewBoneRow(session?.planBoneRow(deformerId, row.valueOf(typed))) },
						onScrubCancel = { scrub.end() },
						modifier = Modifier.fillMaxWidth(),
						range = row.range,
						decimals = row.decimals,
						unitSuffix = row.unitSuffix?.let { suffix -> stringResource(suffix) },
						enabled = row.enabled,
						stackPosition = position,
						keyState = row.keyState,
					)
				}
			}
		},
	)
}