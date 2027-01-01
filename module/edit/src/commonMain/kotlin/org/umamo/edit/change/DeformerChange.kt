package org.umamo.edit.change

import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId

/** Changes to a deformer (warp or rotation). */
sealed interface DeformerChange : Change {
	/**
	 * Renames a deformer.
	 *
	 * @property DeformerId id The renamed deformer.
	 * @property String     to The new name.
	 */
	data class Rename(val id: DeformerId, val to: String) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.rename"
	}

	/**
	 * Toggles whether a deformer is viewport-selectable.
	 *
	 * @property DeformerId id         The deformer whose selectability changed.
	 * @property Boolean    selectable The new selectable state.
	 */
	data class SetSelectable(val id: DeformerId, val selectable: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.selectable"
	}

	/**
	 * Moves a deformer within the nesting hierarchy (reparent, which changes deformation, and / or reorder).
	 *
	 * @property DeformerId  id         The moved deformer.
	 * @property DeformerId? toParentId The destination parent deformer, or null for a root deformer.
	 * @property DeformerId? beforeId   The sibling it was inserted before, or null when appended.
	 */
	data class Move(val id: DeformerId, val toParentId: DeformerId?, val beforeId: DeformerId?) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.move"
	}

	/**
	 * Reshapes one or more warps' lattices at rest while re-expressing children to preserve rest positions.
	 *
	 * @property List<DeformerId> deformerIds The reshaped warps.
	 * @property ElementEditKind  kind        What reshaped them.
	 */
	data class ReshapeLattice(val deformerIds: List<DeformerId>, val kind: ElementEditKind) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// A lattice has no UVs, so a reset to them reads as a plain move if passed.
				ElementEditKind.Grab, ElementEditKind.ResetToUvShape -> "change.lattice.move"

				ElementEditKind.Scale -> "change.lattice.scale"

				ElementEditKind.Rotate -> "change.lattice.rotate"

				ElementEditKind.VertexSlide -> "change.lattice.slide"

				ElementEditKind.ToShape -> "change.lattice.toShape"

				ElementEditKind.ResetToDefault -> "change.lattice.resetToDefault"

				ElementEditKind.GrabBrush -> "change.lattice.grabBrush"

				ElementEditKind.PushBrush -> "change.lattice.pushBrush"

				ElementEditKind.SmoothBrush -> "change.lattice.smoothBrush"

				ElementEditKind.PinchBrush -> "change.lattice.pinchBrush"
			}
	}

	/**
	 * Edits one or more bones' rest geometry while re-expressing descendants to preserve rest positions.
	 *
	 * @property List<DeformerId> deformerIds The edited bones.
	 * @property ElementEditKind  kind        What moved their points.
	 */
	data class ReshapeBone(val deformerIds: List<DeformerId>, val kind: ElementEditKind) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// Bones lack Vertex Slide, To Shape, resets, and brushes; label them as a plain move if passed.
				ElementEditKind.Grab,
				ElementEditKind.VertexSlide,
				ElementEditKind.ToShape,
				ElementEditKind.ResetToDefault,
				ElementEditKind.ResetToUvShape,
				ElementEditKind.GrabBrush,
				ElementEditKind.PushBrush,
				ElementEditKind.SmoothBrush,
				ElementEditKind.PinchBrush,
				-> "change.bone.move"

				ElementEditKind.Scale -> "change.bone.scale"

				ElementEditKind.Rotate -> "change.bone.rotate"
			}
	}

	/**
	 * Creates a warp deformer around the wrapped items, keeping them where they rest.
	 *
	 * @property DeformerId       id               The new warp.
	 * @property List<DrawableId> wrappedDrawables The drawables re-parented under it.
	 * @property List<DeformerId> wrappedDeformers The deformers re-parented under it.
	 */
	data class Create(val id: DeformerId, val wrappedDrawables: List<DrawableId>, val wrappedDeformers: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.addWarp"
	}

	/**
	 * Creates a bone over the wrapped items, keeping them where they rest.
	 *
	 * @property DeformerId       id               The new bone.
	 * @property List<DrawableId> wrappedDrawables The drawables re-parented under it.
	 * @property List<DeformerId> wrappedDeformers The deformers re-parented under it.
	 */
	data class CreateBone(val id: DeformerId, val wrappedDrawables: List<DrawableId>, val wrappedDeformers: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.addBone"
	}

	/**
	 * Extrudes zero-length bones from selected bone points (a child from a tail, a sibling from a head).
	 *
	 * @property List<DeformerId> ids     The new bones.
	 * @property List<DeformerId> fromIds The bone each was extruded from, in [ids] order.
	 */
	data class ExtrudeBone(val ids: List<DeformerId>, val fromIds: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.bone.extrude"
	}

	/**
	 * Renames bones for the other side (Flip Names): each name's side mark is swapped, as arm.L becomes arm.R.
	 *
	 * @property List<DeformerId> ids The renamed bones.
	 */
	data class FlipBoneNames(val ids: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.bone.flipNames"
	}

	/**
	 * Renames bones for the side each rests on (Auto-Name Left/Right): a name that marks the other side is flipped,
	 * and a name that marks none takes the side's letter.
	 *
	 * @property List<DeformerId> ids The renamed bones.
	 */
	data class AutoNameBoneSides(val ids: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.bone.autoNameSides"
	}

	/**
	 * Resamples warps' lattices to a new row and column count, re-expressing children when needed to preserve rest positions.
	 *
	 * @property List<DeformerId> deformerIds The resized warps.
	 */
	data class ResizeLattice(val deformerIds: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.lattice.resize"
	}

	/**
	 * Subdivides each cell of the warps' lattices by integer factors along rows and columns.
	 *
	 * @property List<DeformerId> deformerIds The subdivided warps.
	 */
	data class SubdivideLattice(val deformerIds: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.lattice.subdivide"
	}

	/**
	 * Records unkeyed Pose-mode lattice edits held pending until keyed or discarded.
	 *
	 * @property List<DeformerId> deformerIds The shaped warps.
	 * @property ElementEditKind  kind        What shaped them.
	 */
	data class PoseLattice(val deformerIds: List<DeformerId>, val kind: ElementEditKind) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// A lattice has no UVs, so a reset to them reads as a plain move if passed.
				ElementEditKind.Grab, ElementEditKind.ResetToUvShape -> "change.pose.move"

				ElementEditKind.Scale -> "change.pose.scale"

				ElementEditKind.Rotate -> "change.pose.rotate"

				ElementEditKind.VertexSlide -> "change.pose.slide"

				ElementEditKind.ToShape -> "change.pose.toShape"

				ElementEditKind.ResetToDefault -> "change.pose.resetToDefault"

				ElementEditKind.GrabBrush -> "change.pose.grabBrush"

				ElementEditKind.PushBrush -> "change.pose.pushBrush"

				ElementEditKind.SmoothBrush -> "change.pose.smoothBrush"

				ElementEditKind.PinchBrush -> "change.pose.pinchBrush"
			}
	}

	/**
	 * Records unkeyed Pose-mode pivot edits for whole bones held pending until keyed or discarded.
	 *
	 * @property List<DeformerId> deformerIds The posed bones.
	 * @property MeshOperatorKind kind        The operator that posed them.
	 */
	data class PoseBone(val deformerIds: List<DeformerId>, val kind: MeshOperatorKind) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// Whole bones have no slide edge or pose-mode envelope edit; label them as a plain move if passed.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide, MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff -> "change.pose.bone.move"

				MeshOperatorKind.Scale -> "change.pose.bone.scale"

				MeshOperatorKind.Rotate -> "change.pose.bone.rotate"
			}
	}

	/**
	 * Sets a deformer's static opacity, which cascades onto every drawable beneath it.
	 *
	 * @property DeformerId id      The retargeted deformer.
	 * @property Float      opacity The new opacity, 0..1.
	 */
	data class SetOpacity(val id: DeformerId, val opacity: Float) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.opacity"
	}

	/**
	 * Sets a deformer's static multiply color, which cascades onto every drawable beneath it.
	 *
	 * @property DeformerId id    The retargeted deformer.
	 * @property ColorRgb   color The new multiply color.
	 */
	data class SetMultiplyColor(val id: DeformerId, val color: ColorRgb) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.multiplyColor"
	}

	/**
	 * Sets a deformer's static screen color, which cascades onto every drawable beneath it.
	 *
	 * @property DeformerId id    The retargeted deformer.
	 * @property ColorRgb   color The new screen color.
	 */
	data class SetScreenColor(val id: DeformerId, val color: ColorRgb) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.screenColor"
	}

	/**
	 * Sets a rotation deformer's static horizontal reflection.
	 * Stored on the channel side because a flag snaps to the floor cell instead of blending.
	 *
	 * @property DeformerId id   The retargeted deformer.
	 * @property Boolean    flip The new reflection state.
	 */
	data class SetFlipX(val id: DeformerId, val flip: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.flipX"
	}

	/**
	 * Sets a rotation deformer's static vertical reflection.
	 *
	 * @property DeformerId id   The retargeted deformer.
	 * @property Boolean    flip The new reflection state.
	 */
	data class SetFlipY(val id: DeformerId, val flip: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.flipY"
	}

	/**
	 * Binds a deformer to the organizational part that owns it, or clears the binding.
	 *
	 * @property DeformerId id     The deformer being rebound.
	 * @property PartId?    partId The part that now owns it, or null to clear.
	 */
	data class SetPart(val id: DeformerId, val partId: PartId?) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.part"
	}

	/**
	 * Deletes a deformer by unwrapping it - its child deformers and bound drawables re-home to its parent.
	 *
	 * @property DeformerId id The deleted deformer.
	 */
	data class Delete(val id: DeformerId) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.delete"
	}

	/**
	 * Sets a rotation deformer's static editor reference angle; no-op on warp deformers.
	 *
	 * @property DeformerId id    The rotation deformer whose base angle changed.
	 * @property Float      angle The new base angle in degrees.
	 */
	data class SetBaseAngle(val id: DeformerId, val angle: Float) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.baseAngle"
	}

	/**
	 * Sets a bone's length in its own space without moving any art; no-op on warp deformers.
	 *
	 * @property DeformerId id     The rotation deformer whose length changed.
	 * @property Float      length The new length.
	 */
	data class SetBoneLength(val id: DeformerId, val length: Float) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.boneLength"
	}

	/**
	 * Sets the envelope sizes for one or more bones without modifying existing weights or art.
	 *
	 * @property Map<DeformerId, BoneEnvelope> envelopeByBone The new sizes per bone.
	 */
	data class SetBoneEnvelopes(val envelopeByBone: Map<DeformerId, BoneEnvelope>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.boneEnvelope"
	}

	/**
	 * Sets a warp deformer's FFD interpolation mode (bilinear quad or triangle split) and re-expresses children
	 * to preserve rest positions; no-op on rotation deformers.
	 *
	 * @property DeformerId id   The warp deformer whose interpolation mode changed.
	 * @property Boolean    quad The new quad-transform state.
	 */
	data class SetQuadTransform(val id: DeformerId, val quad: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.quadTransform"
	}
}