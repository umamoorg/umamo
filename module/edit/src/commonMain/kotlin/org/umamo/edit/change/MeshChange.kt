package org.umamo.edit.change

import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId

/**
 * Edits to a drawable's art mesh geometry, plus Object-mode transforms and default forms of drawables and deformers.
 *
 * Label keys are resolved with exhaustive `when` expressions so every operation kind maps to a real
 * string resource.
 */
sealed interface MeshChange : Change {
	/**
	 * Transforms mesh vertices' rest positions across one or more drawables as one undo step.
	 *
	 * @property Map<DrawableId, List<Int>> vertexIndicesByDrawable The moved vertex indices per drawable.
	 * @property ElementEditKind            kind                    The edit kind selecting the history label.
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
				ElementEditKind.ResetToDefault -> "change.mesh.resetToDefault"
				ElementEditKind.ResetToUvShape -> "change.mesh.resetToUvShape"
				ElementEditKind.GrabBrush -> "change.mesh.grabBrush"
				ElementEditKind.PushBrush -> "change.mesh.pushBrush"
				ElementEditKind.RelaxBrush -> "change.mesh.relaxBrush"
				ElementEditKind.PinchBrush -> "change.mesh.pinchBrush"
			}
	}

	/**
	 * Makes the shape shown the default form of drawables' meshes and of warps, moving nothing.
	 *
	 * @property List<DrawableId> drawableIds The drawables whose meshes were given one.
	 * @property List<DeformerId> deformerIds The warps that were given one.
	 */
	data class SetDefaultForm(val drawableIds: List<DrawableId>, val deformerIds: List<DeformerId>) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.defaultForm.set"
	}

	/**
	 * A topology edit on one mesh (duplicate, paste, merge, rip, or connect).
	 *
	 * @property DrawableId drawableId The edited drawable.
	 * @property String     labelKey   The operation's history label key.
	 */
	data class TopologyEdit(val drawableId: DrawableId, override val labelKey: String) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
	}

	/**
	 * Replaces one or more drawables' meshes with meshes generated from their artwork.
	 *
	 * @property List<DrawableId> drawableIds The drawables whose meshes were replaced.
	 */
	data class GenerateFromArt(val drawableIds: List<DrawableId>) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.generateFromArt"
	}

	/**
	 * Replaces one or more drawables' meshes with quads covering their artwork.
	 *
	 * @property List<DrawableId> drawableIds The drawables whose meshes were replaced.
	 */
	data class GenerateQuad(val drawableIds: List<DrawableId>) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.generateQuad"
	}

	/**
	 * Transforms whole drawables, warps, and bones in Object mode as one undo step.
	 *
	 * @property List<DrawableId> drawableIds The moved drawables.
	 * @property MeshOperatorKind kind        The operator kind selecting the history label.
	 * @property List<DeformerId> deformerIds The moved warps and bones.
	 */
	data class TransformObjects(
		val drawableIds: List<DrawableId>,
		val kind: MeshOperatorKind,
		val deformerIds: List<DeformerId> = emptyList(),
	) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// Edit-only operator kinds fall back to the move label if invoked here.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide, MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff -> "change.object.move"

				MeshOperatorKind.Scale -> "change.object.scale"

				MeshOperatorKind.Rotate -> "change.object.rotate"
			}
	}

	/**
	 * Transforms mesh vertices' texture UVs across one or more drawables as one undo step.
	 *
	 * @property Map<DrawableId, List<Int>> vertexIndicesByDrawable The edited vertex indices per drawable.
	 * @property ElementEditKind            kind                    The edit kind selecting the history label.
	 */
	data class TransformUvs(
		val vertexIndicesByDrawable: Map<DrawableId, List<Int>>,
		val kind: ElementEditKind,
	) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				// The UV editor has no Vertex Slide, To Shape, or resets; label them as a plain move if passed.
				ElementEditKind.Grab,
				ElementEditKind.VertexSlide,
				ElementEditKind.ToShape,
				ElementEditKind.ResetToDefault,
				ElementEditKind.ResetToUvShape,
				-> "change.uv.move"

				ElementEditKind.Scale -> "change.uv.scale"

				ElementEditKind.Rotate -> "change.uv.rotate"

				ElementEditKind.GrabBrush -> "change.uv.grabBrush"

				ElementEditKind.PushBrush -> "change.uv.pushBrush"

				ElementEditKind.RelaxBrush -> "change.uv.relaxBrush"

				ElementEditKind.PinchBrush -> "change.uv.pinchBrush"
			}
	}

	/**
	 * Mirrors selected vertices' texture UVs about the transform pivot.
	 *
	 * @property List<DrawableId> drawableIds The affected drawables.
	 * @property Boolean          mirrorU     True to mirror horizontally (U), false vertically (V).
	 */
	data class MirrorUvs(val drawableIds: List<DrawableId>, val mirrorU: Boolean) : MeshChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.uv.mirror"
	}
}