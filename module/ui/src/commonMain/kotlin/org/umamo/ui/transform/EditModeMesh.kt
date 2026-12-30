package org.umamo.ui.transform

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel

/**
 * One Edit-mode mesh captured at the neutral pose, paired with the mesh it came from.
 *
 * @property DrawableWorldGeometry geometry The mesh's rest arrays, displayed shape, world projection, and mapping.
 * @property DrawableMesh          mesh     The drawable's live mesh (positions, localPositions, uvs, indices).
 */
internal class EditModeMesh(val geometry: DrawableWorldGeometry, val mesh: DrawableMesh)

/**
 * Captures an Edit-mode session's meshes in one batch at the neutral pose, so every reader shares one bake
 * of the deformer chain.  Meshes under a hidden ancestor are skipped.
 *
 * @param PuppetModel      model       The committed model.
 * @param List<DrawableId> drawableIds The session's meshes.
 * @return List<EditModeMesh> The captured meshes in request order, skipping what cannot be projected.
 */
internal fun captureEditModeMeshes(model: PuppetModel, drawableIds: List<DrawableId>): List<EditModeMesh> {
	val drawableById = model.drawables.associateBy { drawable -> drawable.id }

	// Edit mode is pinned to the neutral pose, so the geometry is captured at emptyMap().
	return captureDrawableWorlds(model, emptyMap(), drawableIds).mapNotNull { geometry ->
		drawableById[geometry.drawableId]?.mesh?.let { mesh -> EditModeMesh(geometry, mesh) }
	}
}