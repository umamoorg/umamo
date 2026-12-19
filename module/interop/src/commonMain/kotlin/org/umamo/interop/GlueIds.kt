package org.umamo.interop

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue

/*
 * The ids an export writes glues under.  A glue keeps the id its file gave it.  One with none is named after its two
 * meshes, as the Cubism Editor names a glue a rigger places by hand, so the CMO3 and the MOC3 export of one model
 * agree on what each glue is called.
 */

/**
 * The id of a glue between two meshes that carries none of its own.
 *
 * CMO3 §3 Skinning Chains, "The glue": a hand-placed glue's CAffecterId is `Glue__<mesh A's id>__<mesh B's id>`.
 *
 * @param DrawableId meshA The glue's first mesh.
 * @param DrawableId meshB The glue's second mesh.
 * @return String The id.
 */
internal fun gluedMeshesId(meshA: DrawableId, meshB: DrawableId): String = "Glue__${meshA.raw}__${meshB.raw}"

/**
 * An id no glue holds: [base] itself, else [base] followed by the first number from 2 that is free.
 *
 * CMO3 §3 Skinning Chains, "The glue": the editor numbers a repeated glue id this way, the first one bare.
 *
 * @param String base The id wanted.
 * @param Function isTaken Whether a glue already holds an id.
 * @return String The free id.
 */
internal fun firstFreeGlueId(base: String, isTaken: (String) -> Boolean): String {
	if (!isTaken(base)) {
		return base
	}

	var number = 2

	while (isTaken("$base$number")) {
		number++
	}

	return "$base$number"
}

/**
 * The id each of [glues] is written under, in their order: its own where it has one, else one made from its two meshes
 * that no other glue holds.
 *
 * @param List<Glue> glues The glues an export writes.
 * @param Collection<String> heldIds The ids that glues outside [glues] hold in the file written to.
 * @return List<String> One id per glue.
 */
internal fun writtenGlueIds(glues: List<Glue>, heldIds: Collection<String> = emptyList()): List<String> {
	val taken = HashSet<String>(heldIds)
	glues.mapNotNullTo(taken) { glue -> glue.id }

	return glues.map { glue ->
		glue.id ?: firstFreeGlueId(gluedMeshesId(glue.meshA, glue.meshB)) { candidate -> candidate in taken }.also { made -> taken.add(made) }
	}
}