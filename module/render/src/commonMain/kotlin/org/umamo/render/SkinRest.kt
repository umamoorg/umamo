package org.umamo.render

import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.render.eval.worldToCanvas
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel

/**
 * [model] with the base of each given skinned drawable put where its skin draws the drawable at the default pose.
 *
 * A skinning chain merged with no mesh it was cut from hangs from no deformer and takes its canvas mesh for the
 * base its parent would read (docs/format/CMO3.md §3 Skinning Chains, "What Umamo's lift takes").  Nothing reads
 * that base while every vertex is weighted to deformers.  Weight handed back to the parent does, and a project's
 * canvas meshes are not always where its default pose draws them, so the mesh would jump there.  It lives in
 * `:render` because it is the evaluator that says where a skin draws a vertex.
 *
 * Only a vertex the parent holds no weight on is moved, so nothing that is drawn changes, and the canvas mesh
 * stays the file's.
 *
 * @param PuppetModel            model       The puppet.
 * @param Collection<DrawableId> drawableIds The skinned drawables to rest, each under no deformer.
 * @return PuppetModel The puppet; the same one when no base moved.
 */
fun withSkinsRestingAtTheDefaultPose(model: PuppetModel, drawableIds: Collection<DrawableId>): PuppetModel {
	if (drawableIds.isEmpty()) {
		return model
	}

	val resting = drawableIds.toSet()
	// Glue is excluded: the weld is a render-time effect, not rest geometry.
	val defaultPose = CpuDeformationEvaluator().evaluate(model.copy(glues = emptyList()), emptyMap()).worldPositions
	var moved = false
	val drawables =
		model.drawables.map { drawable ->
			val mesh = drawable.mesh
			val skin = drawable.skin

			if (drawable.id !in resting || mesh == null || skin == null || drawable.parentDeformerId != null) {
				return@map drawable
			}

			// A drawable the default pose hides is drawn nowhere to rest at.
			val drawn = defaultPose[drawable.id]?.let(::worldToCanvas) ?: return@map drawable

			if (drawn.size != mesh.localPositions.size) {
				return@map drawable
			}

			val base = mesh.localPositions.copyOf()

			for (vertexIndex in 0 until mesh.vertexCount) {
				if (skin.parentWeightAt(vertexIndex) == 0f) {
					base[vertexIndex * 2] = drawn[vertexIndex * 2]
					base[vertexIndex * 2 + 1] = drawn[vertexIndex * 2 + 1]
				}
			}

			if (base.contentEquals(mesh.localPositions)) {
				return@map drawable
			}

			moved = true
			drawable.copy(mesh = DrawableMesh(positions = mesh.positions, localPositions = base, uvs = mesh.uvs, indices = mesh.indices))
		}

	return if (moved) model.copy(drawables = drawables) else model
}