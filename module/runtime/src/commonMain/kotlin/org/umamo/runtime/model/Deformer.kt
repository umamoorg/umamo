package org.umamo.runtime.model

import org.umamo.runtime.modifier.ObjectModifier

/**
 * A deformer in the rig hierarchy (either warp or rotation).
 *
 * Deformers nest via [parent] (the transform hierarchy a drawable inherits) and also belong to a
 * part via [partId] (the organizational tree), mirroring CMO3's `targetDeformerGuid` vs
 * `parentGuid`.
 */
sealed interface Deformer {
	val id: DeformerId

	/** The user-facing display name (CMO3 localName), e.g. "Warp Deformer of Bag front12"; the id when unnamed. */
	val name: String

	/** Parent deformer in the nesting (transform) hierarchy, or null at the root. */
	val parent: DeformerId?

	/** The part this deformer belongs to (organizational tree), or null at the root. */
	val partId: PartId?

	/**
	 * The deformer's per-channel keyform tracks.  Lives on the interface so generic rig walks can
	 * access tracks without branching on deformer subtype.
	 */
	val channelGrids: ChannelGrids

	/**
	 * Whether the deformer can be picked in the viewport.  Maps inverted to CMO3's `isLocked`
	 * (`isLocked = !isSelectable`).
	 */
	val isSelectable: Boolean

	/**
	 * Whether the deformer's overlay is drawn in the viewport.  The art it deforms and nested
	 * deformers keep their own visibility toggles (see visibleDeformerIds).
	 *
	 * MOC3 §5.6 s13; CMO3 ACParameterControllableSource.isVisible.  A Cubism bake normally deletes
	 * hidden deformers, though some corpus models retain them (e.g. Azxiana keeps 7).
	 */
	val isVisible: Boolean

	/**
	 * The deformer's second MOC3 flag (§5.6 s14), preserved for round-trip fidelity.
	 *
	 * Always 1 across the corpus, so its exact semantics are unconfirmed; it is distinct from
	 * [isVisible].  MOC3-only and currently unread.
	 */
	val isEnabled: Boolean

	/**
	 * The deformer's modifiers, applied in order to every mesh parented to it or to a deformer under it.  A mesh that is
	 * only weighted to the deformer is not under it.
	 */
	val modifiers: List<ObjectModifier>

	/**
	 * Warp deformer - a free-form-deformation (FFD) lattice: a [rows] × [columns] grid of control
	 * points whose displacement bends the bound geometry.  The control-point positions are animated
	 * per keyform; only the lattice dimensions are static.
	 */
	data class Warp(
		override val id: DeformerId,
		override val name: String,
		override val parent: DeformerId?,
		override val partId: PartId?,
		val rows: Int,
		val columns: Int,
		/** FFD interpolation mode: true = bilinear (quad), false = triangle split (the Umamo C++ Runtime's warp mode). */
		val isQuadTransform: Boolean,
		/**
		 * Per-parameter lattice control-point forms, or null if unkeyed.  A warp has no separate
		 * rest lattice, so an unkeyed warp cannot render.
		 */
		val geometryGrid: KeyformGrid<WarpLatticeForm>?,
		/**
		 * Per-channel render tracks (opacity, multiply/screen color), falling back to the statics
		 * below.  These cascade onto every drawable under the deformer.
		 */
		override val channelGrids: ChannelGrids = ChannelGrids.Empty,
		/** Static opacity used when [channelGrids] has no opacity track. */
		val opacity: Float = 1f,
		/** Static multiply color used when [channelGrids] has no multiply track. */
		val multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity,
		/** Static screen color used when [channelGrids] has no screen track. */
		val screenColor: ColorRgb = ColorRgb.ScreenIdentity,
		override val isSelectable: Boolean = true,
		override val isVisible: Boolean = true,
		override val isEnabled: Boolean = true,
		/**
		 * Additive blend-shape bindings on the lattice control points, applied on top of the
		 * [geometryGrid] result; empty when the deformer has none.  (CMO3 keyformMorphTargetSet.)
		 */
		val blendShapes: List<BlendShapeBinding<WarpForm>> = emptyList(),
		/**
		 * The lattice the warp goes back to, in its parent's space like every keyed one, or null for a warp with no
		 * lattice.  Keying and reshaping leave it alone, while moving the whole warp, resampling it, or changing its
		 * parent carries it along.  Editing data only: no deformation reads it.  (CMO3 and MOC3 hold none.)
		 */
		val defaultLattice: WarpLatticeForm? = null,
		override val modifiers: List<ObjectModifier> = emptyList(),
	) : Deformer

	/**
	 * Rotation deformer - a nesting pivot transform, which the editor shows as a bone.  Its origin/angle/scale are
	 * animated per keyform; [baseAngle] is the static editor reference angle.  The pivot is the bone's head, and
	 * [length] puts its tail.
	 */
	data class Rotation(
		override val id: DeformerId,
		override val name: String,
		override val parent: DeformerId?,
		override val partId: PartId?,
		val baseAngle: Float,
		/** Per-parameter pivot-transform forms (origin / angle / scale), or null if unkeyed. */
		val geometryGrid: KeyformGrid<RotationPivotForm>?,
		/**
		 * Per-channel tracks: cascading render channels (opacity, multiply/screen color) and the
		 * reflection flags, which live here because they snap to the floor cell instead of blending.
		 */
		override val channelGrids: ChannelGrids = ChannelGrids.Empty,
		/** Static opacity used when [channelGrids] has no opacity track. */
		val opacity: Float = 1f,
		/** Static multiply color used when [channelGrids] has no multiply track. */
		val multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity,
		/** Static screen color used when [channelGrids] has no screen track. */
		val screenColor: ColorRgb = ColorRgb.ScreenIdentity,
		/** Static horizontal reflection used when [channelGrids] has no flip-X track. */
		val flipX: Boolean = false,
		/** Static vertical reflection used when [channelGrids] has no flip-Y track. */
		val flipY: Boolean = false,
		override val isSelectable: Boolean = true,
		override val isVisible: Boolean = true,
		override val isEnabled: Boolean = true,
		/**
		 * Additive blend-shape bindings on the pivot transform, applied on top of the [geometryGrid]
		 * result; empty when the deformer has none.  (CMO3 keyformMorphTargetSet.)
		 */
		val blendShapes: List<BlendShapeBinding<RotationForm>> = emptyList(),
		/**
		 * The bone's length in its own space, the space its children are placed in: the tail sits this far from the
		 * pivot along the bone's axis (see boneTailLocal), so it turns, scales, and moves with the bone at every pose.
		 * Zero is a bone with no body, shown as its head alone.  Editing data only: no deformation reads it.
		 * (CMO3 holds how long the canvas shows it at rest, CRotationDeformerSource.handleLengthOnCanvas; MOC3 holds none.)
		 */
		val length: Float = 0f,
		/**
		 * The bone's own envelope, or null for the default one of its length ([envelopeOrDefault]).  Editing data only: a
		 * bind reads it to work out weights, and no deformation does.  (CMO3 and MOC3 hold none.)
		 */
		val envelope: BoneEnvelope? = null,
		override val modifiers: List<ObjectModifier> = emptyList(),
	) : Deformer
}

// Shared static-field accessors over the sealed [Deformer] supertype.

/** This deformer's static opacity, whichever subtype it is. */
val Deformer.opacity: Float
	get() =
		when (this) {
			is Deformer.Warp -> opacity
			is Deformer.Rotation -> opacity
		}

/** This deformer's static multiply color, whichever subtype it is. */
val Deformer.multiplyColor: ColorRgb
	get() =
		when (this) {
			is Deformer.Warp -> multiplyColor
			is Deformer.Rotation -> multiplyColor
		}

/** This deformer's static screen color, whichever subtype it is. */
val Deformer.screenColor: ColorRgb
	get() =
		when (this) {
			is Deformer.Warp -> screenColor
			is Deformer.Rotation -> screenColor
		}