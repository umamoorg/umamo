package org.umamo.edit.mesh

import org.umamo.runtime.model.DrawableMesh

/**
 * A drawable's rest shape as the two arrays a geometry write-back sets together: the canvas editable mesh
 * ([DrawableMesh.positions]) and the keyform-space base the deltas are measured from
 * ([DrawableMesh.localPositions]).
 *
 * The two move apart under a deformer: a world-space move shifts the canvas mesh by canvas pixels and the
 * base by however far that is in the parent's space.  For a drawable with no deformer they are one space,
 * and a write-back passes the same array twice so the mesh keeps sharing it.
 *
 * A skinned drawable rests in more spaces than its parent's: the members of each influence rest in that
 * influence's deformer's space, and a move of the drawable's vertices moves them there too.  So its
 * write-back carries those beside the two arrays.
 *
 * @property FloatArray        positions      The new canvas editable mesh.
 * @property FloatArray        localPositions The new keyform-space base, [positions]' length.
 * @property List<FloatArray>? influenceRests Where the members of each influence of the drawable's skin rest,
 *   one array per influence in the skin's order, or null for a write-back that leaves the skin as it is.
 */
class MeshRestPositions(
	val positions: FloatArray,
	val localPositions: FloatArray,
	val influenceRests: List<FloatArray>? = null,
) {
	companion object {
		/**
		 * The rest shape of a drawable whose base is its canvas mesh, one shared array: a drawable with no
		 * deformer.
		 *
		 * @param FloatArray        positions      The new positions, both canvas and base.
		 * @param List<FloatArray>? influenceRests Where the members of each influence of its skin rest, or null.
		 * @return MeshRestPositions The rest shape.
		 */
		fun shared(positions: FloatArray, influenceRests: List<FloatArray>? = null): MeshRestPositions = MeshRestPositions(positions, positions, influenceRests)
	}
}