package org.umamo.edit.mesh

import org.umamo.edit.EditorSession
import org.umamo.edit.change.MeshChange
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel

/*
 * Mesh array edits: the copy-on-write folds that replace a drawable's rest shape (the canvas mesh plus the
 * keyform-space base, and under a skin where each influence's members rest) or its texture coordinates, one
 * drawable or many in one pass, and the session commits that record a finished modal gesture over them as ONE
 * undo step.  Copy-on-write at the mesh leaf: a new DrawableMesh shares every array it did not change, so a
 * prior snapshot's arrays are never mutated.
 */

/**
 * Returns a copy of [this] with the drawable [id]'s rest shape replaced by [rest] - both the canvas editable
 * mesh and the keyform-space base the deltas are measured from - sharing every other drawable and the rest
 * of the model.  The one-drawable form of the batch below, under its rules.
 *
 * The caller must pass freshly built arrays (e.g. from [MeshTransforms]); never the live mesh arrays.
 *
 * @param DrawableId        id   The drawable whose mesh to retarget.
 * @param MeshRestPositions rest The new canvas mesh and base, each the current length.
 * @return PuppetModel The model with that mesh updated, or [this] if nothing changed.
 */
fun PuppetModel.withMeshPositions(id: DrawableId, rest: MeshRestPositions): PuppetModel = withMeshPositions(mapOf(id to rest))

/**
 * Returns a copy of [this] with the drawable [id]'s texture UVs replaced by [newUvs], sharing every
 * other drawable and the rest of the model.  The positions and indices arrays are shared by reference,
 * so retargeting which atlas texels a mesh samples never disturbs its rest geometry.
 *
 * The caller must pass a freshly built array (e.g. from [MeshTransforms]); never the live mesh array.
 *
 * @param DrawableId id     The drawable whose texture mapping to retarget.
 * @param FloatArray newUvs The new interleaved (u, v) atlas coordinates, same length as the current.
 * @return PuppetModel The model with that mesh's UVs updated, or [this] if nothing changed.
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
 * Returns a copy of [this] with several drawables' rest shapes replaced at once - each the canvas editable
 * mesh and the keyform-space base the deltas are measured from, and under a skin where each influence's
 * members rest - in one pass over the drawables.
 *
 * No keyform delta is touched: a delta measured from the moved base moves with it, which is what keeps every
 * keyed shape following a rest-shape edit.  When nothing changes the same instance comes back, which is how
 * the session tells a no-op commit from an edit.
 *
 * @param Map<DrawableId, MeshRestPositions> restById Each drawable's new rest shape.
 * @return PuppetModel The model with those meshes updated, or [this] if nothing changed.
 */
fun PuppetModel.withMeshPositions(restById: Map<DrawableId, MeshRestPositions>): PuppetModel = withMeshEntries(restById) { drawable, mesh, rest -> drawable.restingAt(mesh, rest) }

/**
 * This drawable resting at [rest]: its mesh over the new canvas mesh and base, and its skin's members where the
 * rest shape puts them.  An entry of another length than the mesh changes nothing, and neither does one that
 * holds the arrays the drawable already has.
 *
 * @param DrawableMesh      mesh The drawable's mesh.
 * @param MeshRestPositions rest The new rest shape.
 * @return Drawable The moved drawable, or this one when nothing changes.
 */
private fun Drawable.restingAt(mesh: DrawableMesh, rest: MeshRestPositions): Drawable {
	if (rest.positions.size != mesh.positions.size || rest.localPositions.size != mesh.localPositions.size) {
		return this
	}

	val meshMoves = rest.positions !== mesh.positions || rest.localPositions !== mesh.localPositions
	val binding = skin
	val influenceRests = rest.influenceRests
	val rested = if (binding != null && influenceRests != null) binding.withRestPositions(influenceRests) else binding

	if (!meshMoves && rested === binding) {
		return this
	}

	val movedMesh = if (meshMoves) DrawableMesh(positions = rest.positions, localPositions = rest.localPositions, uvs = mesh.uvs, indices = mesh.indices) else mesh

	return copy(mesh = movedMesh, skin = rested)
}

/**
 * Returns a copy of [this] with several drawables' texture UVs replaced at once: the batch form of
 * [withMeshUvs], under the same rules as the positions batch.
 *
 * @param Map<DrawableId, FloatArray> newUvsById Each drawable's new interleaved (u, v) atlas coordinates.
 * @return PuppetModel The model with those meshes' UVs updated, or [this] if nothing changed.
 */
fun PuppetModel.withMeshUvs(newUvsById: Map<DrawableId, FloatArray>): PuppetModel =
	withMeshEntries(newUvsById) { drawable, mesh, uvs -> if (uvs === mesh.uvs || uvs.size != mesh.uvs.size) drawable else drawable.copy(mesh = mesh.withUvs(uvs)) }

/**
 * The one pass both batch folds share: each meshed drawable named in [entriesById], at its first occurrence,
 * takes its entry through [rebuild], which answers with the drawable it was given when the entry changes nothing
 * it can apply.
 *
 * @param Map<DrawableId, TEntry> entriesById The new values by drawable.
 * @param Function                rebuild     The drawable carrying the entry, or the drawable itself when the entry changes nothing:
 *   the arrays it already holds, or a length mismatch.
 * @return PuppetModel The edited model, or [this] if nothing changed.
 */
private inline fun <TEntry> PuppetModel.withMeshEntries(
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
 * Commits a mesh-vertex edit (a finished modal G / S / R gesture) as ONE undo step: each session
 * drawable's rest shape (canvas mesh and keyform-space base) becomes its entry in [restByDrawable].
 *
 * @param MeshChange                         change         The edit descriptor (a [MeshChange.TransformVertices]).
 * @param Map<DrawableId, MeshRestPositions> restByDrawable Each edited drawable's committed rest shape.
 */
fun EditorSession.commitMeshPositions(change: MeshChange, restByDrawable: Map<DrawableId, MeshRestPositions>) {
	mutate(change) { current -> current.withMeshPositions(restByDrawable) }
}

/**
 * Commits an Object-mode transform of several drawables (a finished modal G / S / R gesture) as ONE undo
 * step: each drawable's rest shape (canvas mesh and keyform-space base) becomes its entry in
 * [restByDrawable].
 *
 * @param MeshChange                         change         The edit descriptor (a [MeshChange.TransformObjects]).
 * @param Map<DrawableId, MeshRestPositions> restByDrawable Each moved drawable's committed rest shape.
 */
fun EditorSession.commitObjectPositions(change: MeshChange, restByDrawable: Map<DrawableId, MeshRestPositions>) {
	mutate(change) { current -> current.withMeshPositions(restByDrawable) }
}

/**
 * Commits an Object-mode transform that moves warps or bones - with or without drawables - as ONE undo step.  A
 * deformer's new forms come from the evaluator (each one mapped through its parent), which :edit cannot see, so the
 * caller hands over the whole transformed model and this records it.
 *
 * @param MeshChange.TransformObjects change      The edit descriptor.
 * @param PuppetModel                 transformed The model with every moved object in place.
 */
fun EditorSession.commitObjectTransform(change: MeshChange.TransformObjects, transformed: PuppetModel) {
	mutate(change) { transformed }
}

/**
 * Commits a UV edit (a finished modal G / S / R gesture in the UV editor, or a Mirror command) as
 * ONE undo step: each edited drawable's texture coordinates become its entry in [newUvsByDrawable].
 *
 * @param MeshChange                  change           The edit descriptor (a [MeshChange.TransformUvs] or [MeshChange.MirrorUvs]).
 * @param Map<DrawableId, FloatArray> newUvsByDrawable Each edited drawable's committed atlas UVs.
 */
fun EditorSession.commitMeshUvs(change: MeshChange, newUvsByDrawable: Map<DrawableId, FloatArray>) {
	mutate(change) { current -> current.withMeshUvs(newUvsByDrawable) }
}