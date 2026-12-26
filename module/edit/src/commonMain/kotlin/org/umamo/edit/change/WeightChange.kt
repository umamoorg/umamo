package org.umamo.edit.change

import org.umamo.edit.VertexGroupRef
import org.umamo.edit.WeightTool
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId

/** Changes to a drawable's vertex groups and to the weights its vertices give them. */
sealed interface WeightChange : Change {
	/**
	 * Adds an empty deformer vertex group to a drawable.
	 *
	 * @property DrawableId drawableId The drawable.
	 * @property DeformerId deformerId The deformer.
	 */
	data class AddGroup(val drawableId: DrawableId, val deformerId: DeformerId) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.addGroup"
	}

	/**
	 * Removes a deformer vertex group from a drawable, returning its weight to the parent.
	 *
	 * @property DrawableId drawableId The drawable.
	 * @property DeformerId deformerId The deformer.
	 */
	data class RemoveGroup(val drawableId: DrawableId, val deformerId: DeformerId) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.removeGroup"
	}

	/**
	 * Removes every vertex group from one or more drawables, returning their meshes to their parents.
	 *
	 * @property List<DrawableId> drawableIds The affected drawables.
	 */
	data class RemoveAllGroups(val drawableIds: List<DrawableId>) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.removeAllGroups"
	}

	/**
	 * Sets the weight of selected vertices in a vertex group.
	 *
	 * @property DrawableId     drawableId The drawable.
	 * @property VertexGroupRef group      The target group.
	 */
	data class Assign(val drawableId: DrawableId, val group: VertexGroupRef) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.assign"
	}

	/**
	 * Removes vertices from one deformer's vertex group.
	 *
	 * @property DrawableId drawableId The drawable.
	 * @property DeformerId deformerId The deformer.
	 */
	data class RemoveFromGroup(val drawableId: DrawableId, val deformerId: DeformerId) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.removeFromGroup"
	}

	/**
	 * Removes vertices from all unlocked vertex groups across one or more drawables.
	 *
	 * @property List<DrawableId> drawableIds The affected drawables.
	 */
	data class RemoveFromAllGroups(val drawableIds: List<DrawableId>) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.removeFromAllGroups"
	}

	/**
	 * Normalizes vertex bone weights to sum to 1 across one or more drawables.
	 *
	 * @property List<DrawableId> drawableIds The affected drawables.
	 */
	data class NormalizeAll(val drawableIds: List<DrawableId>) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.normalizeAll"
	}

	/**
	 * Normalizes one vertex's bone weights to sum to 1.
	 *
	 * @property DrawableId drawableId  The drawable.
	 * @property Int        vertexIndex The vertex index in the mesh.
	 */
	data class NormalizeVertex(val drawableId: DrawableId, val vertexIndex: Int) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.normalizeVertex"
	}

	/**
	 * Copies one vertex's weight (or all weights) to other vertices of its drawable.
	 *
	 * @property DrawableId  drawableId The drawable.
	 * @property DeformerId? deformerId The deformer whose weight was copied, or null for all weights.
	 */
	data class CopyFromVertex(val drawableId: DrawableId, val deformerId: DeformerId?) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.copyFromVertex"
	}

	/**
	 * Applies a weight tool to vertex groups across one or more drawables.
	 *
	 * @property List<DrawableId> drawableIds The affected drawables.
	 * @property WeightTool       tool        The tool and its initial settings.
	 */
	data class Rework(val drawableIds: List<DrawableId>, val tool: WeightTool) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (tool) {
				WeightTool.Normalize -> "change.weight.normalize"
				is WeightTool.Invert -> "change.weight.invert"
				is WeightTool.Clean -> "change.weight.clean"
				is WeightTool.Quantize -> "change.weight.quantize"
				is WeightTool.Levels -> "change.weight.levels"
				is WeightTool.Smooth -> "change.weight.smooth"
			}
	}

	/**
	 * Weights one or more drawables to bones, their vertex groups worked out from where the bones lie.
	 *
	 * @property List<DrawableId> drawableIds The affected drawables.
	 */
	data class Bind(val drawableIds: List<DrawableId>) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.bind"
	}

	/**
	 * Works out one or more bound drawables' weights again from where their bones lie.
	 *
	 * @property List<DrawableId> drawableIds The affected drawables.
	 */
	data class Automatic(val drawableIds: List<DrawableId>) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.automatic"
	}

	/**
	 * Limits the number of deformers influencing each vertex across one or more drawables.
	 *
	 * @property List<DrawableId> drawableIds The affected drawables.
	 */
	data class LimitTotal(val drawableIds: List<DrawableId>) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.limitTotal"
	}
}