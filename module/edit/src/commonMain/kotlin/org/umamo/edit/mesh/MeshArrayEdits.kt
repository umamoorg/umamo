package org.umamo.edit.mesh

import org.umamo.edit.EditorSession
import org.umamo.edit.change.MeshChange
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel

/*
 * Copy-on-write folds replacing drawable rest positions or texture UVs, plus session commit helpers
 * that record a finished gesture as one undo step.  Replaced DrawableMesh instances share unchanged
 * arrays so prior snapshots remain immutable.
 */

/**
 * Replaces drawable [id]'s rest positions and keyform-space base with [rest].
 * Pass freshly built arrays (for example from [MeshTransforms]), not live mesh arrays.
 *
 * @param DrawableId        id   The drawable to update.
 * @param MeshRestPositions rest New canvas positions and base of matching length.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withMeshPositions(id: DrawableId, rest: MeshRestPositions): PuppetModel = withMeshPositions(mapOf(id to rest))

/**
 * Replaces drawable [id]'s texture UVs with [newUvs], sharing positions and indices by reference.
 * Pass a freshly built array (for example from [MeshTransforms]), not the live mesh array.
 *
 * @param DrawableId id     The drawable to update.
 * @param FloatArray newUvs New interleaved (u, v) coordinates of matching length.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withMeshUvs(id: DrawableId, newUvs: FloatArray): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0) {
		return this
	}

	val mesh = drawables[index].mesh

	if (mesh == null || newUvs === mesh.uvs || newUvs.size != mesh.uvs.size) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(mesh = mesh.withUvs(newUvs))

	return copy(drawables = updated)
}

/**
 * Batch-replaces rest shapes for multiple drawables in one pass.  Keyform deltas remain untouched
 * because they are measured relative to the base.  Returns [this] when nothing changed.
 *
 * @param Map<DrawableId, MeshRestPositions> restById New rest shape per drawable.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withMeshPositions(restById: Map<DrawableId, MeshRestPositions>): PuppetModel = withMeshEntries(restById) { drawable, mesh, rest -> drawable.restingAt(mesh, rest) }

/**
 * Returns this drawable updated with [rest], or [this] when lengths mismatch or array references are unchanged.
 *
 * @param DrawableMesh      mesh The drawable's mesh.
 * @param MeshRestPositions rest The new rest shape.
 * @return Drawable The updated drawable, or [this] if unchanged.
 */
private fun Drawable.restingAt(mesh: DrawableMesh, rest: MeshRestPositions): Drawable {
	val defaultPositions = rest.defaultPositions ?: mesh.defaultPositions

	if (rest.positions.size != mesh.positions.size || rest.localPositions.size != mesh.localPositions.size || defaultPositions.size != mesh.defaultPositions.size) {
		return this
	}

	val meshMoves = rest.positions !== mesh.positions || rest.localPositions !== mesh.localPositions || defaultPositions !== mesh.defaultPositions
	val binding = skin
	val influenceRests = rest.influenceRests
	val rested = if (binding != null && influenceRests != null) binding.withRestPositions(influenceRests) else binding

	if (!meshMoves && rested === binding) {
		return this
	}

	val movedMesh = if (meshMoves) mesh.withPositions(rest.positions, rest.localPositions, defaultPositions) else mesh

	return copy(mesh = movedMesh, skin = rested)
}

/**
 * Batch-replaces texture UVs for multiple drawables in one pass.
 *
 * @param Map<DrawableId, FloatArray> newUvsById New interleaved (u, v) coordinates per drawable.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withMeshUvs(newUvsById: Map<DrawableId, FloatArray>): PuppetModel =
	withMeshEntries(newUvsById) { drawable, mesh, uvs -> if (uvs === mesh.uvs || uvs.size != mesh.uvs.size) drawable else drawable.copy(mesh = mesh.withUvs(uvs)) }

/**
 * Applies [rebuild] once per meshed drawable named in [entriesById], returning [this] if no entry changed.
 *
 * @param Map<DrawableId, TEntry> entriesById New values keyed by drawable id.
 * @param Function                rebuild     Returns the updated drawable, or its input when unchanged.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
internal inline fun <TEntry> PuppetModel.withMeshEntries(
	entriesById: Map<DrawableId, TEntry>,
	rebuild: (Drawable, DrawableMesh, TEntry) -> Drawable,
): PuppetModel {
	if (entriesById.isEmpty()) {
		return this
	}

	var updated: MutableList<Drawable>? = null
	val visited = HashSet<DrawableId>(entriesById.size)

	for ((drawableIndex, drawable) in drawables.withIndex()) {
		val next = entriesById[drawable.id] ?: continue

		if (!visited.add(drawable.id)) {
			continue
		}

		val mesh = drawable.mesh ?: continue
		val rebuilt = rebuild(drawable, mesh, next)

		if (rebuilt === drawable) {
			continue
		}

		val target = updated ?: drawables.toMutableList().also { copied -> updated = copied }
		target[drawableIndex] = rebuilt
	}

	return updated?.let { edited -> copy(drawables = edited) } ?: this
}

/**
 * Commits a mesh-vertex transform gesture as one undo step.
 *
 * @param MeshChange                         change         The edit descriptor ([MeshChange.TransformVertices]).
 * @param Map<DrawableId, MeshRestPositions> restByDrawable Committed rest shape per drawable.
 */
fun EditorSession.commitMeshPositions(change: MeshChange, restByDrawable: Map<DrawableId, MeshRestPositions>) {
	mutate(change) { current -> current.withMeshPositions(restByDrawable) }
}

/**
 * Commits an Object-mode drawable transform gesture as one undo step.
 *
 * @param MeshChange                         change         The edit descriptor ([MeshChange.TransformObjects]).
 * @param Map<DrawableId, MeshRestPositions> restByDrawable Committed rest shape per drawable.
 */
fun EditorSession.commitObjectPositions(change: MeshChange, restByDrawable: Map<DrawableId, MeshRestPositions>) {
	mutate(change) { current -> current.withMeshPositions(restByDrawable) }
}

/**
 * Commits a precomputed Object-mode transform involving warps or bones as one undo step.
 *
 * @param MeshChange.TransformObjects change      The edit descriptor.
 * @param PuppetModel                 transformed The transformed model.
 */
fun EditorSession.commitObjectTransform(change: MeshChange.TransformObjects, transformed: PuppetModel) {
	mutate(change) { transformed }
}

/**
 * Commits a UV edit gesture or mirror command as one undo step.
 *
 * @param MeshChange                  change           The edit descriptor ([MeshChange.TransformUvs] or [MeshChange.MirrorUvs]).
 * @param Map<DrawableId, FloatArray> newUvsByDrawable Committed atlas UVs per drawable.
 */
fun EditorSession.commitMeshUvs(change: MeshChange, newUvsByDrawable: Map<DrawableId, FloatArray>) {
	mutate(change) { current -> current.withMeshUvs(newUvsByDrawable) }
}