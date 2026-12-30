package org.umamo.edit.mesh

import org.umamo.runtime.model.DrawableMesh

/**
 * A drawable's rest shape written back together: canvas editable positions ([DrawableMesh.positions])
 * and parent-space base positions ([DrawableMesh.localPositions]).  For an unparented drawable both
 * share one array.  Skinned drawables also carry per-influence rest arrays.
 *
 * @property FloatArray        positions        The new canvas editable mesh.
 * @property FloatArray        localPositions   The new keyform-space base, [positions]' length.
 * @property List<FloatArray>? influenceRests   Per-influence rest positions in skin order, or null to leave the skin unchanged.
 * @property FloatArray?       defaultPositions The new default form ([DrawableMesh.defaultPositions]) of a mesh moved as a whole,
 *                                              or null to leave it unchanged, as a reshape does.
 */
class MeshRestPositions(
	val positions: FloatArray,
	val localPositions: FloatArray,
	val influenceRests: List<FloatArray>? = null,
	val defaultPositions: FloatArray? = null,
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