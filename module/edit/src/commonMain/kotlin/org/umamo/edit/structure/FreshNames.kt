package org.umamo.edit.structure

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.numberedId
import org.umamo.runtime.model.numberedName

/*
 * The one naming rule every id and display name an edit mints takes: a base, then its first free numbered form when
 * the base is taken, so repeated duplicates and creations never collide.  A name is numbered d.001 and an id d_001,
 * since a Cubism id cannot hold the ".".
 */

/**
 * The first numbered form of a base that nothing holds.
 *
 * @param Function numbered The base with a given copy number.
 * @param Function taken    Whether a candidate is already in use.
 * @return String The first free candidate.
 */
private fun firstFree(numbered: (Int) -> String, taken: (String) -> Boolean): String {
	var counter = 1

	while (true) {
		val candidate = numbered(counter)

		if (!taken(candidate)) {
			return candidate
		}

		counter++
	}
}

/**
 * The first free ".NNN"-suffixed form of display name [base] (d -> d.001, d.002, ...).
 *
 * @param String   base  The source name.
 * @param Function taken Whether a candidate is already in use.
 * @return String The first free candidate.
 */
internal fun firstFreeSuffixed(base: String, taken: (String) -> Boolean): String = firstFree({ number -> numberedName(base, number) }, taken)

/**
 * The first free "_NNN"-suffixed form of id [base] (d -> d_001, d_002, ...).
 *
 * @param String   base  The source id.
 * @param Function taken Whether a candidate is already in use.
 * @return String The first free candidate.
 */
internal fun firstFreeSuffixedId(base: String, taken: (String) -> Boolean): String = firstFree({ number -> numberedId(base, number) }, taken)

/**
 * A deformer id for a new deformer: [base] itself when no deformer has it, else its first free "_NNN" form.
 *
 * @param String base The base id.
 * @return DeformerId The free id.
 */
fun PuppetModel.freshDeformerId(base: String): DeformerId {
	val taken = { candidate: String -> deformerById.containsKey(DeformerId(candidate)) }

	return DeformerId(if (taken(base)) firstFreeSuffixedId(base, taken) else base)
}

/**
 * A display name for a new deformer: [base] itself when no deformer is named it, else its first free ".NNN" form.
 *
 * @param String base The base name.
 * @return String The free name.
 */
fun PuppetModel.freshDeformerName(base: String): String {
	val taken = { candidate: String -> deformers.any { deformer -> deformer.name == candidate } }

	return if (taken(base)) firstFreeSuffixed(base, taken) else base
}