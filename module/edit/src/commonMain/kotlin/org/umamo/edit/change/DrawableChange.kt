package org.umamo.edit.change

import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId

/** Changes to a drawable (an art mesh). */
sealed interface DrawableChange : Change {
	/**
	 * Renames a drawable.
	 *
	 * @property DrawableId id The renamed drawable.
	 * @property String     to The new name.
	 */
	data class Rename(val id: DrawableId, val to: String) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.rename"
	}

	/**
	 * Toggles whether a drawable is viewport-selectable.
	 *
	 * @property DrawableId id         The drawable whose selectability changed.
	 * @property Boolean    selectable The new selectable state.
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
	 * @property DrawableId id       The moved drawable.
	 * @property PartId?    toPartId The destination part, or null for the root level.
	 */
	data class Move(val id: DrawableId, val toPartId: PartId?) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.move"
	}

	/**
	 * Duplicates whole objects (Object-mode Shift+D): each copied drawable gets a fresh id and name and sits after
	 * its source in the org tree; so does each copied part, holding copies of what its source holds; each copied warp
	 * or bone gets a fresh id and name and the same forms.  The links among the copies are their own: a copy is under,
	 * clipped by, weighted to, and glued to the copies of whatever was copied with it.  Glue to a mesh that was not
	 * copied stays with the original.
	 *
	 * @property List<DrawableId> ids         The created drawable copies, those in a copied part included.
	 * @property List<DeformerId> deformerIds The created warp and bone copies.
	 * @property List<PartId>     partIds     The created part copies.
	 */
	data class Duplicate(val ids: List<DrawableId>, val deformerIds: List<DeformerId> = emptyList(), val partIds: List<PartId> = emptyList()) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (deformerIds.isEmpty() && partIds.isEmpty()) "change.drawable.duplicate" else "change.object.duplicate"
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
	 * Deletes the selected objects (Object-mode Delete, or an Outliner row's): each drawable is removed with its
	 * references scrubbed, and each warp or bone is unwrapped, what it carried going to its parent and resting where it
	 * rested.  A part goes from the Outliner alone, with what it holds or without.
	 *
	 * @property List<DrawableId> ids         The deleted drawables, those that go with a part not included.
	 * @property List<DeformerId> deformerIds The deleted warps and bones.
	 * @property List<PartId>     partIds     The deleted parts.
	 */
	data class DeleteObjects(val ids: List<DrawableId>, val deformerIds: List<DeformerId>, val partIds: List<PartId> = emptyList()) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.object.delete"
	}

	/**
	 * Sets a drawable's color blend mode.
	 *
	 * @property DrawableId id   The drawable whose blend mode changed.
	 * @property BlendMode  mode The new blend mode.
	 */
	data class SetBlendMode(val id: DrawableId, val mode: BlendMode) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.blendMode"
	}

	/**
	 * Sets a drawable's alpha blend mode (Cubism 5.3's Porter-Duff-style alpha compositing).
	 *
	 * @property DrawableId     id   The drawable whose alpha blend mode changed.
	 * @property AlphaBlendMode mode The new alpha blend mode.
	 */
	data class SetAlphaBlendMode(val id: DrawableId, val mode: AlphaBlendMode) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.alphaBlendMode"
	}

	/**
	 * Toggles a drawable's back-face culling (false = double-sided, Cubism's default).
	 *
	 * @property DrawableId id      The drawable whose culling changed.
	 * @property Boolean    culling The new culling state.
	 */
	data class SetCulling(val id: DrawableId, val culling: Boolean) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.culling"
	}

	/**
	 * Toggles whether a drawable's clipping mask is inverted (the drawable shows outside the mask
	 * coverage instead of inside).
	 *
	 * @property DrawableId id     The drawable whose mask inversion changed.
	 * @property Boolean    invert The new inverted state.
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
	 * @property DrawableId  id               The drawable being rebound.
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
	 * @property DrawableId id       The drawable whose mask list changed.
	 * @property List       maskedBy The drawables that now clip it.
	 */
	data class SetMaskedBy(val id: DrawableId, val maskedBy: List<DrawableId>) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.maskedBy"
	}

	/**
	 * Sets a drawable's static opacity - the value its opacity channel falls back to when unkeyed.
	 *
	 * @property DrawableId id      The retargeted drawable.
	 * @property Float      opacity The new opacity, 0..1.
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
	 * @property DrawableId id        The retargeted drawable.
	 * @property Float      drawOrder The new draw order.
	 */
	data class SetDrawOrder(val id: DrawableId, val drawOrder: Float) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.drawOrder"
	}

	/**
	 * Sets a drawable's per-art-mesh multiply color.  Writes only the static value - a track
	 * keyed on this channel shadows it, exactly like [SetOpacity] (see PuppetModelEdits.withDrawableMultiplyColor).
	 *
	 * @property DrawableId id    The drawable whose multiply color changed.
	 * @property ColorRgb   color The new multiply color.
	 */
	data class SetMultiplyColor(val id: DrawableId, val color: ColorRgb) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.multiplyColor"
	}

	/**
	 * Sets a drawable's per-art-mesh screen color; the static-value sibling of [SetMultiplyColor].
	 *
	 * @property DrawableId id    The drawable whose screen color changed.
	 * @property ColorRgb   color The new screen color.
	 */
	data class SetScreenColor(val id: DrawableId, val color: ColorRgb) : DrawableChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.drawable.screenColor"
	}
}