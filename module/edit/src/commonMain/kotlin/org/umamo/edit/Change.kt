package org.umamo.edit

import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.RuntimeTarget

/**
 * How a [Change] participates in undo.  Reconciles the two channels a mutation feeds: the change-event
 * bus (everything emits) and the undo stack (only a subset are steps).  A change declares one of these,
 * so the [EditorSession] knows whether to push a history step without the call site hardcoding it.
 */
sealed interface Undoability {
	/** Pushes its own history step.  The common case (rename, reparent, visibility, a selection gesture). */
	object Undoable : Undoability

	/**
	 * Pushes a step, but a run that shares [key] within one gesture merges into a single step (a slider
	 * scrub, a continuous brush drag).  Reserved for gestures like these; no call site produces a
	 * [Coalescing] change yet.
	 *
	 * @property String key The coalescing identity; consecutive changes sharing it merge.
	 */
	data class Coalescing(val key: String) : Undoability

	/** Emits on the change bus but is never a history step (a tool/brush switch, a live preview frame). */
	object Transient : Undoability
}

/**
 * A described edit.  Carries the description of what changed — not how to undo it — because undo is by
 * immutable snapshot, not by inverse op (see [History]).  Every mutation emits a [Change] on the
 * session's change bus; the [undoability] decides whether it also becomes a history step, and [labelKey]
 * is a stable key the UI resolves to a localized history-panel label (kept here as a string so :edit
 * stays free of Compose resources).
 */
sealed interface Change {
	/** Whether this change is a history step, and how it coalesces. */
	val undoability: Undoability

	/** A stable key the UI maps to a localized history-panel / Edit-menu label. */
	val labelKey: String
}

/** Changes to a part (the organizational tree node). */
sealed interface PartChange : Change {
	/**
	 * Renames a part.
	 *
	 * @property PartId id The renamed part.
	 * @property String to The new name.
	 */
	data class Rename(val id: PartId, val to: String) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.rename"
	}

	/**
	 * Toggles whether a part is viewport-selectable.
	 *
	 * @property PartId id The part whose selectability changed.
	 * @property Boolean selectable The new selectable state.
	 */
	data class SetSelectable(val id: PartId, val selectable: Boolean) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.selectable"
	}

	/**
	 * Moves a part within the hierarchy (reparent and / or reorder among siblings).
	 *
	 * @property PartId id The moved part.
	 * @property PartId? toParentId The destination parent, or null for the top level.
	 * @property PartId? beforeId The sibling it was inserted before, or null when appended.
	 */
	data class Move(val id: PartId, val toParentId: PartId?, val beforeId: PartId?) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.move"
	}

	/**
	 * Deletes a part.  A cascade removes the whole subtree (the part, descendant parts, and their drawables);
	 * an ungroup removes only the folder and re-homes its contents up one level.
	 *
	 * @property PartId id The deleted part.
	 * @property Boolean cascade True for a subtree delete, false for an ungroup.
	 */
	data class Delete(val id: PartId, val cascade: Boolean) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.delete"
	}

	/**
	 * Toggles a part's guide-image (sketch) flag - an editor-only reference overlay, excluded from
	 * runtime (MOC3) export.
	 *
	 * @property PartId id The part whose sketch flag changed.
	 * @property Boolean sketch The new sketch state.
	 */
	data class SetSketch(val id: PartId, val sketch: Boolean) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.sketch"
	}

	/**
	 * Sets a part's own draw order (the sort key for its slot when it is grouped or isolated).
	 *
	 * @property PartId id The part whose draw order changed.
	 * @property Int order The new draw order.
	 */
	data class SetDrawOrder(val id: PartId, val order: Int) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.drawOrder"
	}

	/**
	 * Sets a part's rendering group mode (PassThrough / Grouped / Isolated), carrying the whole mode
	 * value - an Isolated switch brings its full composite, so one change covers a mode swap and any
	 * composite sub-field edit alike.
	 *
	 * @property PartId id The part whose group mode changed.
	 * @property PartGroupMode mode The new group mode.
	 */
	data class SetGroupMode(val id: PartId, val mode: PartGroupMode) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.groupMode"
	}

	/**
	 * Sets a part's compositing settings (opacity / blend / alpha / mask), stored latently regardless of
	 * group mode - so an isolated part's composite survives leaving and re-entering Isolated.  Applied only
	 * while the part is Isolated.
	 *
	 * @property PartId id The part whose composite changed.
	 * @property PartComposite composite The new composite settings.
	 */
	data class SetComposite(val id: PartId, val composite: PartComposite) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.composite"
	}
}

/** Changes to a drawable (an art mesh). */
sealed interface DrawableChange : Change {
	/**
	 * Renames a drawable.
	 *
	 * @property DrawableId id The renamed drawable.
	 * @property String to The new name.
	 */
	data class Rename(val id: DrawableId, val to: String) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.rename"
	}

	/**
	 * Toggles whether a drawable is viewport-selectable.
	 *
	 * @property DrawableId id The drawable whose selectability changed.
	 * @property Boolean selectable The new selectable state.
	 */
	data class SetSelectable(val id: DrawableId, val selectable: Boolean) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.selectable"
	}

	/**
	 * Moves a drawable in the organizational tree: to a new owning part (null = the root level) and / or a
	 * new position among its siblings.  Because the parts-panel order is also the draw-order tiebreak, this
	 * can change draw order, so the viewport follows.
	 *
	 * @property DrawableId id The moved drawable.
	 * @property PartId? toPartId The destination part, or null for the root level.
	 */
	data class Move(val id: DrawableId, val toPartId: PartId?) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.move"
	}

	/**
	 * Duplicates whole objects (Object-mode Shift+D): each copied drawable gets a fresh id and name, sits after
	 * its source in the org tree, and carries no glue membership; each copied warp or bone gets a fresh id and
	 * name and the same forms.  A copy whose source's parent was copied too sits under that parent's copy.
	 *
	 * @property List<DrawableId> ids The created drawable copies.
	 * @property List<DeformerId> deformerIds The created warp and bone copies.
	 */
	data class Duplicate(val ids: List<DrawableId>, val deformerIds: List<DeformerId> = emptyList()) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (deformerIds.isEmpty()) "change.drawable.duplicate" else "change.object.duplicate"
	}

	/**
	 * Deletes a drawable (and scrubs its mask / glue / render references).
	 *
	 * @property DrawableId id The deleted drawable.
	 */
	data class Delete(val id: DrawableId) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.delete"
	}

	/**
	 * Sets a drawable's color blend mode.
	 *
	 * @property DrawableId id The drawable whose blend mode changed.
	 * @property BlendMode mode The new blend mode.
	 */
	data class SetBlendMode(val id: DrawableId, val mode: BlendMode) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.blendMode"
	}

	/**
	 * Sets a drawable's alpha blend mode (Cubism 5.3's Porter-Duff-style alpha compositing).
	 *
	 * @property DrawableId id The drawable whose alpha blend mode changed.
	 * @property AlphaBlendMode mode The new alpha blend mode.
	 */
	data class SetAlphaBlendMode(val id: DrawableId, val mode: AlphaBlendMode) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.alphaBlendMode"
	}

	/**
	 * Toggles a drawable's back-face culling (false = double-sided, Cubism's default).
	 *
	 * @property DrawableId id The drawable whose culling changed.
	 * @property Boolean culling The new culling state.
	 */
	data class SetCulling(val id: DrawableId, val culling: Boolean) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.culling"
	}

	/**
	 * Toggles whether a drawable's clipping mask is inverted (the drawable shows outside the mask
	 * coverage instead of inside).
	 *
	 * @property DrawableId id The drawable whose mask inversion changed.
	 * @property Boolean invert The new inverted state.
	 */
	data class SetInvertMask(val id: DrawableId, val invert: Boolean) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.invertMask"
	}

	/**
	 * Binds a drawable to the deformer that deforms it (or unbinds it).  This is a cross-link, not a tree
	 * edge - a drawable is never a child of a deformer in the org tree - so it is a flat field write with
	 * no hierarchy surgery and no draw-order rederive.
	 *
	 * @property DrawableId id The drawable being rebound.
	 * @property DeformerId? parentDeformerId The deformer that now deforms it, or null to unbind.
	 */
	data class SetParentDeformer(val id: DrawableId, val parentDeformerId: DeformerId?) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.parentDeformer"
	}

	/**
	 * Replaces the whole list of drawables whose alpha clips this one.  The list flows as one value, so
	 * adding or removing a single mask is one undo step.
	 *
	 * @property DrawableId id The drawable whose mask list changed.
	 * @property List maskedBy The drawables that now clip it.
	 */
	data class SetMaskedBy(val id: DrawableId, val maskedBy: List<DrawableId>) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.maskedBy"
	}

	/**
	 * Sets a drawable's static opacity - the value its opacity channel falls back to when unkeyed.
	 *
	 * @property DrawableId id The retargeted drawable.
	 * @property Float opacity The new opacity, 0..1.
	 */
	data class SetOpacity(val id: DrawableId, val opacity: Float) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.opacity"
	}

	/**
	 * Sets a drawable's static draw order - the value its draw-order channel falls back to when unkeyed.
	 *
	 * Does NOT re-derive the render root: unlike a part's draw order, a drawable's is resolved per pose at
	 * render time (DeformPrepare reads it as the channel's static), so the derived group tree is unaffected.
	 *
	 * @property DrawableId id The retargeted drawable.
	 * @property Float drawOrder The new draw order.
	 */
	data class SetDrawOrder(val id: DrawableId, val drawOrder: Float) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.drawOrder"
	}

	/**
	 * Sets a drawable's per-art-mesh multiply color.  Writes only the static value - a track
	 * keyed on this channel shadows it, exactly like [SetOpacity] (see PuppetModelEdits.withDrawableMultiplyColor).
	 *
	 * @property DrawableId id The drawable whose multiply color changed.
	 * @property ColorRgb color The new multiply color.
	 */
	data class SetMultiplyColor(val id: DrawableId, val color: ColorRgb) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.multiplyColor"
	}

	/**
	 * Sets a drawable's per-art-mesh screen color; the static-value sibling of [SetMultiplyColor].
	 *
	 * @property DrawableId id The drawable whose screen color changed.
	 * @property ColorRgb color The new screen color.
	 */
	data class SetScreenColor(val id: DrawableId, val color: ColorRgb) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.screenColor"
	}
}

/** Changes to a deformer (warp or rotation). */
sealed interface DeformerChange : Change {
	/**
	 * Renames a deformer.
	 *
	 * @property DeformerId id The renamed deformer.
	 * @property String to The new name.
	 */
	data class Rename(val id: DeformerId, val to: String) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.rename"
	}

	/**
	 * Toggles whether a deformer is viewport-selectable.
	 *
	 * @property DeformerId id The deformer whose selectability changed.
	 * @property Boolean selectable The new selectable state.
	 */
	data class SetSelectable(val id: DeformerId, val selectable: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.selectable"
	}

	/**
	 * Moves a deformer within the nesting hierarchy (reparent, which changes deformation, and / or reorder).
	 *
	 * @property DeformerId id The moved deformer.
	 * @property DeformerId? toParentId The destination parent deformer, or null for a root deformer.
	 * @property DeformerId? beforeId The sibling it was inserted before, or null when appended.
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
	 * @property ElementEditKind kind What reshaped them.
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
	 * @property ElementEditKind kind What moved their points.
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
	 * Creates a warp around the selection (Create Warp Deformer): the warp is born with one keyform holding a lattice
	 * over the selection's bounds plus a margin, and the wrapped items are re-parented under it, kept where they rest.
	 *
	 * @property DeformerId id The new warp.
	 * @property List<DrawableId> wrappedDrawables The drawables re-parented under it.
	 * @property List<DeformerId> wrappedDeformers The deformers re-parented under it.
	 */
	data class Create(val id: DeformerId, val wrappedDrawables: List<DrawableId>, val wrappedDeformers: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.create"
	}

	/**
	 * Creates a bone over the selection (Create Bone): the bone is born standing straight up from its head, with one
	 * keyform or keyed on an angle parameter made with it, and the wrapped items are re-parented under it, kept where
	 * they rest.
	 *
	 * @property DeformerId id The new bone.
	 * @property List<DrawableId> wrappedDrawables The drawables re-parented under it.
	 * @property List<DeformerId> wrappedDeformers The deformers re-parented under it.
	 */
	data class CreateBone(val id: DeformerId, val wrappedDrawables: List<DrawableId>, val wrappedDeformers: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.createBone"
	}

	/**
	 * Extrudes bones from the selected points of an Edit session's bones: a child from a selected tail, a sibling from
	 * a head selected alone.  Each is born with no length, for the move that follows to pull its tail out.
	 *
	 * @property List<DeformerId> ids The new bones.
	 * @property List<DeformerId> fromIds The bone each was extruded from, in [ids] order.
	 */
	data class ExtrudeBone(val ids: List<DeformerId>, val fromIds: List<DeformerId>) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.bone.extrude"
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
	 * @property ElementEditKind kind What shaped them.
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
	 * @property MeshOperatorKind kind The operator that posed them.
	 */
	data class PoseBone(val deformerIds: List<DeformerId>, val kind: MeshOperatorKind) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// A whole bone has no edge to slide along, so a slide can only arrive through a future caller, where
				// reading as a plain move is the honest label.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide -> "change.pose.bone.move"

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
	 * @property DeformerId id The retargeted deformer.
	 * @property Float opacity The new opacity, 0..1.
	 */
	data class SetOpacity(val id: DeformerId, val opacity: Float) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.opacity"
	}

	/**
	 * Sets a deformer's static multiply color, which cascades onto every drawable beneath it.
	 *
	 * @property DeformerId id The retargeted deformer.
	 * @property ColorRgb color The new multiply color.
	 */
	data class SetMultiplyColor(val id: DeformerId, val color: ColorRgb) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.multiplyColor"
	}

	/**
	 * Sets a deformer's static screen color, which cascades onto every drawable beneath it.
	 *
	 * @property DeformerId id The retargeted deformer.
	 * @property ColorRgb color The new screen color.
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
	 * @property DeformerId id The retargeted deformer.
	 * @property Boolean flip The new reflection state.
	 */
	data class SetFlipX(val id: DeformerId, val flip: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.flipX"
	}

	/**
	 * Sets a ROTATION deformer's static vertical reflection.
	 *
	 * @property DeformerId id The retargeted deformer.
	 * @property Boolean flip The new reflection state.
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
	 * @property DeformerId id The deformer being rebound.
	 * @property PartId? partId The part that now owns it, or null to clear.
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
	 * @property DeformerId id The rotation deformer whose base angle changed.
	 * @property Float angle The new base angle in degrees.
	 */
	data class SetBaseAngle(val id: DeformerId, val angle: Float) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.baseAngle"
	}

	/**
	 * Sets a bone's length: how far its tail sits from its head, in the bone's own space.  It moves no art, since
	 * nothing is deformed by a bone's length.  A no-op on a warp deformer, so the transform short-circuits.
	 *
	 * @property DeformerId id The rotation deformer whose length changed.
	 * @property Float length The new length.
	 */
	data class SetBoneLength(val id: DeformerId, val length: Float) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.boneLength"
	}

	/**
	 * Sets a warp deformer's FFD interpolation mode (true = bilinear / quad, false = triangle split), with its
	 * children re-expressed so they rest where they rested under the new mapping.  A no-op on a rotation deformer (it
	 * has no lattice), so the transform short-circuits.
	 *
	 * @property DeformerId id The warp deformer whose interpolation mode changed.
	 * @property Boolean quad The new quad-transform state.
	 */
	data class SetQuadTransform(val id: DeformerId, val quad: Boolean) : DeformerChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.deformer.quadTransform"
	}
}

/** Changes to a parameter (an animation axis). */
sealed interface ParameterChange : Change {
	/**
	 * Commits a parameter scrub: the live value (pose) of one or more parameters reached a new resting
	 * position.  The pose is ephemeral editor state (not document content), snapshotted so the scrub is
	 * undoable.  Coalescing is realized upstream, at the gesture boundary: a continuous slider / 2D-pad
	 * drag streams transient preview frames straight to the renderer and commits exactly one [SetValue]
	 * on release, so a whole drag is a single undo step while two separate drags are two.  Hence this is a
	 * plain [Undoability.Undoable] step (one per commit), not a history-side merge.
	 *
	 * @property List<ParameterId> ids The parameters whose live value this gesture moved.
	 */
	data class SetValue(val ids: List<ParameterId>) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.value"
	}

	/**
	 * Sets a parameter's range (minimum / maximum) and default.  Document content - it changes the model
	 * and marks the document dirty.  The default is clamped within the range, and the live pose value is
	 * brought back into the new range as part of the same undo step.
	 *
	 * @property ParameterId id The parameter whose range changed.
	 * @property Float min The new minimum (normalized so it does not exceed [max]).
	 * @property Float default The new default, clamped within [min]..[max].
	 * @property Float max The new maximum.
	 */
	data class SetRange(val id: ParameterId, val min: Float, val default: Float, val max: Float) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.range"
	}

	/**
	 * Turns a parameter's repeat on or off.  Document content - it changes the model and marks the document
	 * dirty.  The live pose is untouched: a value inside the range is valid on either kind of axis.
	 *
	 * @property ParameterId id The parameter whose repeat changed.
	 * @property Boolean repeat Whether the axis now wraps past its limits.
	 */
	data class SetRepeat(val id: ParameterId, val repeat: Boolean) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.repeat"
	}

	/**
	 * Sets a parameter's note field.
	 *
	 * @property ParameterId id The parameter whose note changed.
	 * @property String note The new note, empty for none.
	 */
	data class SetNote(val id: ParameterId, val note: String) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.note"
	}

	/**
	 * Links two adjacent parameters into one 2D pad, or removes that link.  Document content - it
	 * changes the model and marks the document dirty.  The live pose is untouched: both parameters
	 * keep their values, only the panel presentation folds into (or splits out of) a pad.
	 *
	 * @property ParameterId horizontal The X-axis (upper) parameter.
	 * @property ParameterId vertical The Y-axis parameter (the next parameter below in panel order).
	 * @property Boolean linked True to create the link, false to remove it.
	 */
	data class SetLink(val horizontal: ParameterId, val vertical: ParameterId, val linked: Boolean) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (linked) "change.parameter.link" else "change.parameter.unlink"
	}

	/**
	 * Reorders a parameter row in the panel's group tree, or moves it into or out of a group.  Layout only
	 * - the flat parameters list and the links are untouched.  The subject is one or two adjacent parameter
	 * leaves (a slider or a linked pad) or a whole group.
	 *
	 * @property ParameterMoveSubject subject The leaves or group being moved.
	 * @property ParameterGroupId? toParentGroupId The destination group, or null for the root level.
	 */
	data class MoveNode(val subject: ParameterMoveSubject, val toParentGroupId: ParameterGroupId?) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.move"
	}

	/**
	 * Creates a new empty parameter group.
	 *
	 * @property ParameterGroupId id The minted id of the new group.
	 */
	data class CreateGroup(val id: ParameterGroupId) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.groupCreate"
	}

	/**
	 * Deletes a parameter group by unwrapping it - its child parameters splice into the parent in place,
	 * so no parameter is lost.
	 *
	 * @property ParameterGroupId id The dissolved group.
	 */
	data class DeleteGroup(val id: ParameterGroupId) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.groupDelete"
	}

	/**
	 * Renames a parameter group.
	 *
	 * @property ParameterGroupId id The renamed group.
	 * @property String to The new display name.
	 */
	data class RenameGroup(val id: ParameterGroupId, val to: String) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.groupRename"
	}

	/**
	 * Creates a new animatable parameter (a fresh axis).
	 *
	 * @property ParameterId id The minted id of the new parameter.
	 */
	data class Create(val id: ParameterId) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.create"
	}

	/**
	 * Gives bones an angle parameter each: a new parameter per bone, with the bone's angle keyed across its range.
	 *
	 * @property List<ParameterId> ids The minted ids of the new parameters, in [boneIds] order.
	 * @property List<DeformerId> boneIds The bones keyed on them.
	 */
	data class CreateBoneAngles(val ids: List<ParameterId>, val boneIds: List<DeformerId>) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.createBoneAngle"
	}

	/**
	 * Renames a parameter (its display name; the id is format-level and stays fixed).
	 *
	 * @property ParameterId id The renamed parameter.
	 * @property String to The new display name.
	 */
	data class Rename(val id: ParameterId, val to: String) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.rename"
	}

	/**
	 * Deletes a parameter everywhere - the axis list, the panel tree, any link, the pose, and every
	 * object's keyform grid (that axis collapses to the parameter's default slice).
	 *
	 * @property ParameterId id The deleted parameter.
	 */
	data class Delete(val id: ParameterId) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.delete"
	}
}

/** Changes to document-wide properties that live on the model root rather than on any one entity. */

sealed interface DocumentChange : Change {
	/**
	 * Sets the document canvas size in world units.  Document content, so it marks the document dirty.
	 *
	 * @property Float width The new canvas width.
	 * @property Float height The new canvas height.
	 */
	data class SetCanvasSize(val width: Float, val height: Float) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.canvasSize"
	}

	/**
	 * Sets the world origin (where the viewport axis lines cross, in world space).  Document content, so
	 * it marks the document dirty.
	 *
	 * @property Float x The new world-origin x.
	 * @property Float z The new world-origin z (up).
	 */
	data class SetWorldOrigin(val x: Float, val z: Float) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.worldOrigin"
	}

	/**
	 * Sets the document's runtime-compatibility target.  Document content, so it marks the document
	 * dirty.
	 *
	 * @property RuntimeTarget target The new runtime target.
	 */
	data class SetRuntimeTarget(val target: RuntimeTarget) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.runtimeTarget"
	}

	/**
	 * Switches the puppet between displaying from its source artwork and from the packed atlas.
	 * Document content - the source formats author it - so it marks the document dirty.
	 *
	 * @property Boolean fromSourceLayers True to display from the source artwork, false from the atlas.
	 */
	data class SetSourceLayerDisplay(val fromSourceLayers: Boolean) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.sourceLayerDisplay"
	}

	/**
	 * Moves one or more pieces of source art to new spots on their pages, re-mapping every drawable
	 * over them - one step for a whole placement gesture, however many tiles it carried.  Document
	 * content - a pack is authored - so it marks the document dirty.
	 *
	 * The label names the operator that ran, so the history panel and the operation settings strip
	 * read Rotate or Scale when that is what happened; a placement written by no gesture at all (a
	 * property edit, a test) reads as a move.
	 *
	 * @property List<AtlasTileId> tileIds The tiles that moved.
	 * @property MeshOperatorKind? kind    The placement operator that produced the move, or null.
	 */
	data class SetAtlasPlacement(
		val tileIds: List<AtlasTileId>,
		val kind: MeshOperatorKind? = null,
	) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				MeshOperatorKind.Rotate -> "change.document.atlasPlacement.rotate"

				MeshOperatorKind.Scale -> "change.document.atlasPlacement.scale"

				// A placement has no slide; one arriving under that kind can only have moved.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide, null -> "change.document.atlasPlacement"
			}
	}

	/**
	 * Pins or unpins one or more pieces of packed source art, so a repack keeps (or may move) their
	 * placements.  Editor state on the model, undoable like any other edit; it marks the document
	 * dirty because the native format will carry it.
	 *
	 * @property List<AtlasTileId> tileIds The tiles pinned or unpinned.
	 * @property Boolean           pinned  True to pin, false to unpin.
	 */
	data class SetAtlasPin(
		val tileIds: List<AtlasTileId>,
		val pinned: Boolean,
	) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (pinned) "change.document.atlasPin" else "change.document.atlasUnpin"
	}

	/**
	 * Repacks the whole atlas: a new page inventory, every tile placed anew, every bound drawable
	 * re-mapped over it.  Document content - the pack is authored - so it marks the document dirty.
	 *
	 * @property Int tileCount The number of tiles placed onto the new pages.
	 * @property Int pageCount The number of pages the repack produced.
	 */
	data class RepackAtlas(val tileCount: Int, val pageCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.atlasRepack"
	}

	/**
	 * Rebinds one piece of source art to another layer of a listed artwork file, or unbinds it.
	 * Document content the native format carries, so it marks the document dirty.
	 *
	 * @property AtlasTileId tileId The tile rebound.
	 * @property Boolean     bound  True when a layer was bound, false when the tile was unbound.
	 */
	data class SetTileSource(val tileId: AtlasTileId, val bound: Boolean) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (bound) "change.document.tileSource" else "change.document.tileUnbind"
	}

	/**
	 * Removes one piece of source art from the atlas: a tile no drawable samples (its drawables were
	 * deleted, or it never had any), so it stops taking a page slot and a Sources row.  Its pixels stay
	 * in the document's raster store, so undo shows it again.  Document content, so it marks the
	 * document dirty.  With [ignoredLayer] the layer the tile was bound to is marked ignored in the same
	 * step, so a reload does not mint the art back (Settings > Import decides).
	 *
	 * @property AtlasTileId tileId       The tile removed.
	 * @property Boolean     ignoredLayer Whether the tile's layer was marked ignored with it.
	 */
	data class DeleteTile(val tileId: AtlasTileId, val ignoredLayer: Boolean = false) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (ignoredLayer) "change.document.deleteTileIgnore" else "change.document.deleteTile"
	}

	/**
	 * Marks or clears the ignore on one layer of a listed artwork file: while marked, a reload leaves the
	 * layer out of the rig instead of minting a drawable for it.  Document content the native format
	 * carries, so it marks the document dirty.
	 *
	 * @property ArtSourceId sourceId The file.
	 * @property String      layerKey The layer's key within it.
	 * @property Boolean     ignored  True when the layer was marked, false when the mark was cleared.
	 */
	data class SetLayerIgnored(val sourceId: ArtSourceId, val layerKey: String, val ignored: Boolean) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (ignored) "change.document.layerIgnore" else "change.document.layerUnignore"
	}

	/**
	 * Adds an artwork file to the document: its source record and layer inventory, one tile and one
	 * drawable per layer with art, one part per folder, packed onto the pages beside the existing art.
	 * Document content, so it marks the document dirty.
	 *
	 * @property String sourceName    The file's display name.
	 * @property Int    drawableCount How many drawables it added.
	 */
	data class AddArtwork(val sourceName: String, val drawableCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.importArtwork"
	}

	/**
	 * Reloads the document's artwork files: every changed layer's tile replaced with its new art, a lost
	 * layer's tile rebound to the layer that re-created it, the layers the files gained added, the untouched
	 * drawables following their layers' eye toggles, the inventories refreshed, and the changed tiles packed
	 * beside the existing art - one step for however many files were read.  Document content, so it marks
	 * the document dirty.
	 *
	 * @property Int fileCount       How many files were re-read.
	 * @property Int replacedCount   How many tiles took new art (the rebound ones among them).
	 * @property Int addedCount      How many drawables the files' new layers added.
	 * @property Int matchedCount    How many tiles the matcher rebound to a re-created layer.
	 * @property Int missingCount    How many bound layers the files no longer have (left for review).
	 * @property Int visibilityCount How many drawables followed their layer's eye toggle in the file.
	 */
	data class ReloadArtwork(
		val fileCount: Int,
		val replacedCount: Int,
		val addedCount: Int,
		val matchedCount: Int,
		val missingCount: Int,
		val visibilityCount: Int = 0,
	) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.reloadArtwork"
	}

	/**
	 * Rebinds a tile to another source layer with that layer's art pulled in: the tile replaced, its
	 * drawables carried over it, the file's inventory refreshed.  Document content, so it marks the
	 * document dirty.  A rebinding that could not pull the art (the file missing) is a
	 * [SetTileSource] instead.
	 *
	 * @property AtlasTileId tileId The tile that was rebound (its id before the replacement).
	 */
	data class RelinkArtwork(val tileId: AtlasTileId) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.relinkArtwork"
	}

	/**
	 * Matches the bindings the files no longer resolve to the layers the matcher is confident about:
	 * every accepted tile rebound with its layer's art pulled in and packed beside the existing art,
	 * the inventories refreshed - one step for however many files were scored.  Document content, so it
	 * marks the document dirty.
	 *
	 * @property Int matchedCount   How many tiles were rebound.
	 * @property Int remainingCount How many bindings are still left for review.
	 */
	data class MatchArtwork(val matchedCount: Int, val remainingCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.matchArtwork"
	}

	/**
	 * Repoints one artwork record at another file: the record's name, path, and format rewritten, every
	 * binding the new file resolves by key reloaded, the confident matches rebound, and the rest flagged
	 * for review with the file's layers left as their candidates.  Document content, so it marks the
	 * document dirty.
	 *
	 * @property String sourceName   The new file's display name.
	 * @property Int    matchedCount How many bindings the new file resolved by key (changed or not).
	 * @property Int    reboundCount How many bindings the matcher rebound to the new file's layers.
	 * @property Int    missingCount How many bindings neither resolved, left for review.
	 */
	data class ReplaceArtwork(val sourceName: String, val matchedCount: Int, val reboundCount: Int, val missingCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.replaceArtwork"
	}
}

/** Changes to an object's Parts-panel eye, for one object or for many at once. */
sealed interface VisibilityChange : Change {
	/**
	 * Toggles a part's eye.  Cascades at render time (hiding a part hides its subtree), but the stored change
	 * is just this one part's flag.
	 *
	 * @property PartId id The part whose visibility changed.
	 * @property Boolean visible The new visibility.
	 */
	data class Part(val id: PartId, val visible: Boolean) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.part"
	}

	/**
	 * Toggles a drawable's own eye.
	 *
	 * @property DrawableId id The drawable whose visibility changed.
	 * @property Boolean visible The new visibility.
	 */
	data class Drawable(val id: DrawableId, val visible: Boolean) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.drawable"
	}

	/**
	 * Toggles a deformer's own eye, which hides its overlay and nothing nested in it.
	 *
	 * @property DeformerId id The deformer whose visibility changed.
	 * @property Boolean visible The new visibility.
	 */
	data class Deformer(val id: DeformerId, val visible: Boolean) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.deformer"
	}

	/**
	 * Hides everything outside the selection, each unselected branch at its topmost part or drawable, and each
	 * unselected deformer still shown after that.
	 *
	 * @property List<SelectionTarget> hidden The parts, drawables, and deformers whose own eye turned off.
	 */
	data class HideUnselected(val hidden: List<SelectionTarget>) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.hideUnselected"
	}

	/**
	 * Turns on the eye of every part, drawable, and deformer that had it off.
	 *
	 * @property List<SelectionTarget> shown The parts, drawables, and deformers whose own eye turned on.
	 */
	data class UnhideAll(val shown: List<SelectionTarget>) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.unhideAll"
	}
}

/** Changes that bind a relation of many objects at once. */
sealed interface RelationChange : Change {
	/**
	 * Gives several objects the binding one of them holds - its parent part, its parent deformer, or one of its
	 * clip masks - as one step.
	 *
	 * @property List<SelectionTarget> targets The objects that took the binding.
	 */
	data class CopyToSelected(val targets: List<SelectionTarget>) : RelationChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.relation.copyToSelected"
	}
}

/**
 * A keyform authoring edit: binding a channel to a parameter, capturing a key, or removing one.
 *
 * Carries the CHANNEL rather than the whole target because that is what the history label needs to read
 * usefully ("Insert Opacity Key"); the entity is already obvious from what the user was pointing at.
 */
sealed interface KeyformChange : Change {
	/**
	 * The channel the edit was made on, or null for a GEOMETRY track.
	 *
	 * Nullable rather than a fourth "geometry" FormChannel constant: geometry is a separate typed field on
	 * every owner precisely so a scalar track can never reach the delta-texture builder, and giving it a
	 * FormChannel would undo that at the type level for the sake of a history label.
	 */
	val channel: FormChannel?

	/**
	 * A key captured at the current pose - which also BINDS the channel to the parameter when it was not
	 * keyed on it before, since a capture with nowhere to land seeds its own axis.
	 *
	 * @property FormChannel? channel The channel keyed, or null for geometry.
	 */
	data class InsertKey(override val channel: FormChannel?) : KeyformChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.keyform.insert"
	}

	/**
	 * A key dragged to a new position on its parameter, carrying its stored value with it.
	 *
	 * @property FormChannel? channel The channel the key belongs to, or null for geometry.
	 */
	data class MoveKey(override val channel: FormChannel?) : KeyformChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.keyform.move"
	}

	/**
	 * A key deleted, which also UNBINDS the channel when it was the last one holding the axis up, since
	 * removal collapses an axis rather than leaving a single key behind.
	 *
	 * @property FormChannel? channel The channel the key came off, or null for geometry.
	 */
	data class DeleteKey(override val channel: FormChannel?) : KeyformChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.keyform.delete"
	}
}

/**
 * Changes to a drawable's art mesh (its interior geometry, edited in Edit mode), plus the Object-mode move of whole
 * drawables and warps ([TransformObjects]).
 *
 * The three whole-gesture transforms ([TransformVertices], [TransformObjects], [TransformUvs]) each carry what they
 * performed ([ElementEditKind] for the vertices, the [MeshOperatorKind] for the others), so the history panel can name
 * the operation rather than filing every Grab, Scale, and Rotate under one "Move" label.  The kind names WHAT the
 * transform was, not how it was driven: the Properties panel's typed Size row records Scale with no modal operator
 * ever latching.
 *
 * Each label key is resolved by an exhaustive `when` over the kind rather than by interpolating a suffix
 * into a namespace.  Interpolation would happily mint a key like `change.object.slide` that no string
 * resource answers, and an unmapped key degrades silently to the generic "Edit" label in the history panel.
 */
sealed interface MeshChange : Change {
	/**
	 * Transforms a set of mesh vertices to new rest positions, per drawable - an Edit session spans several
	 * meshes, so one gesture can move vertices on each of them as a single undo step.  The pose is
	 * unaffected; this edits the rest geometry, which is document content.
	 *
	 * @property Map<DrawableId, List<Int>> vertexIndicesByDrawable The vertices this gesture moved, per
	 *   drawable (for the history-panel detail).
	 * @property ElementEditKind kind What this step did to the vertices, which selects the history label.
	 */
	data class TransformVertices(
		val vertexIndicesByDrawable: Map<DrawableId, List<Int>>,
		val kind: ElementEditKind,
	) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				ElementEditKind.Grab -> "change.mesh.move"
				ElementEditKind.Scale -> "change.mesh.scale"
				ElementEditKind.Rotate -> "change.mesh.rotate"
				ElementEditKind.VertexSlide -> "change.mesh.slide"
				ElementEditKind.ToShape -> "change.mesh.toShape"
			}
	}

	/**
	 * A topology edit of one mesh (duplicate / merge / rip / connect): the vertex count changes, every
	 * keyform cell's deltas are rebuilt, and the glue pairs remap.  One change kind per operation so the
	 * history panel names what happened.
	 *
	 * @property DrawableId drawableId The drawable whose mesh's topology changed.
	 * @property String labelKey The operation's history label key (change.mesh.duplicate / merge / rip / connect).
	 */
	data class TopologyEdit(val drawableId: DrawableId, override val labelKey: String) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
	}

	/**
	 * Generates one or more drawables' meshes from their art in one step: every listed mesh is replaced
	 * by a generated one, its keyform deltas, blend shapes, and glue pairs carried over from the mesh it
	 * replaced.
	 *
	 * @property List<DrawableId> drawableIds The drawables whose meshes were replaced.
	 */
	data class GenerateFromArt(val drawableIds: List<DrawableId>) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.generateFromArt"
	}

	/**
	 * Gives one or more drawables a quad over their art in one step: every listed mesh is replaced by a
	 * quad (with any glued vertex kept in it), its keyform deltas, blend shapes, and glue pairs carried
	 * over from the mesh it replaced.
	 *
	 * @property List<DrawableId> drawableIds The drawables whose meshes were replaced.
	 */
	data class GenerateQuad(val drawableIds: List<DrawableId>) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.generateQuad"
	}

	/**
	 * Transforms whole objects - an Object-mode Grab / Scale / Rotate of the selected drawables, warps, and bones, a
	 * Shift+S selection snap, or the Properties panel's typed Position / Size rows.  A drawable's every vertex
	 * moves to new rest positions; a warp's every grid cell and blend-shape form moves, and so does every pivot a
	 * bone carries, their art following.  Recorded as one undo step for the whole gesture even though several
	 * objects move.  The pose is unaffected; this edits rest geometry and deformer forms, which are document content.
	 *
	 * @property List<DrawableId> drawableIds The drawables this gesture moved (for the history-panel detail).
	 * @property MeshOperatorKind kind The operator this gesture ran, which selects the history label.
	 * @property List<DeformerId> deformerIds The warps and bones this gesture moved.
	 */
	data class TransformObjects(
		val drawableIds: List<DrawableId>,
		val kind: MeshOperatorKind,
		val deformerIds: List<DeformerId> = emptyList(),
	) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// Object mode cannot latch a Vertex Slide (the command is Edit-mode gated), so it can only
				// arrive here through a future caller - where reading as a plain move is the honest label.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide -> "change.object.move"

				MeshOperatorKind.Scale -> "change.object.scale"

				MeshOperatorKind.Rotate -> "change.object.rotate"
			}
	}

	/**
	 * Transforms a set of mesh vertices' texture coordinates to new atlas positions, per drawable - the UV
	 * editor's modal Grab / Scale / Rotate, the texture-mapping counterpart of [TransformVertices].  Rest
	 * geometry and the pose are unaffected; this edits which texels the mesh samples, which is
	 * document content.
	 *
	 * @property Map<DrawableId, List<Int>> vertexIndicesByDrawable The vertices whose UVs this gesture
	 *   moved, per drawable (for the history-panel detail).
	 * @property MeshOperatorKind kind The operator this gesture ran, which selects the history label.
	 */
	data class TransformUvs(
		val vertexIndicesByDrawable: Map<DrawableId, List<Int>>,
		val kind: MeshOperatorKind,
	) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// The UV editor has no Vertex Slide yet (see TODO § UV Editor); until it does, a slide can
				// only reach here as a move.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide -> "change.uv.move"

				MeshOperatorKind.Scale -> "change.uv.scale"

				MeshOperatorKind.Rotate -> "change.uv.rotate"
			}
	}

	/**
	 * Mirrors the selected vertices' texture coordinates about the transform pivot - the UV editor's
	 * explicit Mirror U / V commands, which serve the duplicated-and-flipped texture regions workflow
	 * (e.g. both eyes sampling one eye texture).  Rest geometry and the pose are unaffected; document
	 * content like [TransformUvs].
	 *
	 * @property List<DrawableId> drawableIds The drawables whose UVs mirrored (for the history-panel detail).
	 * @property Boolean mirrorU True for a U (horizontal) mirror, false for a V (vertical) mirror.
	 */
	data class MirrorUvs(val drawableIds: List<DrawableId>, val mirrorU: Boolean) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.uv.mirror"
	}
}

/**
 * Changes to ephemeral editor state — selection and mode — which ride alongside the document model in
 * a history snapshot rather than inside [org.umamo.runtime.model.PuppetModel].  Selection gestures are
 * full undo steps (the user's chosen Blender-faithful granularity); a mode toggle is transient.
 */
sealed interface EditorStateChange : Change {
	/** A selection gesture (click, deselect, range).  Its own undo step so a misclick is recoverable. */
	object SelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.selection"
	}

	/**
	 * A parameter-target gesture (clicking a parameter row).  Its own undo step, like the object and mesh
	 * selection gestures, so undoing back across a keyform edit restores the parameter it was made on.
	 */
	object ParameterSelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.select"
	}

	/**
	 * An Edit-mode element-selection gesture (click, box, deselect).  Its own undo step, like its
	 * object-mode counterpart [SelectionChanged], so a misclick that loses a selection is recoverable.
	 */
	object MeshSelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.select"
	}

	/**
	 * The keyform sheet's key selection changed (a click, a shift-click, a marquee, or a clear).
	 *
	 * @see MeshSelectionChanged for the same granularity in Edit mode.
	 */
	object KeySelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.keyform.select"
	}

	/**
	 * An Edit-mode select-mode switch (vertex / edge / face).  Its own undo step, so undoing back across
	 * the switch restores both the prior mode and the selection it converted - the flush-down / derive-up
	 * conversion is lossy by design (Blender-faithful), so only the snapshot can bring the set back.
	 *
	 * @property MeshSelectMode selectMode The new select mode.
	 */
	data class MeshSelectModeChanged(val selectMode: MeshSelectMode) : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.selectMode"
	}

	/**
	 * An Object/Edit mode toggle.  Its own undo step (like a selection gesture), so undoing back across a
	 * mode change restores the prior mode together with the vertex selection it seeded - the editor never
	 * ends up in Edit mode showing a state that was captured in Object mode.
	 *
	 * @property EditorMode mode The new mode.
	 */
	data class ModeChanged(val mode: EditorMode) : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mode"
	}

	/**
	 * Every unkeyed edit held at the pose discarded at once - the channel values and the Pose-mode lattices and
	 * pivots - with the pose and the model untouched.  Its own undo step, so undoing it brings the edits back.
	 */
	object PoseEditsCleared : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.pose.clearEdits"
	}
}