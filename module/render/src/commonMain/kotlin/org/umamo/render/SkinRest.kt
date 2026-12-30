package org.umamo.render

import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.render.eval.worldToCanvas
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/**
 * Moves the base positions of unparented skinned drawables in [drawableIds] to where their skins draw them
 * at the default pose, so handing weight back to the parent does not jump vertices.
 * See `docs/format/CMO3.md` §3 Skinning Chains, "What Umamo's lift takes".
 * Only vertices with zero parent weight move; canvas meshes stay untouched.
 *
 * @param PuppetModel            model       The puppet.
 * @param Collection<DrawableId> drawableIds Unparented skinned drawables to rest.
 * @return PuppetModel Updated puppet, or [model] if no base changed.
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

			// Skip drawables hidden at the default pose.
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
			// The base is still being read from the file here, so the default form is taken from it.
			drawable.copy(mesh = mesh.withPositions(mesh.positions, base, base))
		}

	return if (moved) model.copy(drawables = drawables) else model
}