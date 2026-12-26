package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.weight.selectElementsAt
import org.umamo.edit.weight.vertexGroupTarget
import org.umamo.interop.skinning.fitToCubism
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeFeature
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.skinShareWeightsOf

/*
 * What an export to CMO3 or MOC3 would take from a drawable's vertex weights, told before the export runs: the marks
 * over a mesh being edited, the count in the Vertex Groups section, and the command that selects those vertices all
 * read it here.  A puppet made for a runtime that plays any weights has none of them; its export still says what it takes.
 */

/**
 * The part of a drawable's mesh an export would take weight from, both lists ascending.
 *
 * @property IntArray vertices  The vertices that would give a weight above 0 up.
 * @property IntArray triangles The triangles whose corners would give one up for having no deformer in common, by ordinal.
 */
internal class ExportWeightLoss(val vertices: IntArray, val triangles: IntArray) {
	/**
	 * Whether another loss names the same vertices and triangles.
	 *
	 * @param ExportWeightLoss other The other loss.
	 * @return Boolean True when it does.
	 */
	fun isSameAs(other: ExportWeightLoss): Boolean = vertices.contentEquals(other.vertices) && triangles.contentEquals(other.triangles)
}

/**
 * What an export would take from a drawable's weights, by the rule the export itself runs ([fitToCubism]).
 *
 * @param PuppetModel model    The model the drawable is in, for where its deformers stand.
 * @param Drawable    drawable The drawable.
 * @return ExportWeightLoss? The loss, or null when an export takes nothing or the puppet's runtime target plays any weights.
 */
internal fun exportWeightLossOf(model: PuppetModel, drawable: Drawable): ExportWeightLoss? {
	if (model.runtimeTarget.supports(RuntimeFeature.UnlimitedVertexWeights)) {
		return null
	}

	val mesh = drawable.mesh ?: return null

	// A mesh that names a vertex it does not have is no mesh to judge.
	if (mesh.indices.size % 3 != 0 || mesh.indices.any { vertexIndex -> vertexIndex !in 0 until mesh.vertexCount }) {
		return null
	}

	val fit = skinShareWeightsOf(model, drawable)?.fitToCubism(mesh.indices) ?: return null

	return if (fit.losesWeight) ExportWeightLoss((fit.limitedVertices + fit.reducedVertices).distinct().sorted().toIntArray(), fit.reducedTriangles) else null
}

/**
 * One drawable's [ExportWeightLoss], worked out again only once something it depends on has changed: the weights, the
 * triangles, where the deformers stand under each other, or the runtime target.  A move of the mesh or of a bone changes
 * none of those.
 *
 * Not thread-safe: each reader keeps its own.
 */
internal class ExportWeightLossMemo {
	/**
	 * What an answer was read from, and the answer.
	 *
	 * @property RuntimeTarget       target      The model's runtime target.
	 * @property DeformerId?         parentId    The drawable's parent deformer.
	 * @property IntArray            indices     The mesh's triangles (compared by identity).
	 * @property Int                 vertexCount The mesh's vertex count.
	 * @property List<SkinInfluence> influences  The skin's influences (their vertices and weights compared by identity).
	 * @property List<Deformer>      deformers   The model's deformers (their ids and parents compared).
	 * @property ExportWeightLoss?   loss        The answer.
	 */
	private class Answer(
		val target: RuntimeTarget,
		val parentId: DeformerId?,
		val indices: IntArray,
		val vertexCount: Int,
		val influences: List<SkinInfluence>,
		val deformers: List<Deformer>,
		val loss: ExportWeightLoss?,
	)

	private var last: Answer? = null

	/**
	 * [exportWeightLossOf], or the last answer while it still holds.  A new answer that says the same as the last one is
	 * the last one's instance.
	 *
	 * @param PuppetModel model    The model the drawable is in.
	 * @param Drawable    drawable The drawable.
	 * @return ExportWeightLoss? The loss, or null when an export takes nothing.
	 */
	fun lossOf(model: PuppetModel, drawable: Drawable): ExportWeightLoss? {
		val mesh = drawable.mesh
		val influences = drawable.skin?.influences.orEmpty()

		if (mesh == null || influences.isEmpty()) {
			last = null

			return null
		}

		val previous = last

		if (
			previous != null &&
			previous.target == model.runtimeTarget &&
			previous.parentId == drawable.parentDeformerId &&
			previous.indices === mesh.indices &&
			previous.vertexCount == mesh.vertexCount &&
			haveSameWeights(previous.influences, influences) &&
			haveSameParents(previous.deformers, model.deformers)
		) {
			return previous.loss
		}

		val current = exportWeightLossOf(model, drawable)
		val loss = previous?.loss?.takeIf { held -> current != null && held.isSameAs(current) } ?: current
		last = Answer(model.runtimeTarget, drawable.parentDeformerId, mesh.indices, mesh.vertexCount, influences, model.deformers, loss)

		return loss
	}
}

/**
 * Whether two skins' influences give the same vertices the same weights, by the identity of their arrays.
 *
 * @param List<SkinInfluence> previous The one skin's influences.
 * @param List<SkinInfluence> next     The other's.
 * @return Boolean True when they do.
 */
private fun haveSameWeights(previous: List<SkinInfluence>, next: List<SkinInfluence>): Boolean =
	previous === next ||
		(
			previous.size == next.size &&
				previous.indices.all { influenceIndex ->
					val before = previous[influenceIndex]
					val after = next[influenceIndex]

					before.deformerId == after.deformerId && before.vertices === after.vertices && before.weights === after.weights
				}
		)

/**
 * Whether two models' deformers are the same ones under the same parents.
 *
 * @param List<Deformer> previous The one model's deformers.
 * @param List<Deformer> next     The other's.
 * @return Boolean True when they are.
 */
private fun haveSameParents(previous: List<Deformer>, next: List<Deformer>): Boolean =
	previous === next ||
		(previous.size == next.size && previous.indices.all { deformerIndex -> previous[deformerIndex].id == next[deformerIndex].id && previous[deformerIndex].parent == next[deformerIndex].parent })

/**
 * What an export would take from the weights of the active mesh being edited.
 *
 * @param ExportWeightLossMemo memo The reader's memo.
 * @return ExportWeightLoss? The loss, or null outside an Edit session over a mesh or when an export takes nothing.
 */
internal fun EditorSession.activeMeshWeightLoss(memo: ExportWeightLossMemo): ExportWeightLoss? {
	val drawableId = vertexGroupTarget()?.drawableId ?: return null
	val current = model.value

	return current.drawables.firstOrNull { drawable -> drawable.id == drawableId }?.let { drawable -> memo.lossOf(current, drawable) }
}

/**
 * Adds the vertices an export would take weight from to the selection on the active mesh being edited, as one undo step:
 * the ones Limit Total then fits.  In edge or face select mode every edge or face that has one of them joins, since
 * they rarely make up a whole one.
 *
 * @param ExportWeightLossMemo memo The reader's memo.
 */
internal fun EditorSession.selectVerticesOverWeightLimit(memo: ExportWeightLossMemo) {
	val drawableId = vertexGroupTarget()?.drawableId ?: return
	val loss = activeMeshWeightLoss(memo) ?: return

	selectElementsAt(drawableId, loss.vertices.toSet())
}