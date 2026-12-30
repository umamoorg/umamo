package org.umamo.runtime.model

/**
 * An entity whose interior the editor draws and edits as a mesh: a drawable's triangle mesh, a warp
 * deformer's lattice of control points (WarpLatticeLayout), or a bone.  The one key every per-mesh structure takes -
 * an overlay mesh, an element selection, a transform capture - so a lattice or a bone can stand anywhere a drawable's
 * mesh does without a parallel copy of each.
 *
 * Here rather than in the editing module because the renderer's overlay is keyed by it too, and the renderer
 * sees the runtime but not the editor.
 */
sealed interface ElementOwner {
	/**
	 * A drawable's triangle mesh.
	 *
	 * @property DrawableId id The drawable.
	 */
	data class Drawable(val id: DrawableId) : ElementOwner

	/**
	 * A warp deformer's lattice.
	 *
	 * @property DeformerId id The warp deformer.
	 */
	data class Deformer(val id: DeformerId) : ElementOwner

	/**
	 * A bone representing a rotation deformer moved by its head and its tail.  A case of its own, so nothing that means a
	 * lattice takes a bone for one.
	 *
	 * @property DeformerId id The rotation deformer.
	 */
	data class Bone(val id: DeformerId) : ElementOwner
}

/** The drawable this owner names, or null for a lattice or a bone. */
val ElementOwner.drawableId: DrawableId? get() = (this as? ElementOwner.Drawable)?.id

/** The warp whose lattice this owner names, or null for a drawable's mesh or a bone. */
val ElementOwner.deformerId: DeformerId? get() = (this as? ElementOwner.Deformer)?.id

/** The bone this owner names, or null for a drawable's mesh or a lattice. */
val ElementOwner.boneId: DeformerId? get() = (this as? ElementOwner.Bone)?.id