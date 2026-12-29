package org.umamo.edit.change

import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId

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
	 * @property ElementEditKind            kind                    What this step did to the vertices, which selects the history label.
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
	 * A topology edit of one mesh (duplicate / paste / merge / rip / connect): the vertex count changes, every
	 * keyform cell's deltas are rebuilt, and the glue pairs remap.  One change kind per operation so the
	 * history panel names what happened.
	 *
	 * @property DrawableId drawableId The drawable whose mesh's topology changed.
	 * @property String     labelKey   The operation's history label key (change.mesh.duplicate / paste / merge / rip / connect).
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
	 * @property MeshOperatorKind kind        The operator this gesture ran, which selects the history label.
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
				// Object mode cannot latch a Vertex Slide or the scale of an envelope (their commands are Edit-mode gated), so
				// either can only arrive here through a future caller - where reading as a plain move is the honest label.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide, MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff -> "change.object.move"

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
	 * @property MeshOperatorKind           kind                    The operator this gesture ran, which selects the history label.
	 */
	data class TransformUvs(
		val vertexIndicesByDrawable: Map<DrawableId, List<Int>>,
		val kind: MeshOperatorKind,
	) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// The UV editor has no Vertex Slide yet (see TODO § UV Editor); until it does, a slide can
				// only reach here as a move.  It has no envelopes at all.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide, MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff -> "change.uv.move"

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
	 * @property Boolean          mirrorU     True for a U (horizontal) mirror, false for a V (vertical) mirror.
	 */
	data class MirrorUvs(val drawableIds: List<DrawableId>, val mirrorU: Boolean) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.uv.mirror"
	}
}