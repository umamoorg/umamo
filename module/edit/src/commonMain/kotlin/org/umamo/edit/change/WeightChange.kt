package org.umamo.edit.change

import org.umamo.edit.VertexGroupRef
import org.umamo.edit.WeightTool
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId

/** Changes to a drawable's vertex groups and to the weights its vertices give them. */
sealed interface WeightChange : Change {
	/**
	 * Gives a drawable a vertex group of a deformer, with no vertex in it yet.
	 *
	 * @property DrawableId drawableId The drawable.
	 * @property DeformerId deformerId The deformer the group is of.
	 */
	data class AddGroup(val drawableId: DrawableId, val deformerId: DeformerId) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.addGroup"
	}

	/**
	 * Takes a deformer's vertex group off a drawable, its members' weights going back to the parent.
	 *
	 * @property DrawableId drawableId The drawable.
	 * @property DeformerId deformerId The deformer the group was of.
	 */
	data class RemoveGroup(val drawableId: DrawableId, val deformerId: DeformerId) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.removeGroup"
	}

	/**
	 * Sets the weight some of a drawable's vertices give one of its groups.
	 *
	 * @property DrawableId     drawableId The drawable.
	 * @property VertexGroupRef group      The group the weight was set in.
	 */
	data class Assign(val drawableId: DrawableId, val group: VertexGroupRef) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.assign"
	}

	/**
	 * Takes some of a drawable's vertices out of one deformer's group.
	 *
	 * @property DrawableId drawableId The drawable.
	 * @property DeformerId deformerId The deformer the group is of.
	 */
	data class RemoveFromGroup(val drawableId: DrawableId, val deformerId: DeformerId) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.removeFromGroup"
	}

	/**
	 * Takes vertices out of every group that is not locked, as one step over several drawables.
	 *
	 * @property List<DrawableId> drawableIds The drawables whose vertices left their groups.
	 */
	data class RemoveFromAllGroups(val drawableIds: List<DrawableId>) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.removeFromAllGroups"
	}

	/**
	 * Brings vertices' bone weights to sum to 1, as one step over several drawables.
	 *
	 * @property List<DrawableId> drawableIds The drawables whose weights were normalized.
	 */
	data class NormalizeAll(val drawableIds: List<DrawableId>) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.normalizeAll"
	}

	/**
	 * Brings one vertex's bone weights to sum to 1.
	 *
	 * @property DrawableId drawableId  The drawable.
	 * @property Int        vertexIndex The vertex, as an index into its mesh.
	 */
	data class NormalizeVertex(val drawableId: DrawableId, val vertexIndex: Int) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.normalizeVertex"
	}

	/**
	 * Gives one vertex's weights to other vertices of its drawable.
	 *
	 * @property DrawableId  drawableId The drawable.
	 * @property DeformerId? deformerId The deformer whose weight was copied, or null when every one was.
	 */
	data class CopyFromVertex(val drawableId: DrawableId, val deformerId: DeformerId?) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.copyFromVertex"
	}

	/**
	 * Reworks the weights of vertex groups with one of the weight tools, as one step over several drawables.
	 *
	 * @property List<DrawableId> drawableIds The drawables whose weights were reworked.
	 * @property WeightTool       tool        The tool, at the settings it first ran with.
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
	 * Holds vertices to so many deformers each, as one step over several drawables.
	 *
	 * @property List<DrawableId> drawableIds The drawables whose weights were limited.
	 */
	data class LimitTotal(val drawableIds: List<DrawableId>) : WeightChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.weight.limitTotal"
	}
}