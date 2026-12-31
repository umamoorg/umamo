package org.umamo.edit.brush

/** How the Relax brush chooses the place it moves a point toward. */
enum class RelaxMethod {
	/** The average of its neighbors, which evens out the spacing of the points. */
	Laplacian,

	/** The average of its neighbors, less the way they are all going, which smooths without shrinking the mesh. */
	Hc,

	/** The place it has among its neighbors in another shape of the mesh, which undoes stretching. */
	Geometry,
}

/** The method's name in the settings file and in the operation strip's Method row. */
val RelaxMethod.choiceKey: String
	get() = name.lowercase()

/**
 * Finds the method that a stored key names.
 *
 * @param String key The method's [RelaxMethod.choiceKey].
 * @return RelaxMethod? The method, or null for a key that no method has.
 */
fun relaxMethodOf(key: String): RelaxMethod? = RelaxMethod.entries.firstOrNull { method -> method.choiceKey == key }