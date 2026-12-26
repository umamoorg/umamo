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
	 * Reshapes one or more warps' lattices at rest (a finished Edit-mode G / S / R or Vertex Slide over lattice
	 * points): every form of each warp shifts by the same parent-space offset, and the warps' children are
	 * re-expressed so they rest where they rested.  Labelled by the operator, like a mesh transform.
	 *
	 * @property List<DeformerId> deformerIds The reshaped warps.
	 * @property ElementEditKind  kind        What reshaped them.
	 */
	data class ReshapeLattice(val deformerIds: List<DeformerId>, val kind: ElementEditKind) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				ElementEditKind.Grab -> "change.lattice.move"
				ElementEditKind.Scale -> "change.lattice.scale"
				ElementEditKind.Rotate -> "change.lattice.rotate"
				ElementEditKind.VertexSlide -> "change.lattice.slide"
				ElementEditKind.ToShape -> "change.lattice.toShape"
			}
	}

	/**
	 * Edits one or more bones' rest (a finished Edit-mode G / S / R over their heads and tails): each bone's head,
	 * base angle, and length change so it rests where its points were put, and what is under it is re-expressed so it
	 * rests where it rested.  Labelled by the operator, like a lattice reshape.
	 *
	 * @property List<DeformerId> deformerIds The edited bones.
	 * @property ElementEditKind  kind        What moved their points.
	 */
	data class ReshapeBone(val deformerIds: List<DeformerId>, val kind: ElementEditKind) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// A bone takes no Vertex Slide and no To Shape, so either could only arrive through a future caller,
				// where reading as a plain move is the honest label.
				ElementEditKind.Grab, ElementEditKind.VertexSlide, ElementEditKind.ToShape -> "change.bone.move"

				ElementEditKind.Scale -> "change.bone.scale"

				ElementEditKind.Rotate -> "change.bone.rotate"
			}
	}

	/**
	 * Creates a warp around the selection (Add Warp Deformer): the warp is born with one keyform holding a lattice
	 * over the selection's bounds plus a margin, and the wrapped items are re-parented under it, kept where they rest.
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
	 * Creates a bone over the selection (Add Bone): the bone is born standing straight up from its head, with one
	 * keyform or keyed on an angle parameter made with it, and the wrapped items are re-parented under it, kept where
	 * they rest.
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
	 * Extrudes bones from the selected points of an Edit session's bones: a child from a selected tail, a sibling from
	 * a head selected alone.  Each is born with no length, for the move that follows to pull its tail out.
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
	 * Gives warps a new lattice resolution typed as rows and columns: every grid cell and blend-shape form of each warp
	 * is resampled onto the new grid, and the children are re-expressed so they rest where they rested whenever the
	 * resample cannot keep the old map exactly.
	 *
	 * @property List<DeformerId> deformerIds The resized warps.
	 */
	data class ResizeLattice(val deformerIds: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.lattice.resize"
	}

	/**
	 * Splits every cell of warps' lattices by whole factors along rows and columns - [ResizeLattice] by multiples, which
	 * keeps a quad-mode warp's map exactly.
	 *
	 * @property List<DeformerId> deformerIds The subdivided warps.
	 */
	data class SubdivideLattice(val deformerIds: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.lattice.subdivide"
	}

	/**
	 * Shapes one or more warps' lattices at the pose without keying them (a finished Pose-mode G / S / R, Vertex
	 * Slide, snap, or To Shape over lattice points): the shaped lattices are held pending until a key consumes them or
	 * the pose moves, and the model is untouched.  Labelled by what shaped them, like a mesh transform.
	 *
	 * @property List<DeformerId> deformerIds The shaped warps.
	 * @property ElementEditKind  kind        What shaped them.
	 */
	data class PoseLattice(val deformerIds: List<DeformerId>, val kind: ElementEditKind) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				ElementEditKind.Grab -> "change.pose.move"
				ElementEditKind.Scale -> "change.pose.scale"
				ElementEditKind.Rotate -> "change.pose.rotate"
				ElementEditKind.VertexSlide -> "change.pose.slide"
				ElementEditKind.ToShape -> "change.pose.toShape"
			}
	}

	/**
	 * Poses one or more whole bones without keying them (a finished Pose-mode G / S / R over bones): each bone's pivot
	 * is held pending until a key consumes it or the pose moves, and the model is untouched.  Labelled by the operator
	 * that posed them, like an object transform.
	 *
	 * @property List<DeformerId> deformerIds The posed bones.
	 * @property MeshOperatorKind kind        The operator that posed them.
	 */
	data class PoseBone(val deformerIds: List<DeformerId>, val kind: MeshOperatorKind) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// A whole bone has no edge to slide along, and a pose changes no envelope, so either can only arrive through
				// a future caller, where reading as a plain move is the honest label.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide, MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff -> "change.pose.bone.move"

				MeshOperatorKind.Scale -> "change.pose.bone.scale"

				MeshOperatorKind.Rotate -> "change.pose.bone.rotate"
			}
	}

	/**
	 * Sets a deformer's static opacity - the value its opacity channel falls back to when unkeyed.
	 *
	 * A deformer's render channels CASCADE: this multiplies onto every drawable beneath it, so it is not
	 * the same lever as setting each of those drawables' own opacity.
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
	 * Sets a ROTATION deformer's static horizontal reflection.
	 *
	 * A flag rather than a scalar, so it snaps to the floor cell instead of blending - which is why it
	 * lives on the channel side rather than on the pivot form.
	 *
	 * @property DeformerId id   The retargeted deformer.
	 * @property Boolean    flip The new reflection state.
	 */
	data class SetFlipX(val id: DeformerId, val flip: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.flipX"
	}

	/**
	 * Sets a ROTATION deformer's static vertical reflection.
	 *
	 * @property DeformerId id   The retargeted deformer.
	 * @property Boolean    flip The new reflection state.
	 */
	data class SetFlipY(val id: DeformerId, val flip: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.flipY"
	}

	/**
	 * Binds a deformer to the organizational part that owns it (or clears the binding).  A loose reference
	 * into the org tree - no [org.umamo.runtime.model.Part.children] entry corresponds to it - so this is a
	 * flat field write, not tree surgery.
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
	 * Sets a rotation deformer's static editor reference angle.  A no-op on a warp deformer (it has no
	 * base angle), so the transform short-circuits.
	 *
	 * @property DeformerId id    The rotation deformer whose base angle changed.
	 * @property Float      angle The new base angle in degrees.
	 */
	data class SetBaseAngle(val id: DeformerId, val angle: Float) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.baseAngle"
	}

	/**
	 * Sets a bone's length: how far its tail sits from its head, in the bone's own space.  It moves no art, since
	 * nothing is deformed by a bone's length.  A no-op on a warp deformer, so the transform short-circuits.
	 *
	 * @property DeformerId id     The rotation deformer whose length changed.
	 * @property Float      length The new length.
	 */
	data class SetBoneLength(val id: DeformerId, val length: Float) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.boneLength"
	}

	/**
	 * Sets the sizes of one or more bones' envelopes, the area a bind by envelope gives weight to.  It moves no art and
	 * changes no weight that is already bound.
	 *
	 * @property Map<DeformerId, BoneEnvelope> envelopeByBone The new sizes per bone.
	 */
	data class SetBoneEnvelopes(val envelopeByBone: Map<DeformerId, BoneEnvelope>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.boneEnvelope"
	}

	/**
	 * Sets a warp deformer's FFD interpolation mode (true = bilinear / quad, false = triangle split), with its
	 * children re-expressed so they rest where they rested under the new mapping.  A no-op on a rotation deformer (it
	 * has no lattice), so the transform short-circuits.
	 *
	 * @property DeformerId id   The warp deformer whose interpolation mode changed.
	 * @property Boolean    quad The new quad-transform state.
	 */
	data class SetQuadTransform(val id: DeformerId, val quad: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.quadTransform"
	}
}