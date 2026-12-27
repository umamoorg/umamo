package org.umamo.interop.skinning

import org.umamo.runtime.model.DrawableId

/*
 * How skinning glue groups meshes into chains, shared by the CMO3 detector, which finds that glue by vertex UID, and
 * the MOC3 one, which finds it by signature.
 */

/**
 * Glues grouped by the meshes they join: two glues are in one group when a run of glues leads from a mesh of one to
 * a mesh of the other.
 *
 * @param List<TGlue> glues    The glues.
 * @param Function    meshesOf A glue's mesh A and mesh B.
 * @return List<List<TGlue>> Each group's glues, in the order given.
 */
internal fun <TGlue> gluedGroups(glues: List<TGlue>, meshesOf: (TGlue) -> Pair<DrawableId, DrawableId>): List<List<TGlue>> {
	val representative = HashMap<DrawableId, DrawableId>()

	/**
	 * The mesh that stands for a mesh's group.
	 *
	 * @param DrawableId mesh The mesh.
	 * @return DrawableId The representative.
	 */
	fun find(mesh: DrawableId): DrawableId {
		var current = mesh

		while (representative.getOrPut(current) { current } != current) {
			current = representative.getValue(current)
		}

		representative[mesh] = current

		return current
	}

	for (glue in glues) {
		val (meshA, meshB) = meshesOf(glue)
		representative[find(meshA)] = find(meshB)
	}

	return glues.groupBy { glue -> find(meshesOf(glue).first) }.values.toList()
}

/**
 * The meshes a group of glues joins, each glue's mesh A before its mesh B where the glues allow it, and otherwise in
 * the order the glues first name them.  Along a chain whose glues all run one way, that is root first.
 *
 * @param List<Pair<DrawableId, DrawableId>> glues Each glue's mesh A and mesh B.
 * @return List<DrawableId> The meshes, once each.
 */
internal fun meshesInGlueOrder(glues: List<Pair<DrawableId, DrawableId>>): List<DrawableId> {
	val waiting = glues.flatMap { (meshA, meshB) -> listOf(meshA, meshB) }.distinct().toMutableList()
	val ordered = ArrayList<DrawableId>(waiting.size)

	while (waiting.isNotEmpty()) {
		// The first mesh that is mesh B to none still waiting; where the glues run in a ring, the first one waiting.
		val next = waiting.firstOrNull { candidate -> glues.none { (meshA, meshB) -> meshB == candidate && meshA != candidate && meshA in waiting } } ?: waiting.first()
		waiting.remove(next)
		ordered.add(next)
	}

	return ordered
}